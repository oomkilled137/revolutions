package dev.revolutions.server

import dev.revolutions.core.ChapterParser
import dev.revolutions.core.Classifier
import dev.revolutions.core.Elements
import dev.revolutions.core.Processing
import dev.revolutions.core.TrickNamer
import java.security.MessageDigest
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

/** What core makes of a video (#23): the same code the app runs. */
data class Processed(
    val kind: String,
    val trick: TrickNamer.Trick?,
    val chapters: List<ChapterParser.Chapter>,
    val elements: List<Elements.Mention>,
)

fun process(title: String, description: String, durationSec: Int?, wasLive: Boolean, channelTitle: String) = Processed(
    kind = Classifier.classify(title, durationSec, wasLive),
    trick = TrickNamer.name(title, channelTitle),
    chapters = ChapterParser.parse(description),
    elements = Elements.scan(title, description),
)

/** A video as stored: the API's data plus what core made of it. */
data class CatalogVideo(
    val id: String,
    val channelId: String,
    val title: String,
    val description: String,
    val publishedAt: Instant?,
    val thumbnailUrl: String?,
    val durationSec: Int?,
    val aspect: Float?,
    val wasLive: Boolean,
    val processed: Processed,
) {
    /** Everything clients get, hashed: a refresh that changes none of it doesn't bump seq. */
    fun contentHash(): String = sha256(
        listOf(
            title, publishedAt, thumbnailUrl, durationSec, aspect, wasLive, processed.kind,
            processed.trick?.style, processed.trick?.name,
            processed.chapters.joinToString("|") { "${it.label}@${it.start}-${it.end}" },
            processed.elements.joinToString("|") { "${it.element}@${it.sec}" },
        ).joinToString("\u0000"),
    )
}

data class CatalogChannel(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val uploadsPlaylistId: String,
    val handle: String?,
    val builtIn: Boolean,
    val importStatus: String,
    val backfillToken: String?,
    val backfillDone: Boolean,
    val videoCount: Int,
    val lastSyncedAt: Instant?,
    val fetchedAt: Instant,
    val seq: Long,
)

data class ImportJob(
    val id: UUID,
    val channelId: String,
    val status: String,
    val done: Int,
    val total: Int?,
    val error: String?,
    val createdAt: Instant,
    val startedAt: Instant?,
    val finishedAt: Instant?,
)

