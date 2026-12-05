package dev.revolutions.server

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import java.sql.ResultSet
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID

// ---- What clients send and get (#25) -----------------------------------------------------
//
// Times are ISO-8601 instants. `updatedAt` is when the user made the change on their device;
// on upload the newest one wins, per row.

@Serializable
data class SyncChannel(
    val channelId: String,
    val deleted: Boolean = false,
    /** When it was added; defaults to [updatedAt]. */
    val addedAt: String? = null,
    val updatedAt: String,
)

@Serializable
data class SyncVideoState(
    val videoId: String,
    val favorite: Boolean = false,
    /** tutorial or other: the user's override of the catalog's kind. Null follows the catalog. */
    val userKind: String? = null,
    /** Null: the trick from the title. Empty: not one trick. Else the trick's name. */
    val userTrick: String? = null,
    val resumeSec: Float? = null,
    /** Set while the video is in the history. */
    val lastPlayedAt: String? = null,
    val updatedAt: String,
)

@Serializable
data class SyncLoop(
    /** A UUID the client makes, so a loop saved offline keeps its id. */
    val id: String,
    val videoId: String,
    val label: String = "",
    val startSec: Float,
    /** Null: until the end of the video. */
    val endSec: Float? = null,
    /** The speed it last played at: a YouTube rate name, or FRAMES. */
    val lastRate: String? = null,
    val createdAt: String,
    val lastUsedAt: String? = null,
    /** Once deleted, a loop stays deleted. */
    val deleted: Boolean = false,
    val updatedAt: String,
)

@Serializable
data class SyncPlay(
    /** A UUID the client makes, so uploading the same viewing twice stores it once. */
    val id: String,
    val videoId: String,
    val loopId: String? = null,
    val startedAt: String,
    val secondsWatched: Float = 0f,
    val speed: String? = null,
    val deleted: Boolean = false,
    val updatedAt: String,
)

@Serializable
data class SyncAlias(val key: String, val name: String, val deleted: Boolean = false, val updatedAt: String)

@Serializable
data class SyncHiddenElement(val element: String, val deleted: Boolean = false, val updatedAt: String)

@Serializable
data class SyncSetting(
    /** theme, default_speed, frame_step or keep_history. */
    val key: String,
    /** Null: back to the default. */
    val value: String? = null,
    val updatedAt: String,
)

@Serializable
data class SyncChanges(
    val channels: List<SyncChannel> = emptyList(),
    val videoStates: List<SyncVideoState> = emptyList(),
    val loops: List<SyncLoop> = emptyList(),
    val history: List<SyncPlay> = emptyList(),
    val aliases: List<SyncAlias> = emptyList(),
    val hiddenElements: List<SyncHiddenElement> = emptyList(),
    val settings: List<SyncSetting> = emptyList(),
) {
    val size get() = channels.size + videoStates.size + loops.size + history.size + aliases.size + hiddenElements.size + settings.size
}

@Serializable
data class SyncPage(
    /** Pass as `since` next time. */
    val cursor: String,
    /** More changes wait: call again with [cursor] straight away. */
    val more: Boolean,
    val changes: SyncChanges,
)

@Serializable
data class SyncRejected(val kind: String, val id: String, val reason: String)

@Serializable
data class SyncResult(
    /** Rows stored. */
    val applied: Int,
    /** Rows older than what the server has (or a change to a deleted loop): not stored. */
    val ignored: Int,
    /** Rows the server refused; fix or drop them, don't send them again as they are. */
    val rejected: List<SyncRejected>,
)

@Serializable
data class ExportDto(
    val exportedAt: String,
    val user: UserDto,
    val devices: List<DeviceDto>,
    val data: SyncChanges,
)

@Serializable
data class DeleteAccountRequest(
    /** The account's email, typed again to confirm. */
    val email: String,
)

/**
 * Each user's own data (#25). Every write takes the user's lock first ([lockUser]), so their
 * rows commit in seq order and a `since` cursor can't skip one; a trigger gives each written
 * row its seq.
 */
object UserStore {
    const val MAX_CHANGES = 5_000

    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
    private val CHANNEL_ID = Regex("UC[A-Za-z0-9_-]{22}")
    private val KINDS = setOf("tutorial", "other")
    private val THEMES = setOf("System", "Light", "Dark")
    private const val MAX_TEXT = 200

