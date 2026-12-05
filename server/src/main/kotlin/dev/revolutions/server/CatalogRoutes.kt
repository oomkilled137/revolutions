package dev.revolutions.server

import dev.revolutions.core.BUILT_IN_CHANNELS
import dev.revolutions.server.CatalogStore.channel
import dev.revolutions.server.CatalogStore.channelByHandle
import dev.revolutions.server.CatalogStore.latestJob
import dev.revolutions.server.CatalogStore.lockCatalog
import dev.revolutions.server.CatalogStore.queueImport
import dev.revolutions.server.CatalogStore.toChannel
import dev.revolutions.server.CatalogStore.toJob
import dev.revolutions.server.CatalogStore.upsertChannel
import dev.revolutions.server.UserStore.followChannel
import dev.revolutions.server.UserStore.unfollowChannel
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import java.time.LocalTime
import java.util.UUID

// ---- Bodies (see openapi.yaml) ---------------------------------------------------------------

@Serializable
data class ChannelDto(
    val id: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val handle: String? = null,
    val builtIn: Boolean,
    /** queued, importing, ready or failed. */
    val importStatus: String,
    val videoCount: Int,
    val lastSyncedAt: String? = null,
)

@Serializable
data class ImportDto(
    val channelId: String,
    /** queued, running, done or failed. */
    val status: String,
    /** Uploads looked at so far, out of [total] once YouTube has said. */
    val done: Int,
    val total: Int? = null,
    val error: String? = null,
)

@Serializable
data class AddChannelRequest(
    /** A channel id (UC…), an @handle, or a youtube.com link to either. */
    val channel: String,
)

@Serializable
data class AddChannelResponse(val channel: ChannelDto, val import: ImportDto? = null)

@Serializable
data class FoundChannelDto(
    val id: String,
    val title: String,
    val handle: String? = null,
    val thumbnailUrl: String? = null,
    val videoCount: Int? = null,
    /** Already in the catalog: adding it is instant. */
    val inCatalog: Boolean,
)

@Serializable
data class UploadDto(val videoId: String, val title: String, val thumbnailUrl: String? = null, val publishedAt: String? = null)

@Serializable
data class BuiltInDto(val handle: String, val name: String, val channel: ChannelDto? = null)

@Serializable
data class TrickDto(val style: String, val name: String, val key: String)

@Serializable
data class ChapterDto(val label: String, val start: Float, val end: Float? = null)

@Serializable
data class ElementDto(val element: String, val sec: Float? = null)

@Serializable
data class VideoDto(
    val id: String,
    val channelId: String,
    val title: String,
    val publishedAt: String? = null,
    val thumbnailUrl: String? = null,
    val durationSec: Int? = null,
    val aspect: Float? = null,
    val wasLive: Boolean,
    /** tutorial or other (core's Classifier). */
    val kind: String,
    /** The trick its title names (core's TrickNamer), if any. */
    val trick: TrickDto? = null,
    val chapters: List<ChapterDto> = emptyList(),
    val elements: List<ElementDto> = emptyList(),
)

@Serializable
data class DeletedDto(val channels: List<String> = emptyList(), val videos: List<String> = emptyList())

@Serializable
data class LibraryPage(
    /** Pass as `since` next time. */
    val cursor: String,
    /** More changes wait: call again with [cursor] straight away. */
    val more: Boolean,
    val channels: List<ChannelDto>,
    val videos: List<VideoDto>,
    val deleted: DeletedDto,
)

@Serializable
data class QuotaDto(val day: String, val used: Int, val limit: Int, val refreshReserve: Int, val byPurpose: Map<String, Int>, val byUser: List<QuotaUserDto>)

@Serializable
data class QuotaUserDto(val email: String?, val purpose: String, val units: Int)

@Serializable
data class CatalogHealthDto(
    val channels: Int,
    val videos: Int,
    /** Oldest fetched_at in the catalog; must stay under 30 days old (#45). */
    val oldestFetchedAt: String? = null,
    val olderThanRefresh: Int,
    val olderThanHardStop: Int,
    val activeImports: Int,
)

@Serializable
data class AdminImportDto(
    val id: String,
    val channelId: String,
    val channelTitle: String,
    val status: String,
    val done: Int,
    val total: Int? = null,
    val error: String? = null,
    val createdAt: String,
    val finishedAt: String? = null,
)

fun CatalogChannel.dto() = ChannelDto(id, title, thumbnailUrl, handle, builtIn, importStatus, videoCount, lastSyncedAt?.toString())
fun ImportJob.dto() = ImportDto(channelId, status, done, total, error)

// ---- Channel references --------------------------------------------------------------------

