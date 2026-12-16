package dev.revolutions.server

import dev.revolutions.core.BUILT_IN_CHANNELS
import dev.revolutions.core.Processing
import dev.revolutions.server.CatalogStore.bumpChannelIfChanged
import dev.revolutions.server.CatalogStore.channel
import dev.revolutions.server.CatalogStore.deleteChannel
import dev.revolutions.server.CatalogStore.deleteVideos
import dev.revolutions.server.CatalogStore.knownVideoIds
import dev.revolutions.server.CatalogStore.lockCatalog
import dev.revolutions.server.CatalogStore.queueImport
import dev.revolutions.server.CatalogStore.setImportState
import dev.revolutions.server.CatalogStore.toChannel
import dev.revolutions.server.CatalogStore.toJob
import dev.revolutions.server.CatalogStore.toStoredVideo
import dev.revolutions.server.CatalogStore.upsertChannel
import dev.revolutions.server.CatalogStore.writeVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** How often the background jobs run (#24, #45). */
data class CatalogSchedule(
    /** Check followed and built-in channels for new uploads this often. */
    val syncEvery: Duration = Duration.ofHours(6),
    /** Re-fetch rows older than this (#45: a 5-day margin under 30). */
    val refreshAfter: Duration = Duration.ofDays(25),
    /** Delete rows that couldn't be refreshed by this age, whatever happened (#45). */
    val hardStopAfter: Duration = Duration.ofDays(30),
    /** How often the import worker looks for work. */
    val tick: Duration = Duration.ofSeconds(20),
)

/**
 * All of the server's YouTube work (#24): importing channels page by page (resumable, newest
 * first), the scheduled check for new uploads, the 30-day refresh and hard stop (#45),
 * re-running core when its rules change, and keeping the built-in channels imported.
 * Every YouTube call is paid for through [quota] under its purpose.
 */
class CatalogService(
    private val db: Database,
    private val youtube: YouTube,
    private val quota: Quota,
    private val clock: Clock,
    val schedule: CatalogSchedule = CatalogSchedule(),
) {
    private val log = LoggerFactory.getLogger(CatalogService::class.java)
    private fun now() = clock.instant()
    private fun api(purpose: QuotaPurpose, user: UUID? = null) = QuotaYouTube(youtube, quota, purpose, user)

    // ---- Built-in channels ---------------------------------------------------------------

    /** Resolves built-in channels missing from the catalog (1 unit each) and queues their import. */
    suspend fun ensureBuiltIns() {
        for (b in BUILT_IN_CHANNELS) {
            val known = db.tx { one("select id from channels where lower(handle) = lower(?)", b.handle) { it.getString(1) } }
            if (known != null) {
                db.tx { lockCatalog(); update("update channels set built_in = true where id = ?", known); bumpChannelIfChanged(known) }
                continue
            }
            val found = try {
                api(QuotaPurpose.IMPORT).channelByHandle(b.handle)
            } catch (e: QuotaExceeded) {
                log.warn("Built-in channels wait for quota: {}", e.message); return
            } catch (e: Exception) {
                log.warn("Couldn't look up built-in channel {}", b.handle, e); continue
            }
            if (found == null) { log.warn("Built-in channel {} wasn't found on YouTube", b.handle); continue }
            db.tx {
                lockCatalog()
                upsertChannel(found.copy(handle = found.handle ?: b.handle), builtIn = true, now = now())
                if (channel(found.id)?.backfillDone != true) queueImport(found.id, null, now())
            }
        }
    }

    // ---- Imports -------------------------------------------------------------------------

    /** Jobs left running by a restart go back to the queue; imports resume from their saved page. */
    suspend fun requeueInterrupted() = db.tx { update("update import_jobs set status = 'queued' where status = 'running'") }

    /**
     * Imports one page of each active job, oldest first, so every new channel shows progress.
     * Returns how many pages were imported (0 when there's nothing to do or no quota left).
     */
    suspend fun importStep(): Int {
        val jobs = db.tx { query("select * from import_jobs where status in ('queued', 'running') order by created_at") { it.toJob() } }
        var pages = 0
        for (job in jobs) {
            try {
                if (importPage(job)) pages++
            } catch (e: QuotaExceeded) {
                log.info("Imports paused until there's quota: {}", e.message)
                return pages
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Import of {} failed", job.channelId, e)
                db.tx {
                    lockCatalog()
                    update("update import_jobs set status = 'failed', error = ?, finished_at = ? where id = ?", e.message?.take(500), now(), job.id)
                    val ch = channel(job.channelId)
                    if (ch != null) setImportState(ch.id, CatalogStore.FAILED, ch.backfillToken, ch.backfillDone)
                }
            }
        }
        return pages
    }

    /** Runs [importStep] until every job is finished or quota runs out (tests, and catch-up). */
    suspend fun importAll() {
        while (importStep() > 0) Unit
    }

    /** One page of a channel's first import: 1 unit for the page, 1 for the new videos' details. */
    private suspend fun importPage(job: ImportJob): Boolean {
        val ch = db.tx { channel(job.channelId) } ?: return false
        if (job.status == "queued") {
            db.tx {
                lockCatalog()
                update("update import_jobs set status = 'running', started_at = coalesce(started_at, ?), error = null where id = ?", now(), job.id)
                setImportState(ch.id, CatalogStore.IMPORTING, ch.backfillToken, false)
            }
        }
        val yt = api(QuotaPurpose.IMPORT)
        val page = yt.playlistItems(ch.uploadsPlaylistId, ch.backfillToken)
        storePage(yt, ch.id, ch.title, page.items)
        db.tx {
            lockCatalog()
            val next = page.nextPageToken
            val done = next == null
            setImportState(ch.id, if (done) CatalogStore.READY else CatalogStore.IMPORTING, next, done)
            update(
                "update import_jobs set done = done + ?, total = coalesce(?, total) where id = ?",
                page.items.size, page.totalResults, job.id,
            )
            if (done) {
                update("update import_jobs set status = 'done', finished_at = ? where id = ?", now(), job.id)
                update("update channels set last_synced_at = ? where id = ?", now(), ch.id)
            }
        }
        return true
    }

    /**
     * Stores the new videos of a playlist page: fetches their details (1 unit per 50), runs core
     * over them and writes them. Returns how many were new.
     */
    private suspend fun storePage(yt: YouTube, channelId: String, channelTitle: String, items: List<YtPlaylistItem>): Int {
        val candidates = items.filter { it.title != "Private video" && it.title != "Deleted video" }
        val known = db.tx { knownVideoIds(candidates.map { it.videoId }) }
        val fresh = candidates.filter { it.videoId !in known }
        if (fresh.isEmpty()) return 0
        val details = yt.videos(fresh.map { it.videoId }).associateBy { it.id }
        val rows = fresh.mapNotNull { item ->
            // Gone or not embeddable: the app couldn't play it, so it isn't stored.
            val d = details[item.videoId] ?: return@mapNotNull null
            if (!d.embeddable || d.privacyStatus == "private") return@mapNotNull null
            CatalogVideo(
                id = item.videoId,
                channelId = channelId,
                title = item.title,
                description = item.description,
                publishedAt = item.publishedAt ?: d.publishedAt,
                thumbnailUrl = item.thumbnailUrl ?: d.thumbnailUrl,
                durationSec = d.durationSec,
                aspect = d.aspect,
                wasLive = d.wasLive,
                processed = process(item.title, item.description, d.durationSec, d.wasLive, channelTitle),
            )
        }
        db.tx {
            lockCatalog()
            rows.forEach { writeVideo(it, now()) }
        }
        return rows.size
    }

    // ---- New uploads ---------------------------------------------------------------------

    /**
     * Checks every channel someone follows (and every built-in) for new uploads, stopping at the
     * first known video: usually 1 unit per channel. Skips channels checked within [CatalogSchedule.syncEvery].
     */
    suspend fun syncDue(): Int {
        val due = db.tx {
            query(
                """
                select * from channels c
                where c.backfill_done and (c.built_in or exists (select 1 from user_channels uc where uc.channel_id = c.id and not uc.deleted))
                  and (c.last_synced_at is null or c.last_synced_at < ?)
                order by c.last_synced_at nulls first
                """,
                now() - schedule.syncEvery,
            ) { it.toChannel() }
        }
        var added = 0
        for (ch in due) {
            try {
                added += syncChannel(ch)
            } catch (e: QuotaExceeded) {
                log.info("Sync paused until there's quota: {}", e.message); break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Sync of {} failed", ch.id, e)
            }
        }
        return added
    }

    private suspend fun syncChannel(ch: CatalogChannel): Int {
        val yt = api(QuotaPurpose.SYNC)
        var token: String? = null
        var added = 0
        do {
            val page = yt.playlistItems(ch.uploadsPlaylistId, token)
            val known = db.tx { knownVideoIds(page.items.map { it.videoId }) }
            val newest = page.items.takeWhile { it.videoId !in known }
            added += storePage(yt, ch.id, ch.title, newest)
            token = page.nextPageToken
        } while (token != null && newest.size == page.items.size)
        db.tx {
            lockCatalog()
            update("update channels set last_synced_at = ? where id = ?", now(), ch.id)
            setImportState(ch.id, CatalogStore.READY, null, true)
        }
        return added
    }

    // ---- The 30-day rule (#45) -----------------------------------------------------------

    data class RefreshResult(val refreshed: Int, val deleted: Int)

    /**
     * Re-fetches channels and videos older than [CatalogSchedule.refreshAfter] in batches of 50
     * (1 unit each), runs core over the fresh titles and descriptions, and deletes what YouTube
     * no longer serves (gone, private or not embeddable). Runs before imports and sync, with its
     * own quota reserve.
     */
    suspend fun refreshStale(): RefreshResult {
        var refreshed = 0
        var deleted = 0
        val yt = api(QuotaPurpose.REFRESH)
        try {
            while (true) {
                val stale = db.tx {
                    query("select id from channels where fetched_at < ? order by fetched_at limit 50", now() - schedule.refreshAfter) { it.getString(1) }
                }
                if (stale.isEmpty()) break
                val fresh = yt.channels(stale).associateBy { it.id }
                db.tx {
                    lockCatalog()
                    for (id in stale) {
                        val c = fresh[id]
                        if (c == null) { if (deleteChannel(id, now())) deleted++ } else { upsertChannel(c, builtIn = false, now = now()); refreshed++ }
                    }
                }
            }
            while (true) {
                val stale = db.tx {
                    query(
                        "select v.id, c.title as channel_title from videos v join channels c on c.id = v.channel_id where v.fetched_at < ? order by v.fetched_at limit 50",
                        now() - schedule.refreshAfter,
                    ) { it.getString(1) to it.getString(2) }
                }
                if (stale.isEmpty()) break
                val fresh = yt.videos(stale.map { it.first }).associateBy { it.id }
                db.tx {
                    lockCatalog()
                    val gone = stale.filter { (id, _) -> fresh[id].let { it == null || !it.embeddable || it.privacyStatus == "private" } }.map { it.first }
                    deleted += deleteVideos(gone, now())
                    for ((id, channelTitle) in stale) {
                        val d = fresh[id] ?: continue
                        if (id in gone) continue
                        val channelId = one("select channel_id from videos where id = ?", id) { it.getString(1) } ?: continue
                        writeVideo(
                            CatalogVideo(
                                id, channelId, d.title, d.description, d.publishedAt, d.thumbnailUrl, d.durationSec, d.aspect, d.wasLive,
                                process(d.title, d.description, d.durationSec, d.wasLive, channelTitle),
                            ),
                            now(),
                        )
                        refreshed++
                    }
                }
            }
        } catch (e: QuotaExceeded) {
            log.warn("The 30-day refresh ran out of quota; the hard stop deletes what it misses: {}", e.message)
        }
        return RefreshResult(refreshed, deleted)
    }

    /**
     * The hard stop (#45): deletes anything not refreshed within [CatalogSchedule.hardStopAfter],
     * whatever went wrong, and logs it loudly. The admin page shows the oldest row too.
     */
    suspend fun hardStop(): Int {
        val cutoff = now() - schedule.hardStopAfter
        val removed = db.tx {
            lockCatalog()
            val channels = query("select id from channels where fetched_at < ?", cutoff) { it.getString(1) }
            channels.forEach { deleteChannel(it, now()) }
            val videos = query("select id from videos where fetched_at < ?", cutoff) { it.getString(1) }
            channels.size + deleteVideos(videos, now())
        }
        if (removed > 0) log.error("HARD STOP: deleted {} catalog rows older than {} days that the refresh missed", removed, schedule.hardStopAfter.toDays())
        return removed
    }

    // ---- When core changes ---------------------------------------------------------------

    /** Runs core again over stored videos processed with older rules. No YouTube calls. */
    suspend fun reprocessOutdated(): Int {
        var total = 0
        while (true) {
            val n = db.tx {
                lockCatalog()
                val rows = query(
                    """
                    select v.*, c.title as channel_title from videos v join channels c on c.id = v.channel_id
                    where v.processing_version <> ? limit 500
                    """,
                    Processing.VERSION,
                ) { it.toStoredVideo(it.getString("channel_title")) to it.instant("fetched_at")!! }
                // Same data, same age: only what core made of it changes.
                rows.forEach { (video, fetchedAt) -> writeVideo(video, fetchedAt) }
                rows.size
            }
            total += n
            if (n == 0) break
        }
        if (total > 0) log.info("Re-ran core ({}) over {} stored videos", Processing.VERSION, total)
        return total
    }

    // ---- The background loop -------------------------------------------------------------

    /**
     * Starts the background work: on start, resume imports, re-run core if it changed and make
     * sure the built-ins are there; then the refresh daily (before anything else spends quota),
     * the hard stop hourly, the sync every [CatalogSchedule.syncEvery], and imports continuously.
     *
     * With a [lease], only the instance holding it does any of this (#62: every host runs the
     * API). The others check on every tick and take over when the holder goes away; the new
     * holder starts with the start-up steps, so imports left running by the old one resume.
     */
    fun start(scope: CoroutineScope, youtubeEnabled: Boolean = true, lease: WorkerLease? = null) = scope.launch {
        var leading = false
        var lastDaily = Instant.EPOCH
        var lastHardStop = Instant.EPOCH
        var builtInsChecked = Instant.EPOCH
        while (isActive) {
            val nowLeading = lease?.check() ?: true
            if (nowLeading != leading) {
                leading = nowLeading
                if (leading) {
                    if (lease != null) log.info("This instance runs the background jobs now")
                    guarded("startup") { requeueInterrupted(); reprocessOutdated() }
                    lastDaily = Instant.EPOCH; lastHardStop = Instant.EPOCH; builtInsChecked = Instant.EPOCH
                } else {
                    log.info("Another instance runs the background jobs now")
                }
            }
            if (!leading) {
                delay(schedule.tick.toMillis())
                continue
            }
            if (youtubeEnabled && Duration.between(lastDaily, now()) >= Duration.ofDays(1)) {
                guarded("refresh") { refreshStale() }
                lastDaily = now()
            }
            // Hourly, so nothing outlives 30 days by more than an hour (#45).
            if (Duration.between(lastHardStop, now()) >= Duration.ofHours(1)) {
                guarded("hard stop") { hardStop() }
                lastHardStop = now()
            }
            if (youtubeEnabled) {
                if (Duration.between(builtInsChecked, now()) >= Duration.ofHours(6)) {
                    guarded("built-ins") { ensureBuiltIns() }
                    builtInsChecked = now()
                }
                guarded("imports") { importStep() }
                guarded("sync") { syncDue() }
            }
            delay(schedule.tick.toMillis())
        }
    }

    private suspend fun guarded(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Background {} failed", what, e)
        }
    }
}