    /** Writers take it exclusively, readers shared. Key space 2002 is this lock's own. */
    fun Tx.lockUser(userId: UUID, shared: Boolean = false) {
        one("select ${if (shared) "pg_advisory_xact_lock_shared" else "pg_advisory_xact_lock"}(2002, hashtext(?))", userId.toString()) { }
    }

    /** Adds a channel to the user's library, or brings back one they removed. */
    fun Tx.followChannel(userId: UUID, channelId: String, now: Instant) {
        lockUser(userId)
        update(
            """
            insert into user_channels (user_id, channel_id, added_at, updated_at) values (?, ?, ?, ?)
            on conflict (user_id, channel_id) do update set deleted = false, added_at = excluded.added_at, updated_at = excluded.updated_at
            where user_channels.deleted
            """,
            userId, channelId, now, now,
        )
    }

    /** Removes a channel from the user's library; false if it wasn't in it. */
    fun Tx.unfollowChannel(userId: UUID, channelId: String, now: Instant): Boolean {
        lockUser(userId)
        return update(
            "update user_channels set deleted = true, updated_at = ? where user_id = ? and channel_id = ? and not deleted",
            now, userId, channelId,
        ) > 0
    }

    // ---- Download ----------------------------------------------------------------------

    /**
     * The user's rows changed since [since], oldest change first, at most [limit]. From 0, deleted
     * rows are left out: a new device has nothing to delete.
     */
    fun Tx.changesSince(userId: UUID, since: Long, limit: Int): SyncPage {
        lockUser(userId, shared = true)
        val live = if (since == 0L) "and not deleted" else ""
        fun <T> rows(table: String, liveFilter: String, map: (ResultSet) -> T): List<Pair<Long, T>> = query(
            "select * from $table where user_id = ? and seq > ? $liveFilter order by seq limit ?", userId, since, limit,
        ) { it.getLong("seq") to map(it) }

        val channels = rows("user_channels", live) { it.toSyncChannel() }
        val states = rows("user_video_state", "") { it.toSyncVideoState() }
        val loops = rows("loops", live) { it.toSyncLoop() }
        val history = rows("play_history", live) { it.toSyncPlay() }
        val aliases = rows("user_trick_aliases", live) { it.toSyncAlias() }
        val hidden = rows("user_hidden_elements", live) { it.toSyncHidden() }
        val settings = rows("user_settings", "") { it.toSyncSetting() }

        // Each list is in seq order and capped at limit, so the limit smallest seqs over all of
        // them are complete: nothing left in any table has a smaller one.
        val all = listOf(channels, states, loops, history, aliases, hidden, settings)
        val seqs = all.flatMap { list -> list.map { it.first } }.sorted()
        val more = seqs.size > limit || all.any { it.size == limit }
        val upTo = if (seqs.size > limit) seqs[limit - 1] else seqs.lastOrNull() ?: since
        // Nothing of this user's is being written (we hold their lock), so when this is the last
        // page, anything they write later gets a seq above the sequence's current value.
        val cursor = if (more) upTo else maxOf(upTo, one("select last_value from user_seq") { it.getLong(1) }!!)
        fun <T> List<Pair<Long, T>>.upTo() = filter { it.first <= upTo }.map { it.second }
        return SyncPage(
            cursor.toString(), more,
            SyncChanges(channels.upTo(), states.upTo(), loops.upTo(), history.upTo(), aliases.upTo(), hidden.upTo(), settings.upTo()),
        )
    }

    // ---- Upload ------------------------------------------------------------------------

    private class Apply(val now: Instant) {
        var applied = 0
        var ignored = 0
        val rejected = mutableListOf<SyncRejected>()

        fun count(rows: Int) { if (rows > 0) applied++ else ignored++ }
        fun reject(kind: String, id: String, reason: String) { rejected += SyncRejected(kind, id.take(64), reason) }

        /** A device's time, no later than the server's: a fast clock can't win every merge. */
        fun time(s: String?): Instant? = s?.let { Instant.parse(it) }?.let { if (it.isAfter(now)) now else it }

        /** Runs [block] for one row, rejecting it if it's malformed. */
        inline fun row(kind: String, id: String, block: () -> Unit) {
            try {
                block()
            } catch (e: InvalidRow) {
                reject(kind, id, e.message ?: "invalid")
            } catch (_: DateTimeParseException) {
                reject(kind, id, "invalid_time")
            } catch (_: IllegalArgumentException) {
                reject(kind, id, "invalid")
            }
        }
    }