sealed interface ChannelRef {
    data class Id(val id: String) : ChannelRef
    data class Handle(val handle: String) : ChannelRef
}

private val CHANNEL_ID = Regex("""(UC[\w-]{22})""")
private val HANDLE = Regex("""@([\w.-]+)""")

/** An id, @handle or youtube.com link, as the app's Sources screen accepts; null for search text. */
fun parseChannelRef(input: String): ChannelRef? {
    val q = input.trim()
    CHANNEL_ID.find(q)?.let { return ChannelRef.Id(it.value) }
    HANDLE.find(q)?.let { return ChannelRef.Handle("@" + it.groupValues[1]) }
    return null
}

// ---- Routes --------------------------------------------------------------------------------

fun Application.catalogRoutes(ctx: AppContext) = routing {
    authenticate(ACCESS) {
        /** The built-in channels, for the Sources screen, with their catalog state. */
        get("/channels/builtin") {
            val byHandle = ctx.db.tx { query("select * from channels where built_in") { it.toChannel() } }
                .associateBy { it.handle?.lowercase() }
            call.respond(BUILT_IN_CHANNELS.map { BuiltInDto(it.handle, it.name, byHandle[it.handle.lowercase()]?.dto()) })
        }

        /** Finds channels: an id, @handle or link is looked up (1 unit), anything else searched (100). */
        get("/channels/search") {
            val user = call.caller.user
            val q = call.request.queryParameters["q"]?.trim().orEmpty()
            if (q.isEmpty()) return@get call.respond(emptyList<FoundChannelDto>())
            val yt = QuotaYouTube(ctx.youtube, ctx.quota, QuotaPurpose.SEARCH, user.id)
            val found = try {
                when (val ref = parseChannelRef(q)) {
                    is ChannelRef -> listOfNotNull(resolve(ctx, ref, yt))
                    null -> {
                        // A bare word is often a handle: try that first, it's 100 times cheaper.
                        val asHandle = if (q.none { it.isWhitespace() }) resolve(ctx, ChannelRef.Handle("@$q"), yt) else null
                        if (asHandle != null) listOf(asHandle) else {
                            val ids = yt.searchChannels(q, 10)
                            val byId = yt.channels(ids).associateBy { it.id }
                            ids.mapNotNull(byId::get)
                        }
                    }
                }
            } catch (e: QuotaExceeded) {
                throw e.asApiError()
            }
            val inCatalog = ctx.db.tx { query("select id from channels where id = any(?)", found.map { it.id }) { it.getString(1) }.toSet() }
            call.respond(found.map { FoundChannelDto(it.id, it.title, it.handle, it.thumbnailUrl, it.videoCount, it.id in inCatalog) })
        }

        /** A channel's newest uploads, to check it's the right one before adding it. */
        get("/channels/{id}/preview") {
            val id = call.parameters["id"].orEmpty()
            val stored = ctx.db.tx {
                query("select id, title, thumbnail_url, published_at from videos where channel_id = ? order by published_at desc nulls last limit 3", id) {
                    UploadDto(it.getString(1), it.getString(2), it.getString(3), it.instant("published_at")?.toString())
                }
            }
            if (stored.isNotEmpty()) return@get call.respond(stored)
            val yt = QuotaYouTube(ctx.youtube, ctx.quota, QuotaPurpose.SEARCH, call.caller.user.id)
            val uploads = try {
                val playlist = ctx.db.tx { channel(id) }?.uploadsPlaylistId
                    ?: yt.channels(listOf(id)).firstOrNull()?.uploadsPlaylistId
                    ?: throw ApiException(HttpStatusCode.NotFound, "channel_not_found", "No such channel on YouTube.")
                yt.playlistItems(playlist, null, 3).items
            } catch (e: QuotaExceeded) {
                throw e.asApiError()
            }
            call.respond(uploads.map { UploadDto(it.videoId, it.title, it.thumbnailUrl, it.publishedAt?.toString()) })
        }

        /**
         * Adds a channel to the caller's library. Already in the catalog: instant (200). New:
         * stored and queued for import (202); follow it with GET /channels/{id}/import.
         */
        post("/channels") {
            val user = call.caller.user
            val ref = parseChannelRef(call.receive<AddChannelRequest>().channel)
                ?: throw ApiException(HttpStatusCode.BadRequest, "invalid_channel", "Give a channel id, @handle or link. Use /channels/search to find one by name.")
            val known = ctx.db.tx {
                when (ref) {
                    is ChannelRef.Id -> channel(ref.id)
                    is ChannelRef.Handle -> channelByHandle(ref.handle)
                }
            }
            val now = ctx.clock.instant()
            val channel = known ?: run {
                checkImportCap(ctx, user.id)
                val yt = QuotaYouTube(ctx.youtube, ctx.quota, QuotaPurpose.SEARCH, user.id)
                val found = try { resolve(ctx, ref, yt) } catch (e: QuotaExceeded) { throw e.asApiError() }
                    ?: throw ApiException(HttpStatusCode.NotFound, "channel_not_found", "That channel wasn't found on YouTube.")
                ctx.db.tx { lockCatalog(); upsertChannel(found, builtIn = false, now = now); channel(found.id)!! }
            }
            val job = ctx.db.tx {
                lockCatalog()
                followChannel(user.id, channel.id, now)
                if (!channel.backfillDone) queueImport(channel.id, user.id, now) else null
            }
            val fresh = ctx.db.tx { channel(channel.id)!! }
            call.respond(
                if (fresh.backfillDone) HttpStatusCode.OK else HttpStatusCode.Accepted,
                AddChannelResponse(fresh.dto(), job?.dto()),
            )
        }

        /** Import progress for a channel (its latest import job). */
        get("/channels/{id}/import") {
            val id = call.parameters["id"].orEmpty()
            val (ch, job) = ctx.db.tx { channel(id) to latestJob(id) }
            if (ch == null) throw ApiException(HttpStatusCode.NotFound, "not_found")
            call.respond(job?.dto() ?: ImportDto(id, if (ch.backfillDone) "done" else "queued", ch.videoCount, ch.videoCount))
        }

        get("/me/channels") {
            val user = call.caller.user
            call.respond(ctx.db.tx {
                query("select c.* from channels c join user_channels uc on uc.channel_id = c.id where uc.user_id = ? and not uc.deleted order by c.title", user.id) { it.toChannel().dto() }
            })
        }

        delete("/me/channels/{id}") {
            val user = call.caller.user
            val removed = ctx.db.tx { unfollowChannel(user.id, call.parameters["id"].orEmpty(), ctx.clock.instant()) }
            if (!removed) throw ApiException(HttpStatusCode.NotFound, "not_found")
            call.respond(HttpStatusCode.NoContent)
        }

        /**
         * The catalog rows of the caller's channels changed since `since` (0 or absent: all),
         * oldest change first, in pages. With `channel`, only that channel: use since=0 after
         * adding one, because its rows can be older than your cursor.
         */
        get("/library") {
            val user = call.caller.user
            val since = call.request.queryParameters["since"]?.toLongOrNull() ?: 0L
            val only = call.request.queryParameters["channel"]
            val limit = (call.request.queryParameters["limit"]?.toIntOrNull() ?: 1000).coerceIn(1, 5000)
            call.respond(ctx.db.tx { libraryPage(user.id, since, only, limit) })
        }

        adminCatalogRoutes(ctx)
    }
}