fun sha256(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

/**
 * Catalog reads and writes (#24). Writes take one lock (catalog_seq numbers then commit in
 * order, so a client's `since` cursor can never skip a row), and every change a client should
 * see takes a new seq.
 */
object CatalogStore {
    const val QUEUED = "queued"
    const val IMPORTING = "importing"
    const val READY = "ready"
    const val FAILED = "failed"

    /** Serializes catalog writers; call first in every transaction that writes catalog rows. */
    fun Tx.lockCatalog() {
        one("select pg_advisory_xact_lock(1001)") { }
    }

    fun Tx.channel(id: String): CatalogChannel? = one("select * from channels where id = ?", id) { it.toChannel() }

    fun Tx.channelByHandle(handle: String): CatalogChannel? =
        one("select * from channels where lower(handle) = lower(?)", handle) { it.toChannel() }

    fun Tx.knownVideoIds(ids: List<String>): Set<String> =
        if (ids.isEmpty()) emptySet() else query("select id from videos where id = any(?)", ids) { it.getString(1) }.toSet()

    /** Inserts or refreshes a channel from YouTube; seq moves only if what clients see changed. */
    fun Tx.upsertChannel(c: YtChannel, builtIn: Boolean, now: Instant) {
        update(
            """
            insert into channels (id, title, thumbnail_url, uploads_playlist_id, handle, built_in, fetched_at, video_count)
            values (?, ?, ?, ?, ?, ?, ?, coalesce(?, 0))
            on conflict (id) do update set
                title = excluded.title, thumbnail_url = excluded.thumbnail_url,
                uploads_playlist_id = excluded.uploads_playlist_id,
                handle = coalesce(excluded.handle, channels.handle),
                built_in = channels.built_in or excluded.built_in,
                fetched_at = excluded.fetched_at
            """,
            c.id, c.title, c.thumbnailUrl, c.uploadsPlaylistId, c.handle, builtIn, now, c.videoCount,
        )
        bumpChannelIfChanged(c.id)
    }

    /** Gives the channel a new seq if its client-visible fields changed since the last bump. */
    fun Tx.bumpChannelIfChanged(id: String) {
        update(
            """
            update channels set content_hash = h, seq = nextval('catalog_seq')
            from (select md5(concat_ws(chr(31), title, thumbnail_url, handle, built_in::text, import_status, video_count::text)) as h
                  from channels where id = ?) x
            where id = ? and content_hash is distinct from x.h
            """,
            id, id,
        )
    }

    fun Tx.setImportState(id: String, status: String, backfillToken: String?, backfillDone: Boolean) {
        update("update channels set import_status = ?, backfill_token = ?, backfill_done = ? where id = ?", status, backfillToken, backfillDone, id)
        update("update channels set video_count = (select count(*) from videos where channel_id = ?) where id = ?", id, id)
        bumpChannelIfChanged(id)
    }

    /** Writes a video and its chapters and elements; seq moves only if what clients see changed. */
    fun Tx.writeVideo(v: CatalogVideo, now: Instant) {
        val hash = v.contentHash()
        val previous = one("select content_hash from videos where id = ?", v.id) { it.getString(1) }
        update(
            """
            insert into videos (id, channel_id, title, description, published_at, thumbnail_url, duration_sec, aspect, was_live,
                                kind, trick_style, trick_name, trick_key, processing_version, content_hash, fetched_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            on conflict (id) do update set
                title = excluded.title, description = excluded.description, published_at = excluded.published_at,
                thumbnail_url = excluded.thumbnail_url, duration_sec = excluded.duration_sec,
                aspect = coalesce(excluded.aspect, videos.aspect), was_live = excluded.was_live,
                kind = excluded.kind, trick_style = excluded.trick_style, trick_name = excluded.trick_name,
                trick_key = excluded.trick_key, processing_version = excluded.processing_version,
                content_hash = excluded.content_hash, fetched_at = excluded.fetched_at
            """,
            v.id, v.channelId, v.title, v.description, v.publishedAt, v.thumbnailUrl, v.durationSec, v.aspect, v.wasLive,
            v.processed.kind, v.processed.trick?.style, v.processed.trick?.name, v.processed.trick?.key,
            Processing.VERSION, hash, now,
        )
        if (previous == hash) {
            update("update chapters set fetched_at = ? where video_id = ?", now, v.id)
            update("update video_elements set fetched_at = ? where video_id = ?", now, v.id)
            return
        }
        update("update videos set seq = nextval('catalog_seq') where id = ?", v.id)
        update("delete from chapters where video_id = ?", v.id)
        update("delete from video_elements where video_id = ?", v.id)
        batch(
            "insert into chapters (video_id, position, label, start_sec, end_sec, fetched_at) values (?, ?, ?, ?, ?, ?)",
            v.processed.chapters.mapIndexed { i, c -> listOf(v.id, i, c.label, c.start, c.end, now) },
        )
        batch(
            "insert into video_elements (video_id, element, sec, fetched_at) values (?, ?, ?, ?)",
            v.processed.elements.map { listOf(v.id, it.element, it.sec, now) },
        )
    }

    /** Deletes videos from the catalog, leaving tombstones so clients drop them too (#45). */
    fun Tx.deleteVideos(ids: List<String>, now: Instant): Int {
        if (ids.isEmpty()) return 0
        val gone = query("delete from videos where id = any(?) returning id, channel_id", ids) { it.getString(1) to it.getString(2) }
        batch("insert into catalog_deletions (kind, id, channel_id, deleted_at) values ('video', ?, ?, ?)", gone.map { (id, ch) -> listOf(id, ch, now) })
        gone.map { it.second }.distinct().forEach { ch ->
            update("update channels set video_count = (select count(*) from videos where channel_id = ?) where id = ?", ch, ch)
            bumpChannelIfChanged(ch)
        }
        return gone.size
    }

    /** Deletes a channel and its videos; one tombstone for the channel covers its videos. */
    fun Tx.deleteChannel(id: String, now: Instant): Boolean {
        val gone = update("delete from channels where id = ?", id) > 0
        if (gone) update("insert into catalog_deletions (kind, id, channel_id, deleted_at) values ('channel', ?, ?, ?)", id, id, now)
        return gone
    }

    fun Tx.activeJob(channelId: String): ImportJob? =
        one("select * from import_jobs where channel_id = ? and status in ('queued', 'running')", channelId) { it.toJob() }

    fun Tx.latestJob(channelId: String): ImportJob? =
        one("select * from import_jobs where channel_id = ? order by created_at desc limit 1", channelId) { it.toJob() }

    /** Queues the channel's import unless one is already queued or running. */
    fun Tx.queueImport(channelId: String, by: UUID?, now: Instant): ImportJob {
        activeJob(channelId)?.let { return it }
        return one(
            "insert into import_jobs (channel_id, requested_by, created_at) values (?, ?, ?) returning *",
            channelId, by, now,
        ) { it.toJob() }!!
    }

    fun ResultSet.toChannel() = CatalogChannel(
        id = getString("id"),
        title = getString("title"),
        thumbnailUrl = getString("thumbnail_url"),
        uploadsPlaylistId = getString("uploads_playlist_id"),
        handle = getString("handle"),
        builtIn = getBoolean("built_in"),
        importStatus = getString("import_status"),
        backfillToken = getString("backfill_token"),
        backfillDone = getBoolean("backfill_done"),
        videoCount = getInt("video_count"),
        lastSyncedAt = instant("last_synced_at"),
        fetchedAt = instant("fetched_at")!!,
        seq = getLong("seq"),
    )

    fun ResultSet.toJob() = ImportJob(
        id = uuid("id")!!,
        channelId = getString("channel_id"),
        status = getString("status"),
        done = getInt("done"),
        total = intOrNull("total"),
        error = getString("error"),
        createdAt = instant("created_at")!!,
        startedAt = instant("started_at"),
        finishedAt = instant("finished_at"),
    )

    /** A stored video, to run core over again without calling YouTube. */
    fun ResultSet.toStoredVideo(channelTitle: String) = CatalogVideo(
        id = getString("id"),
        channelId = getString("channel_id"),
        title = getString("title"),
        description = getString("description"),
        publishedAt = instant("published_at"),
        thumbnailUrl = getString("thumbnail_url"),
        durationSec = intOrNull("duration_sec"),
        aspect = floatOrNull("aspect"),
        wasLive = getBoolean("was_live"),
        processed = process(getString("title"), getString("description"), intOrNull("duration_sec"), getBoolean("was_live"), channelTitle),
    )
}