    private class InvalidRow(reason: String) : Exception(reason)

    private fun check(ok: Boolean, reason: String) { if (!ok) throw InvalidRow(reason) }
    private fun text(s: String?, reason: String = "too_long") = check(s == null || s.length <= MAX_TEXT, reason)
    private fun Float?.finite() = this == null || isFinite()

    /** Stores what a device changed; per row, the newest updatedAt wins. */
    fun Tx.applyChanges(userId: UUID, changes: SyncChanges, now: Instant): SyncResult {
        if (changes.size > MAX_CHANGES) throw ApiException(HttpStatusCode.PayloadTooLarge, "too_many_changes", "Send at most $MAX_CHANGES changes at a time.")
        lockUser(userId)
        val a = Apply(now)
        // Settings first: turning keep_history off drops the history in the same upload.
        val historyWasKept = keepsHistory(userId)
        changes.settings.forEach { s -> a.row("setting", s.key) { setting(userId, s, a) } }
        val keepHistory = keepsHistory(userId)
        if (historyWasKept && !keepHistory) clearHistory(userId, null, now)

        changes.channels.forEach { c -> a.row("channel", c.channelId) { channel(userId, c, a) } }
        changes.videoStates.forEach { v -> a.row("videoState", v.videoId) { videoState(userId, v, a) } }
        val loopOwners = owners("loops", changes.loops.mapNotNull { runCatching { UUID.fromString(it.id) }.getOrNull() })
        changes.loops.forEach { l -> a.row("loop", l.id) { loop(userId, l, loopOwners, a) } }
        val playOwners = owners("play_history", changes.history.mapNotNull { runCatching { UUID.fromString(it.id) }.getOrNull() })
        changes.history.forEach { p ->
            a.row("history", p.id) { if (!keepHistory && !p.deleted) a.ignored++ else play(userId, p, playOwners, a) }
        }
        changes.aliases.forEach { x -> a.row("alias", x.key) { alias(userId, x, a) } }
        changes.hiddenElements.forEach { h -> a.row("hiddenElement", h.element) { hidden(userId, h, a) } }
        return SyncResult(a.applied, a.ignored, a.rejected)
    }

    private fun Tx.keepsHistory(userId: UUID) =
        one("select value from user_settings where user_id = ? and key = 'keep_history'", userId) { it.getString(1) } != "false"

    /** Who owns each of these ids, to refuse rows that would touch someone else's. */
    private fun Tx.owners(table: String, ids: List<UUID>): Map<UUID, UUID> =
        if (ids.isEmpty()) emptyMap()
        else query("select id, user_id from $table where id::text = any(?)", ids.map { it.toString() }) { it.uuid("id")!! to it.uuid("user_id")!! }.toMap()

    private fun Tx.setting(userId: UUID, s: SyncSetting, a: Apply) {
        val v = s.value
        when (s.key) {
            "theme" -> check(v == null || v in THEMES, "invalid_value")
            "frame_step" -> check(v == null || v.toIntOrNull() in 1..120, "invalid_value")
            "keep_history" -> check(v == null || v == "true" || v == "false", "invalid_value")
            "default_speed" -> check(v == null || v.length <= 20, "invalid_value")
            else -> throw InvalidRow("unknown_setting")
        }
        a.count(update(
            """
            insert into user_settings (user_id, key, value, updated_at) values (?, ?, ?, ?)
            on conflict (user_id, key) do update set value = excluded.value, updated_at = excluded.updated_at
            where excluded.updated_at > user_settings.updated_at
            """,
            userId, s.key, v, a.time(s.updatedAt),
        ))
    }

    private fun Tx.channel(userId: UUID, c: SyncChannel, a: Apply) {
        check(CHANNEL_ID.matches(c.channelId), "invalid_id")
        val updated = a.time(c.updatedAt)!!
        // Adding a channel the catalog doesn't have needs an import: POST /channels does that.
        if (!c.deleted && one("select 1 from channels where id = ?", c.channelId) { 1 } == null) throw InvalidRow("not_in_catalog")
        a.count(update(
            """
            insert into user_channels (user_id, channel_id, added_at, updated_at, deleted) values (?, ?, ?, ?, ?)
            on conflict (user_id, channel_id) do update set
                deleted = excluded.deleted, updated_at = excluded.updated_at,
                added_at = case when user_channels.deleted and not excluded.deleted then excluded.added_at else user_channels.added_at end
            where excluded.updated_at > user_channels.updated_at
            """,
            userId, c.channelId, a.time(c.addedAt) ?: updated, updated, c.deleted,
        ))
    }