private fun Tx.libraryPage(userId: UUID, since: Long, only: String?, limit: Int): LibraryPage {
    val channelFilter = "channel_id in (select channel_id from user_channels where user_id = ? and not deleted)" + if (only != null) " and channel_id = ?" else ""
    val params = listOfNotNull<Any>(userId, only)
    val videos = query(
        "select * from videos where seq > ? and $channelFilter order by seq limit ?",
        since, *params.toTypedArray(), limit + 1,
    ) { r ->
        r.getLong("seq") to VideoDto(
            id = r.getString("id"),
            channelId = r.getString("channel_id"),
            title = r.getString("title"),
            publishedAt = r.instant("published_at")?.toString(),
            thumbnailUrl = r.getString("thumbnail_url"),
            durationSec = r.intOrNull("duration_sec"),
            aspect = r.floatOrNull("aspect"),
            wasLive = r.getBoolean("was_live"),
            kind = r.getString("kind"),
            trick = r.getString("trick_name")?.let { TrickDto(r.getString("trick_style"), it, r.getString("trick_key")) },
        )
    }
    val more = videos.size > limit
    val page = videos.take(limit)
    // Everything up to `upto` is in this page: all of it when there's no more, else up to the
    // last video. Writers hold the catalog lock, so no smaller seq can still commit later.
    val upto = if (more) page.last().first else one(
        "select greatest(coalesce((select max(seq) from channels), 0), coalesce((select max(seq) from videos), 0), coalesce((select max(seq) from catalog_deletions), 0))",
    ) { it.getLong(1) }!!.coerceAtLeast(since)
    val ids = page.map { it.second.id }
    val chapters = query("select * from chapters where video_id = any(?) order by video_id, position", ids) {
        it.getString("video_id") to ChapterDto(it.getString("label"), it.getFloat("start_sec"), it.floatOrNull("end_sec"))
    }.groupBy({ it.first }, { it.second })
    val elements = query("select * from video_elements where video_id = any(?) order by video_id, sec nulls first", ids) {
        it.getString("video_id") to ElementDto(it.getString("element"), it.floatOrNull("sec"))
    }.groupBy({ it.first }, { it.second })
    val channels = query(
        "select * from channels where seq > ? and seq <= ? and ${channelFilter.replace("channel_id", "id")}",
        since, upto, *params.toTypedArray(),
    ) { it.toChannel().dto() }
    val deletions = query(
        "select kind, id from catalog_deletions where seq > ? and seq <= ? and $channelFilter",
        since, upto, *params.toTypedArray(),
    ) { it.getString(1) to it.getString(2) }
    return LibraryPage(
        cursor = upto.toString(),
        more = more,
        channels = channels,
        videos = page.map { (_, v) -> v.copy(chapters = chapters[v.id].orEmpty(), elements = elements[v.id].orEmpty()) },
        deleted = DeletedDto(deletions.filter { it.first == "channel" }.map { it.second }, deletions.filter { it.first == "video" }.map { it.second }),
    )
}

