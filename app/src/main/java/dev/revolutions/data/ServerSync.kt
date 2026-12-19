package dev.revolutions.data

import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import dev.revolutions.core.Elements
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import retrofit2.HttpException
import java.time.Instant
import java.util.UUID

/**
 * The client build's sync with the server (#26). Room stays the app's database: the server's
 * library is pulled into it, the user's own data (favorites, loops, fixes, resume points,
 * history, hidden elements, settings) syncs both ways, and every change is written to Room
 * first with a [PendingChange], so the app works offline and uploads when it can.
 *
 * On the first sign-in everything already on the device goes up before anything comes down,
 * so updating from the standalone app keeps every loop, favorite and channel.
 */
class ServerSync(
    private val dao: YoyoDao,
    private val prefs: SharedPreferences,
    private val tokens: TokenStore,
    serverUrl: String,
    /** Applies a synced setting or hidden-element change to the app's settings. */
    private val applySetting: suspend (key: String, value: String?) -> Unit,
    private val applyHidden: suspend (element: String, hidden: Boolean) -> Unit,
    /** Everything to upload on the first sign-in: settings and hidden elements. */
    private val localSettings: () -> Map<String, String?>,
    private val localHidden: () -> Set<String>,
    /** Runs a block as one database transaction (a library page is thousands of rows). */
    private val transaction: suspend (suspend () -> Unit) -> Unit = { it() },
) {
    private val _user = MutableStateFlow(tokens.user?.takeIf { tokens.refreshToken != null })
    /** The signed-in user; null when signed out. */
    val user: StateFlow<ServerUser?> = _user.asStateFlow()

    private val client = ServerClient(serverUrl, tokens) { _user.value = null }
    private val api get() = client.api
    /** The server's browse endpoints (the Contests lists), read straight from the screens. */
    val browse: ServerApi get() = client.api

    private var libraryCursor: String
        get() = prefs.getString(KEY_LIBRARY_CURSOR, "0")!!
        set(v) = prefs.edit { putString(KEY_LIBRARY_CURSOR, v) }
    private var syncCursor: String
        get() = prefs.getString(KEY_SYNC_CURSOR, "0")!!
        set(v) = prefs.edit { putString(KEY_SYNC_CURSOR, v) }
    /** The device's own data has been uploaded (first sign-in); from then on the server leads. */
    private var uploaded: Boolean
        get() = prefs.getBoolean(KEY_UPLOADED, false)
        set(v) = prefs.edit { putBoolean(KEY_UPLOADED, v) }

    // ---- Signing in and out ---------------------------------------------------------------

    /** Signs in with a Google ID token. Throws [ServerException] with not_invited and the like. */
    suspend fun signIn(idToken: String) {
        val res = api.signIn(SignInRequest(idToken, deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()))
        if (!res.isSuccessful) throw res.toServerException()
        val previous = prefs.getString(KEY_ACCOUNT, null)
        val t = res.body()!!
        tokens.save(t)
        if (previous != null && previous != t.user.id) {
            // Another account than last time: start over from its data.
            libraryCursor = "0"; syncCursor = "0"
        }
        prefs.edit { putString(KEY_ACCOUNT, t.user.id) }
        _user.value = t.user
    }

    /**
     * Signs this device out. Data already on the server is removed from the device (it comes
     * back on the next sign-in); before the first upload has finished nothing is removed.
     * Returns true when the local data should be wiped.
     */
    suspend fun signOut(): Boolean {
        runCatching { api.signOut(RefreshRequest(tokens.refreshToken)) }
        tokens.clear()
        _user.value = null
        libraryCursor = "0"; syncCursor = "0"
        return uploaded
    }

    // ---- Recording changes ------------------------------------------------------------------

    suspend fun recordVideo(id: String, at: Long = now()) {
        val v = dao.video(id) ?: return
        put("video", id, serverJson.encodeToString(SyncVideoState.serializer(), v.toSync(at)), at)
    }

    suspend fun recordLoop(s: SegmentEntity, deleted: Boolean = false, at: Long = now()) {
        if (s.source != "user") return
        val syncId = s.syncId ?: UUID.randomUUID().toString().also { if (!deleted) dao.setSyncId(s.id, it) }
        put("loop", syncId, serverJson.encodeToString(SyncLoop.serializer(), s.toSync(syncId, deleted, at)), at)
    }

    suspend fun recordAlias(key: String, name: String?, at: Long = now()) =
        put("alias", key, serverJson.encodeToString(SyncAlias.serializer(), SyncAlias(key, name.orEmpty(), deleted = name == null, updatedAt = iso(at))), at)

    suspend fun recordChannelRemoved(id: String, at: Long = now()) =
        put("channel", id, serverJson.encodeToString(SyncChannel.serializer(), SyncChannel(id, deleted = true, updatedAt = iso(at))), at)

    suspend fun recordSetting(key: String, value: String?, at: Long = now()) =
        put("setting", key, serverJson.encodeToString(SyncSetting.serializer(), SyncSetting(key, value, iso(at))), at)

    suspend fun recordHidden(element: String, hidden: Boolean, at: Long = now()) =
        put("hidden", element, serverJson.encodeToString(SyncHiddenElement.serializer(), SyncHiddenElement(element, deleted = !hidden, updatedAt = iso(at))), at)

    private suspend fun put(kind: String, key: String, json: String, at: Long) = dao.putPending(PendingChange(kind, key, json, at))

    // ---- Syncing ----------------------------------------------------------------------------

    /**
     * One full sync: the first upload if it hasn't happened, then this device's changes up,
     * then the user's data and the library down. Returns how many videos arrived. Throws when
     * the server can't be reached; nothing is lost, the next sync carries on.
     */
    suspend fun sync(report: (String) -> Unit): Int {
        if (_user.value == null) return 0
        if (!uploaded) {
            report("Uploading your loops and favorites…")
            uploadEverything()
        }
        push()
        retryAdds()
        // The library first: the user's rows only apply to videos the device has.
        report("Checking for new videos…")
        val added = pullLibrary(null)
        pullUserData()
        return added
    }

    /**
     * Channels still importing on the server, with their progress, to show while waiting. One
     * that has finished is marked done and its videos fetched.
     */
    suspend fun importing(): List<Pair<ChannelEntity, ServerImport?>> {
        val waiting = mutableListOf<Pair<ChannelEntity, ServerImport?>>()
        for (ch in dao.channelsOnce().filter { !it.backfillDone }) {
            val imp = runCatching { api.importProgress(ch.id) }.getOrNull()
            if (imp != null && (imp.status == "done" || imp.status == "failed")) {
                dao.setImported(ch.id, true, now())
                pullLibrary(ch.id)
            } else waiting += ch to imp
        }
        return waiting
    }

    /** Uploads every pending change, a batch at a time. */
    private suspend fun push() {
        while (true) {
            val batch = dao.pendingUploads(500)
            if (batch.isEmpty()) return
            val changes = SyncChanges(
                channels = batch.decode("channel", SyncChannel.serializer()),
                videoStates = batch.decode("video", SyncVideoState.serializer()),
                loops = batch.decode("loop", SyncLoop.serializer()),
                aliases = batch.decode("alias", SyncAlias.serializer()),
                hiddenElements = batch.decode("hidden", SyncHiddenElement.serializer()),
                settings = batch.decode("setting", SyncSetting.serializer()),
            )
            val result = api.upload(changes)
            // Refused rows can't succeed by retrying; they're logged and dropped like the rest.
            result.rejected.forEach { Log.w(TAG, "Server refused ${it.kind} ${it.id}: ${it.reason}") }
            batch.forEach { dao.donePending(it.kind, it.key, it.at) }
            if (batch.size < 500) return
        }
    }

    private fun <T> List<PendingChange>.decode(kind: String, serializer: KSerializer<T>): List<T> =
        filter { it.kind == kind }.mapNotNull { runCatching { serverJson.decodeFromString(serializer, it.json) }.getOrNull() }

    /**
     * First sign-in: every channel on the device is added on the server (imported there if it
     * doesn't have it), then favorites, loops, fixes, resume points, history, hidden elements
     * and settings go up as changes. Local data stays until the server has it all.
     */
    private suspend fun uploadEverything() {
        val at = now()
        for (ch in dao.channelsOnce()) {
            try {
                api.addChannel(AddChannelRequest(ch.handle ?: ch.id))
            } catch (e: HttpException) {
                // Over the day's new-channel allowance (or gone from YouTube): the rest of the
                // upload goes ahead, and the channel stays on the device to try again later.
                if (e.code() == 429) put("add", ch.id, ch.handle ?: ch.id, at)
                else Log.w(TAG, "Couldn't add ${ch.title} on the server", e)
            }
        }
        dao.videosWithUserData().forEach { put("video", it.id, serverJson.encodeToString(SyncVideoState.serializer(), it.toSync(at)), at) }
        dao.userLoops().forEach { recordLoop(it, at = at) }
        dao.aliasesOnce().forEach { recordAlias(it.key, it.name, at) }
        localHidden().forEach { recordHidden(it, true, at) }
        localSettings().forEach { (k, v) -> if (v != null) recordSetting(k, v, at) }
        push()
        uploaded = true
    }

    /** Channels the first upload couldn't add yet (new-channel allowance); tried on each sync. */
    suspend fun retryAdds() {
        for (p in dao.pendingAdds()) {
            try {
                api.addChannel(AddChannelRequest(p.json))
                dao.donePending(p.kind, p.key, p.at)
            } catch (e: HttpException) {
                if (e.code() != 429) dao.donePending(p.kind, p.key, p.at)
                return
            }
        }
    }

    private suspend fun pullUserData(again: Boolean = true) {
        val waiting = dao.pendingKeys().toSet()
        val followed = mutableSetOf<String>()
        do {
            val page = api.sync(syncCursor)
            // Channels added on another device (or the web): their videos can be older than the
            // library cursor, so they're fetched whole below.
            page.changes.channels.filter { !it.deleted && !dao.hasChannel(it.channelId) }.mapTo(followed) { it.channelId }
            apply(page.changes, waiting)
            syncCursor = page.cursor
        } while (page.more)
        if (followed.isEmpty()) return
        followed.forEach { pullLibrary(it) }
        // The user's rows on those videos were skipped (the videos weren't here): read them again.
        if (again) { syncCursor = "0"; pullUserData(again = false) }
    }

    /** Server rows win, except where this device has a newer change still waiting to go up. */
    private suspend fun apply(c: SyncChanges, waiting: Set<String>) {
        fun waits(kind: String, key: String) = "$kind:$key" in waiting
        for (s in c.settings) if (!waits("setting", s.key)) applySetting(s.key, s.value)
        for (h in c.hiddenElements) if (!waits("hidden", h.element)) applyHidden(h.element, !h.deleted)
        for (a in c.aliases) if (!waits("alias", a.key)) {
            if (a.deleted) dao.deleteAlias(a.key) else dao.upsertAliases(listOf(TrickAlias(a.key, a.name)))
        }
        for (ch in c.channels) if (ch.deleted && !waits("channel", ch.channelId)) dao.deleteChannel(ch.channelId)
        val videos = dao.videosByIds(c.videoStates.map { it.videoId }).associateBy { it.id }
        for (v in c.videoStates) {
            if (waits("video", v.videoId) || v.videoId !in videos) continue
            dao.setUserState(v.videoId, v.favorite, v.userKind, v.userTrick, v.resumeSec, v.lastPlayedAt?.let(::millis))
        }
        for (l in c.loops) {
            if (waits("loop", l.id)) continue
            val existing = dao.loopBySyncId(l.id)
            when {
                l.deleted -> dao.deleteLoopBySyncId(l.id)
                existing != null -> dao.updateSegment(
                    existing.copy(label = l.label, startSec = l.startSec, endSec = l.endSec, lastRate = l.lastRate, lastUsedAt = l.lastUsedAt?.let(::millis)),
                )
                dao.hasVideo(l.videoId) -> dao.insertSegment(
                    SegmentEntity(
                        videoId = l.videoId, label = l.label, startSec = l.startSec, endSec = l.endSec, source = "user",
                        createdAt = millis(l.createdAt), lastUsedAt = l.lastUsedAt?.let(::millis), lastRate = l.lastRate, syncId = l.id,
                    ),
                )
            }
        }
    }

    /**
     * Pulls what changed in the user's channels (or, after adding one, all of [channel]).
     * Returns how many videos were new to the device.
     */
    suspend fun pullLibrary(channel: String?): Int {
        var added = 0
        var newChannel = false
        var cursor = if (channel != null) "0" else libraryCursor
        do {
            val page = api.library(cursor, channel)
            newChannel = newChannel || page.channels.any { dao.channel(it.id)?.title.isNullOrEmpty() }
            transaction { added += store(page) }
            cursor = page.cursor
            if (channel == null) libraryCursor = cursor
        } while (page.more)
        // A channel new to the device (added on another device, say): the user's rows on its
        // videos were skipped before, so read them all again.
        if (newChannel) syncCursor = "0"
        return added
    }

    private suspend fun store(page: LibraryPage): Int {
        val t = now()
        for (c in page.channels) {
            val old = dao.channel(c.id)
            dao.upsertChannel(
                ChannelEntity(
                    id = c.id, title = c.title, thumbnailUrl = c.thumbnailUrl, uploadsPlaylistId = old?.uploadsPlaylistId.orEmpty(),
                    lastSyncedAt = t, handle = c.handle, origin = if (c.builtIn) "builtin" else "user",
                    backfillDone = c.importStatus == "ready" || c.importStatus == "failed",
                ),
            )
        }
        // A video can arrive before its channel's row (another page): keep a placeholder.
        for (id in page.videos.map { it.channelId }.distinct()) {
            if (!dao.hasChannel(id)) dao.upsertChannel(ChannelEntity(id = id, title = "", thumbnailUrl = null, uploadsPlaylistId = ""))
        }
        val known = dao.videosByIds(page.videos.map { it.id }).map { it.id }.toSet()
        dao.insertVideos(page.videos.filter { it.id !in known }.map { VideoEntity(id = it.id, channelId = it.channelId, title = it.title, publishedAt = "", thumbnailUrl = null) })
        for (v in page.videos) {
            dao.setCatalog(
                v.id, v.channelId, v.title, v.publishedAt.orEmpty(), v.thumbnailUrl, v.kind, v.durationSec, v.wasLive, v.aspect, Elements.VERSION,
            )
        }
        val ids = page.videos.map { it.id }
        if (ids.isNotEmpty()) {
            dao.deleteChapters(ids)
            dao.insertSegments(page.videos.flatMap { v -> v.chapters.map { SegmentEntity(videoId = v.id, label = it.label, startSec = it.start, endSec = it.end, source = "chapter") } })
            dao.deleteElements(ids)
            dao.insertElements(page.videos.flatMap { v -> v.elements.map { VideoElement(videoId = v.id, element = it.element, sec = it.sec) } })
        }
        // YouTube data the server could no longer keep current (#45) goes here too. The user's
        // loops on those videos stay on the server.
        if (page.deleted.videos.isNotEmpty()) dao.deleteVideos(page.deleted.videos)
        page.deleted.channels.forEach { dao.deleteChannel(it) }
        return page.videos.count { it.id !in known }
    }

    // ---- Channels -------------------------------------------------------------------------

    suspend fun search(q: String): List<FoundChannel> = api.searchChannels(q)
    suspend fun preview(id: String): List<ServerUpload> = api.preview(id)

    /** Adds a channel (an id or @handle) to the library; it shows up as it imports. */
    suspend fun addChannel(ref: String) {
        val res = api.addChannel(AddChannelRequest(ref))
        // User rows for its videos may be older than the cursor: read them all again.
        syncCursor = "0"
        pullLibrary(res.channel.id)
        pullUserData()
    }

    // ---- Admin ------------------------------------------------------------------------------

    /**
     * An admin call (the Admin page). An error answer becomes a [ServerException] with the
     * server's message; no connection becomes one saying so.
     */
    suspend fun <T> admin(call: suspend ServerApi.() -> retrofit2.Response<T>): T? {
        val res = try { api.call() } catch (e: java.io.IOException) {
            throw ServerException(0, "offline", "Can't reach the server.")
        }
        if (!res.isSuccessful) throw res.toServerException()
        return res.body()
    }

    // ---- Mapping ----------------------------------------------------------------------------

    private fun VideoEntity.toSync(at: Long) = SyncVideoState(
        videoId = id, favorite = favorite, userKind = userKind, userTrick = userTrick, resumeSec = resumeSec,
        lastPlayedAt = lastPlayedAt?.let(::iso), updatedAt = iso(at),
    )

    private fun SegmentEntity.toSync(syncId: String, deleted: Boolean, at: Long) = SyncLoop(
        id = syncId, videoId = videoId, label = label.take(200), startSec = startSec.coerceAtLeast(0f),
        endSec = endSec?.takeIf { it > startSec }, lastRate = lastRate, createdAt = iso(createdAt ?: at),
        lastUsedAt = lastUsedAt?.let(::iso), deleted = deleted, updatedAt = iso(at),
    )

    private companion object {
        const val TAG = "ServerSync"
        const val KEY_LIBRARY_CURSOR = "library_cursor"
        const val KEY_SYNC_CURSOR = "sync_cursor"
        const val KEY_UPLOADED = "uploaded"
        const val KEY_ACCOUNT = "account"
        fun now() = System.currentTimeMillis()
        fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()
        fun millis(s: String): Long = runCatching { Instant.parse(s).toEpochMilli() }.getOrDefault(0L)
    }
}