    private fun Tx.videoState(userId: UUID, v: SyncVideoState, a: Apply) {
        check(VIDEO_ID.matches(v.videoId), "invalid_id")
        check(v.userKind == null || v.userKind in KINDS, "invalid_kind")
        text(v.userTrick)
        check(v.resumeSec.finite() && (v.resumeSec ?: 0f) >= 0f, "invalid_time")
        a.count(update(
            """
            insert into user_video_state (user_id, video_id, favorite, user_kind, user_trick, resume_sec, last_played_at, updated_at)
            values (?, ?, ?, ?, ?, ?, ?, ?)
            on conflict (user_id, video_id) do update set
                favorite = excluded.favorite, user_kind = excluded.user_kind, user_trick = excluded.user_trick,
                resume_sec = excluded.resume_sec, last_played_at = excluded.last_played_at, updated_at = excluded.updated_at
            where excluded.updated_at > user_video_state.updated_at
            """,
            userId, v.videoId, v.favorite, v.userKind, v.userTrick, v.resumeSec, a.time(v.lastPlayedAt), a.time(v.updatedAt),
        ))
    }

    private fun Tx.loop(userId: UUID, l: SyncLoop, owners: Map<UUID, UUID>, a: Apply) {
        val id = UUID.fromString(l.id)
        check(owners[id].let { it == null || it == userId }, "not_yours")
        check(VIDEO_ID.matches(l.videoId), "invalid_id")
        text(l.label)
        check(l.lastRate == null || l.lastRate.length <= 20, "invalid_rate")
        check(l.startSec.isFinite() && l.startSec >= 0f, "invalid_range")
        check(l.endSec.finite() && (l.endSec == null || l.endSec > l.startSec), "invalid_range")
        // A delete always wins, and a deleted loop stays deleted.
        a.count(update(
            """
            insert into loops (id, user_id, video_id, label, start_sec, end_sec, last_rate, created_at, last_used_at, updated_at, deleted)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            on conflict (id) do update set
                video_id = excluded.video_id, label = excluded.label, start_sec = excluded.start_sec, end_sec = excluded.end_sec,
                last_rate = excluded.last_rate, last_used_at = excluded.last_used_at, updated_at = excluded.updated_at,
                deleted = excluded.deleted
            where loops.user_id = excluded.user_id and not loops.deleted
                and (excluded.deleted or excluded.updated_at > loops.updated_at)
            """,
            id, userId, l.videoId, l.label, l.startSec, l.endSec, l.lastRate, a.time(l.createdAt), a.time(l.lastUsedAt), a.time(l.updatedAt), l.deleted,
        ))
    }

    private fun Tx.play(userId: UUID, p: SyncPlay, owners: Map<UUID, UUID>, a: Apply) {
        val id = UUID.fromString(p.id)
        check(owners[id].let { it == null || it == userId }, "not_yours")
        check(VIDEO_ID.matches(p.videoId), "invalid_id")
        val loop = p.loopId?.let { UUID.fromString(it) }
        check(p.secondsWatched.isFinite() && p.secondsWatched >= 0f, "invalid_time")
        check(p.speed == null || p.speed.length <= 20, "invalid_rate")
        a.count(update(
            """
            insert into play_history (id, user_id, video_id, loop_id, started_at, seconds_watched, speed, updated_at, deleted)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?)
            on conflict (id) do update set
                seconds_watched = excluded.seconds_watched, speed = excluded.speed, updated_at = excluded.updated_at,
                deleted = excluded.deleted
            where play_history.user_id = excluded.user_id and not play_history.deleted
                and (excluded.deleted or excluded.updated_at > play_history.updated_at)
            """,
            id, userId, p.videoId, loop, a.time(p.startedAt), p.secondsWatched, p.speed, a.time(p.updatedAt), p.deleted,
        ))
    }