/** Looks a channel up on YouTube by id or handle, paying through [yt]. */
private suspend fun resolve(ctx: AppContext, ref: ChannelRef, yt: YouTube): YtChannel? = when (ref) {
    is ChannelRef.Id -> yt.channels(listOf(ref.id)).firstOrNull()
    is ChannelRef.Handle -> yt.channelByHandle(ref.handle)?.let { it.copy(handle = it.handle ?: ref.handle) }
}

/** At most [QuotaLimits.importsPerUser] new channel imports per user per Pacific day. */
private suspend fun checkImportCap(ctx: AppContext, user: UUID) {
    val startOfDay = ctx.quota.today().atTime(LocalTime.MIDNIGHT).atZone(Quota.PACIFIC).toInstant()
    val started = ctx.db.tx { one("select count(*) from import_jobs where requested_by = ? and created_at >= ?", user, startOfDay) { it.getInt(1) }!! }
    if (started >= ctx.quota.limits.importsPerUser) {
        throw ApiException(HttpStatusCode.TooManyRequests, "import_limit", "You've added ${ctx.quota.limits.importsPerUser} new channels today. Channels already on the server can still be added.")
    }
}

private fun Route.adminCatalogRoutes(ctx: AppContext) {
    get("/admin/imports") {
        call.requireAdmin()
        call.respond(ctx.db.tx {
            query(
                "select j.*, c.title as channel_title from import_jobs j join channels c on c.id = j.channel_id order by j.created_at desc limit 200",
            ) { r ->
                val j = r.toJob()
                AdminImportDto(j.id.toString(), j.channelId, r.getString("channel_title"), j.status, j.done, j.total, j.error, j.createdAt.toString(), j.finishedAt?.toString())
            }
        })
    }

    get("/admin/quota") {
        call.requireAdmin()
        val day = ctx.quota.today()
        val rows = ctx.db.tx {
            query("select q.purpose, q.units, u.email from quota_usage q left join users u on u.id = q.user_id where q.day = ? order by q.units desc", day) {
                QuotaUserDto(it.getString("email"), it.getString("purpose"), it.getInt("units"))
            }
        }
        call.respond(
            QuotaDto(
                day.toString(), rows.sumOf { it.units }, ctx.quota.limits.daily, ctx.quota.limits.refreshReserve,
                rows.groupBy { it.purpose }.mapValues { (_, r) -> r.sumOf { it.units } }, rows,
            ),
        )
    }

    /** The catalog's size and age: nothing may be older than 30 days (#45). */
    get("/admin/catalog") {
        call.requireAdmin()
        val now = ctx.clock.instant()
        val s = ctx.catalog.schedule
        call.respond(ctx.db.tx {
            val oldest = one("select least((select min(fetched_at) from channels), (select min(fetched_at) from videos))") { it.instant("least") }
            CatalogHealthDto(
                channels = one("select count(*) from channels") { it.getInt(1) }!!,
                videos = one("select count(*) from videos") { it.getInt(1) }!!,
                oldestFetchedAt = oldest?.toString(),
                olderThanRefresh = one("select count(*) from videos where fetched_at < ?", now - s.refreshAfter) { it.getInt(1) }!!,
                olderThanHardStop = one("select count(*) from videos where fetched_at < ?", now - s.hardStopAfter) { it.getInt(1) }!!,
                activeImports = one("select count(*) from import_jobs where status in ('queued', 'running')") { it.getInt(1) }!!,
            )
        })
    }
}