    private fun Tx.alias(userId: UUID, x: SyncAlias, a: Apply) {
        check(x.key.isNotBlank(), "invalid_id")
        text(x.key); text(x.name)
        check(x.deleted || x.name.isNotBlank(), "invalid_name")
        a.count(update(
            """
            insert into user_trick_aliases (user_id, key, name, updated_at, deleted) values (?, ?, ?, ?, ?)
            on conflict (user_id, key) do update set name = excluded.name, updated_at = excluded.updated_at, deleted = excluded.deleted
            where excluded.updated_at > user_trick_aliases.updated_at
            """,
            userId, x.key, x.name, a.time(x.updatedAt), x.deleted,
        ))
    }

    private fun Tx.hidden(userId: UUID, h: SyncHiddenElement, a: Apply) {
        check(h.element.isNotBlank(), "invalid_id")
        text(h.element)
        a.count(update(
            """
            insert into user_hidden_elements (user_id, element, updated_at, deleted) values (?, ?, ?, ?)
            on conflict (user_id, element) do update set updated_at = excluded.updated_at, deleted = excluded.deleted
            where excluded.updated_at > user_hidden_elements.updated_at
            """,
            userId, h.element, a.time(h.updatedAt), h.deleted,
        ))
    }

    // ---- History, export, deletion -----------------------------------------------------

    /**
     * Empties the history, or one video's ([videoId]). Resume points stay, as in the app. Returns
     * whether anything was removed.
     */
    fun Tx.clearHistory(userId: UUID, videoId: String?, now: Instant): Boolean {
        lockUser(userId)
        val video = if (videoId != null) "and video_id = ?" else ""
        val args = listOfNotNull<Any>(now, userId, videoId).toTypedArray()
        val plays = update("update play_history set deleted = true, updated_at = ? where user_id = ? $video and not deleted", *args)
        val states = update("update user_video_state set last_played_at = null, updated_at = ? where user_id = ? $video and last_played_at is not null", *args)
        return plays + states > 0
    }

    /** Everything of the user's that isn't deleted. */
    fun Tx.export(userId: UUID): SyncChanges {
        lockUser(userId, shared = true)
        fun <T> rows(table: String, order: String, live: Boolean = true, map: (ResultSet) -> T) =
            query("select * from $table where user_id = ? ${if (live) "and not deleted" else ""} order by $order", userId, map = map)
        return SyncChanges(
            channels = rows("user_channels", "added_at") { it.toSyncChannel() },
            videoStates = rows("user_video_state", "video_id", live = false) { it.toSyncVideoState() },
            loops = rows("loops", "created_at") { it.toSyncLoop() },
            history = rows("play_history", "started_at") { it.toSyncPlay() },
            aliases = rows("user_trick_aliases", "key") { it.toSyncAlias() },
            hiddenElements = rows("user_hidden_elements", "element") { it.toSyncHidden() },
            settings = rows("user_settings", "key", live = false) { it.toSyncSetting() },
        )
    }

    private fun ResultSet.ts(column: String) = instant(column)?.toString()

    private fun ResultSet.toSyncChannel() = SyncChannel(getString("channel_id"), getBoolean("deleted"), ts("added_at"), ts("updated_at")!!)
    private fun ResultSet.toSyncVideoState() = SyncVideoState(
        getString("video_id"), getBoolean("favorite"), getString("user_kind"), getString("user_trick"),
        floatOrNull("resume_sec"), ts("last_played_at"), ts("updated_at")!!,
    )
    private fun ResultSet.toSyncLoop() = SyncLoop(
        uuid("id").toString(), getString("video_id"), getString("label"), getFloat("start_sec"), floatOrNull("end_sec"),
        getString("last_rate"), ts("created_at")!!, ts("last_used_at"), getBoolean("deleted"), ts("updated_at")!!,
    )
    private fun ResultSet.toSyncPlay() = SyncPlay(
        uuid("id").toString(), getString("video_id"), uuid("loop_id")?.toString(), ts("started_at")!!,
        getFloat("seconds_watched"), getString("speed"), getBoolean("deleted"), ts("updated_at")!!,
    )
    private fun ResultSet.toSyncAlias() = SyncAlias(getString("key"), getString("name"), getBoolean("deleted"), ts("updated_at")!!)
    private fun ResultSet.toSyncHidden() = SyncHiddenElement(getString("element"), getBoolean("deleted"), ts("updated_at")!!)
    private fun ResultSet.toSyncSetting() = SyncSetting(getString("key"), getString("value"), ts("updated_at")!!)
}
