package dev.revolutions.data

import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import dev.revolutions.BuildConfig
import dev.revolutions.core.BuiltInChannel
import dev.revolutions.core.ChapterParser
import dev.revolutions.core.Classifier
import dev.revolutions.core.Elements
import dev.revolutions.core.TrickNamer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the background sync is doing, for the library's status line. */
data class SyncStatus(
    val running: Boolean = false,
    val message: String? = null,
    /** 0..1 while importing channels, null when there's nothing to measure. */
    val progress: Float? = null,
)

/**
 * Owns all YouTube syncing. Work runs in [scope] (the application's scope), so it keeps going
 * when the user leaves the library screen, and every step is saved as it goes so a sync that
 * is interrupted (app closed, no network) picks up where it stopped on the next launch.
 */
class Repository(
    private val dao: YoyoDao,
    private val api: YouTubeApi,
    private val scope: CoroutineScope,
    private val prefs: SharedPreferences,
    /** Server sync; null only in a local build without SERVER_URL, which talks to YouTube itself. */
    val server: ServerSync? = null,
) {
    private val key = BuildConfig.YOUTUBE_API_KEY
    private val syncLock = Mutex()
    /** Guards checks for new uploads, which both startup sync and pull-to-refresh run. */
    private val refreshLock = Mutex()
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    val channels = dao.channels()
    val channelSummaries = dao.channelSummaries()
    /** A channel's videos, or every video in Tricks; [q] searches titles by keyword ([Search]). */
    fun videos(channelId: String?, q: String, onlyFav: Boolean): Flow<List<VideoEntity>> {
        val search = Search(q)
        return dao.videos(channelId, search.longestWord, onlyFav).map { search.filter(it) { v -> v.title } }.flowOn(Dispatchers.Default)
    }

    /** What a search of Tricks would miss: matching videos not classified as tutorials. */
    fun outOfTricks(q: String, onlyFav: Boolean): Flow<List<VideoEntity>> {
        val search = Search(q)
        return dao.outOfTricks(search.longestWord, onlyFav).map { search.filter(it) { v -> v.title } }.flowOn(Dispatchers.Default)
    }
    fun segments(videoId: String) = dao.segments(videoId)
    suspend fun video(id: String) = dao.video(id)
    suspend fun toggleFavorite(id: String) { dao.toggleFavorite(id); changed(id) }
    /**
     * Deletes a channel with its videos, favorites, sections and saved loops (cascading). In
     * the client build it leaves the user's library on the server too; their loops stay there.
     */
    suspend fun deleteChannel(id: String) { dao.deleteChannel(id); server?.recordChannelRemoved(id); pushSoon() }
    suspend fun loopCount(channelId: String) = dao.loopCount(channelId)
    suspend fun saveSegment(s: SegmentEntity): Long {
        val id = dao.insertSegment(s)
        dao.segment(id)?.let { server?.recordLoop(it) }
        pushSoon()
        return id
    }
    suspend fun deleteSegment(s: SegmentEntity) { dao.deleteSegment(s); server?.recordLoop(s, deleted = true); pushSoon() }
    suspend fun updateSegment(s: SegmentEntity) { dao.updateSegment(s); dao.segment(s.id)?.let { server?.recordLoop(it) }; pushSoon() }

    /** Client build: records a video's user fields for upload. */
    private suspend fun changed(vararg ids: String) {
        val srv = server ?: return
        ids.forEach { srv.recordVideo(it) }
        pushSoon()
    }

    /** Client build: uploads changes shortly after they're made (several quick edits go together). */
    private fun pushSoon(delayMs: Long = 2000) {
        if (server == null) return
        scope.launch {
            kotlinx.coroutines.delay(delayMs)
            val tutorials = tutorialEditsWaiting
            tutorialEditsWaiting = false
            runSync()
            if (tutorials) _tutorialEdits.value++
        }
    }

    /** A trick or Tutorials change waits to go up; the server's lists change once it has. */
    @Volatile private var tutorialEditsWaiting = false
    private val _tutorialEdits = MutableStateFlow(0)
    /**
     * Client build: bumped once the server has a change to the user's tricks or Tutorials (a
     * rename, a video's trick, in or out of Tutorials), so its lists can be read again.
     */
    val tutorialEdits: StateFlow<Int> = _tutorialEdits

    private suspend fun tutorialsChanged(vararg ids: String) {
        tutorialEditsWaiting = true
        ids.forEach { server?.recordVideo(it) }
        // Sooner than other edits: the lists are waiting on it.
        pushSoon(300)
    }

    /** Client build: the library's rows for a trick the server listed, to rename it. */
    suspend fun trickGroupOf(key: String, name: String, style: String, ids: List<String>): TrickGroup {
        val titles = dao.channelsOnce().associate { it.id to it.title }
        val videos = ids.chunked(900).flatMap { dao.videosByIds(it) }.associateBy { it.id }
        return TrickGroup(key, name, style, ids.mapNotNull { id -> videos[id]?.let { VideoWithChannel(it, titles[it.channelId].orEmpty()) } })
    }
    suspend fun segment(id: Long) = dao.segment(id)

    /**
     * The indexes below are built from every video, which takes a moment on a big library. Each
     * is built once and shared by every screen (kept for [INDEX_KEEP_MS] after the last one
     * leaves), instead of each screen running the query and the build again; null until the
     * first build is done. While a sync writes, rebuilds that would be stale at once are skipped
     * (conflate).
     */
    private fun <T> Flow<T>.shared(): StateFlow<T?> =
        conflate().flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(INDEX_KEEP_MS), null)

    /** Every video in Tricks, grouped by the trick it teaches. */
    val trickIndex: StateFlow<TrickIndex?> =
        combine(dao.tricksWithChannel().conflate(), dao.trickAliases()) { v, a -> TrickIndex.build(v, a) }.shared()

    /** The library's rows for [ids], by id: a server-listed video with the user's state. */
    fun videosById(ids: List<String>): Flow<Map<String, VideoEntity>> =
        if (ids.isEmpty()) kotlinx.coroutines.flow.flowOf(emptyMap())
        else ids.chunked(900).map { dao.videosFlow(it) }.let { flows -> combine(flows) { parts -> parts.flatMap { it.toList() }.associateBy { it.id } } }

    /** Contest freestyles (#68), read from every video's title and grouped. */
    val contestIndex: StateFlow<ContestIndex?> = dao.allWithChannel().conflate().map { ContestIndex.build(it) }.shared()

    /** Puts one video under [name]; null = back to automatic, "" = not one trick. */
    suspend fun setVideoTrick(id: String, name: String?) { dao.setUserTrick(id, name?.trim()); tutorialsChanged(id) }

    /**
     * Renames a trick, or merges it into another when [name] matches one. Applies to the
     * automatic names in the group (and to videos imported later) and to manual assignments.
     * Returns a function that undoes it.
     */
    suspend fun renameTrick(group: TrickGroup, name: String): suspend () -> Unit {
        val clean = name.trim().ifEmpty { return {} }
        val autoKeys = group.videos.filter { it.video.userTrick == null }
            .mapNotNull { TrickNamer.name(it.video.title, it.channelTitle)?.key }.distinct()
        val previousAliases = dao.aliases(autoKeys)
        val previousUserTricks = group.videos.mapNotNull { vc -> vc.video.userTrick?.takeIf { it.isNotEmpty() }?.let { vc.video.id to it } }
        dao.upsertAliases(autoKeys.map { TrickAlias(it, clean) })
        dao.renameUserTricks(group.videos.map { it.video.id }, clean)
        autoKeys.forEach { server?.recordAlias(it, clean) }
        tutorialsChanged(*previousUserTricks.map { it.first }.toTypedArray())
        return {
            dao.deleteAliases(autoKeys)
            dao.upsertAliases(previousAliases)
            previousUserTricks.forEach { (id, n) -> dao.setUserTrick(id, n) }
            val before = previousAliases.associateBy { it.key }
            autoKeys.forEach { server?.recordAlias(it, before[it]?.name) }
            tutorialsChanged(*previousUserTricks.map { it.first }.toTypedArray())
        }
    }

    /** Records that a saved loop was practised, and at what speed, for the recent list. */
    fun markLoopUsed(id: Long, rate: String) {
        scope.launch {
            dao.markLoopUsed(id, System.currentTimeMillis(), rate)
            dao.segment(id)?.let { server?.recordLoop(it) }
        }
    }

    /**
     * The library's "pick up where you left off" row: saved loops, plus partly watched videos
     * that have a loop saved for them, newest first.
     */
    val recent: Flow<List<RecentItem>> =
        combine(dao.recentLoops(RECENT_LIMIT), dao.continueVideos(RECENT_LIMIT)) { loops, videos ->
            (loops.map { RecentItem.Loop(it) } + videos.map { RecentItem.Continue(it) })
                .sortedByDescending { it.at }
                .take(RECENT_LIMIT)
        }

    /**
     * The video's width/height ratio. Stored ones are free; otherwise one videos.list call
     * (1 unit), saved for next time. Null if it can't be fetched (e.g. offline).
     */
    suspend fun videoAspect(id: String): Float? {
        dao.video(id)?.aspect?.let { return it }
        if (server != null || key.isBlank()) return null
        return try {
            api.videos(id, part = "player", key = key).items.firstOrNull()?.aspect?.also { dao.setAspect(id, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't fetch the shape of $id", e)
            null
        }
    }

    /**
     * Remembers where the user left a video. Runs in the app scope so it completes even as
     * the player screen is torn down. Near the start or end counts as "start from the top".
     */
    fun rememberPosition(id: String, sec: Float, durationSec: Float) {
        val resume = sec.takeIf {
            durationSec >= RESUME_MIN_VIDEO_SEC && it >= RESUME_MIN_SEC && it <= durationSec - RESUME_END_MARGIN_SEC
        }
        scope.launch { dao.setResume(id, resume, System.currentTimeMillis()); server?.recordVideo(id) }
    }

    /**
     * Videos the user has watched, most recent first. A video counts once it has loaded in the
     * player; [rememberPosition] stamps it on leaving. Stored on the device only.
     */
    val history = dao.history()
    val favorites = dao.favorites()

    /** Takes one video out of the history; returns a function that puts it back. */
    suspend fun removeFromHistory(id: String): suspend () -> Unit {
        val at = dao.video(id)?.lastPlayedAt
        dao.setLastPlayed(id, null)
        changed(id)
        return { if (at != null) { dao.setLastPlayed(id, at); changed(id) } }
    }

    /**
     * Empties the history (resume points stay, so videos still pick up where they were left).
     * Returns a function that undoes it.
     */
    suspend fun clearHistory(): suspend () -> Unit {
        val previous = dao.playedAt()
        dao.clearHistory()
        changed(*previous.map { it.id }.toTypedArray())
        return { dao.setPlayedAt(previous); changed(*previous.map { it.id }.toTypedArray()) }
    }

    /** Move a video into or out of the Tricks view. Pass null to go back to the automatic choice. */
    suspend fun setInTricks(id: String, inTricks: Boolean?) {
        dao.setUserKind(id, inTricks?.let { if (it) Classifier.TUTORIAL else Classifier.OTHER })
        tutorialsChanged(id)
    }

    /** Starts (or joins) a full sync in the background. Safe to call repeatedly. */
    fun syncInBackground() {
        scope.launch { runSync() }
    }

    /**
     * Checks every fully imported channel for new uploads (usually 1 unit each) and returns
     * how many videos were added. Channels still on their first import are left to the
     * background sync, which already fetched their newest page.
     */
    suspend fun refreshNew(): Int = refreshLock.withLock {
        server?.let { srv ->
            check(srv.user.value != null) { "Sign in to sync" }
            return@withLock syncLock.withLock { srv.sync { } }
        }
        requireKey()
        var added = 0
        for (ch in dao.channelsOnce().filter { it.backfillDone }) step { added += syncNew(ch) }
        added
    }

    /** True while any channel is still on its first import. */
    suspend fun hasPendingImports() = dao.channelsOnce().any { !it.backfillDone }

    /** Resolves a built-in channel by handle, stores it and starts importing its videos. */
    suspend fun addBuiltIn(channel: BuiltInChannel) {
        server?.let { it.addChannel(channel.handle); syncInBackground(); return }
        requireKey()
        val item = api.channels(forHandle = channel.handle, key = key).items.firstOrNull()
            ?: error("${channel.name} wasn't found on YouTube")
        if (dao.hasChannel(item.id)) dao.setOrigin(item.id, channel.handle, ORIGIN_BUILTIN)
        else dao.upsertChannel(item.toEntity(handle = channel.handle, origin = ORIGIN_BUILTIN))
        syncInBackground()
    }

    /**
     * Finds channels for the Sources screen. A link, channel ID or @handle is looked up directly
     * (1 unit); anything else is a YouTube search (100 units), so call this on submit only.
     */
    suspend fun findChannels(input: String): List<ChannelItem> {
        val q = input.trim()
        if (q.isEmpty()) return emptyList()
        server?.let { srv ->
            return srv.search(q).map {
                ChannelItem(it.id, ChannelSnippet(it.title, it.handle, Thumbs(medium = it.thumbnailUrl?.let(::Thumb))), ChannelContentDetails(RelatedPlaylists("")))
            }
        }
        requireKey()
        val looksExact = q.startsWith("@") || q.contains("youtube.com") || Regex("""^UC[\w-]{22}$""").matches(q)
        if (looksExact) return listOfNotNull(resolveChannel(q))
        val ids = api.searchChannels(q = q, maxResults = 10, key = key).items.mapNotNull { it.id.channelId }
        if (ids.isEmpty()) return emptyList()
        val byId = api.channels(id = ids.joinToString(","), key = key).items.associateBy { it.id }
        return ids.mapNotNull(byId::get) // keep YouTube's relevance order
    }

    /**
     * A found channel's newest uploads, so the user can check it's the right one before adding
     * it. One page of its uploads playlist: 1 unit. Nothing is stored.
     */
    suspend fun newestUploads(item: ChannelItem, count: Int = 3): List<PlaylistItem> {
        server?.let { srv ->
            return srv.preview(item.id).take(count).map {
                PlaylistItem(PlaylistSnippet(it.title, "", it.publishedAt.orEmpty(), Thumbs(medium = it.thumbnailUrl?.let(::Thumb))), PlaylistContentDetails(it.videoId, it.publishedAt))
            }
        }
        requireKey()
        return api.playlistItems(item.contentDetails.relatedPlaylists.uploads, maxResults = count, key = key).items
    }

    /** Stores a channel found by [findChannels] as user-added and starts importing it. */
    suspend fun addFound(item: ChannelItem) {
        server?.let { it.addChannel(item.id); syncInBackground(); return }
        if (!dao.hasChannel(item.id)) dao.upsertChannel(item.toEntity())
        syncInBackground()
    }

    private fun requireKey() = check(key.isNotBlank()) { "Set YOUTUBE_API_KEY in local.properties" }

    private suspend fun runSync() {
        server?.let { return runServerSync(it) }
        reclassifyIfRulesChanged()
        if (key.isBlank()) {
            _status.value = SyncStatus(message = "Set YOUTUBE_API_KEY in local.properties")
            return
        }
        if (!syncLock.tryLock()) return // a sync is already running; it will cover this request
        try {
            val all = dao.channelsOnce()
            if (all.isEmpty()) { _status.value = SyncStatus(); return }
            _status.value = SyncStatus(running = true, message = "Checking for new videos…")

            // New videos on channels that are fully imported: usually one call each.
            refreshNew()

            // Channels still importing: newest page of each first so every channel shows up
            // quickly, then the rest of their history.
            val importing = all.filter { !it.backfillDone }
            importing.forEachIndexed { i, ch ->
                if (ch.backfillToken == null) {
                    report("Importing ${ch.title}", i, importing.size)
                    step { backfillPage(ch, null) }
                }
            }
            // Videos stored before classification existed (or by an interrupted sync).
            classifyPending()
            for ((i, ch) in importing.withIndex()) {
                report("Importing ${ch.title}", i, importing.size)
                step { backfillRest(ch.id) }
            }

            classifyPending()
            findElementsPending()
            _status.value = SyncStatus()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sync failed", e)
            _status.value = SyncStatus(message = "Sync stopped: ${e.message ?: "network error"}. It will resume next time.")
        } finally {
            syncLock.unlock()
        }
    }

    /**
     * Client build: one sync with the server, then, while channels are still importing there,
     * their progress and another look every half minute.
     */
    private suspend fun runServerSync(srv: ServerSync) {
        if (srv.user.value == null) { _status.value = SyncStatus(message = "Not signed in: changes stay on this phone"); return }
        if (!syncLock.tryLock()) return
        var importing = false
        try {
            srv.sync { _status.value = SyncStatus(running = true, message = it) }
            val waiting = srv.importing()
            importing = waiting.isNotEmpty()
            _status.value = if (!importing) SyncStatus() else {
                val (ch, imp) = waiting.first()
                val total = imp?.total
                SyncStatus(
                    running = true,
                    message = "Importing ${ch.title.ifEmpty { "a channel" }} on the server" +
                        (if (imp != null) " (${imp.done}${total?.let { " of $it" } ?: ""} videos)" else "") +
                        (if (waiting.size > 1) " and ${waiting.size - 1} more" else ""),
                    progress = if (imp != null && total != null && total > 0) imp.done.toFloat() / total else null,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Server sync failed", e)
            _status.value = SyncStatus(message = "Offline: changes are saved and will sync later.")
        } finally {
            syncLock.unlock()
        }
        if (importing) scope.launch { kotlinx.coroutines.delay(30_000); runSync() }
    }

    private fun report(message: String, done: Int, total: Int) {
        _status.value = SyncStatus(running = true, message = "$message (${done + 1} of $total)", progress = done.toFloat() / total)
    }

    /** Runs one channel's step; a failure is logged and skipped so the other channels still sync. */
    private suspend fun step(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Channel sync step failed", e)
        }
    }

    private fun ChannelItem.toEntity(handle: String? = null, origin: String = ORIGIN_USER) = ChannelEntity(
        id = id,
        title = snippet.title,
        thumbnailUrl = snippet.thumbnails.listSize(),
        uploadsPlaylistId = contentDetails.relatedPlaylists.uploads,
        handle = handle,
        origin = origin,
    )

    private suspend fun resolveChannel(input: String): ChannelItem? {
        val idFromUrl = Regex("""(UC[\w-]{22})""").find(input)?.value
        val handle = Regex("""@([\w.-]+)""").find(input)?.groupValues?.get(1)
        return when {
            idFromUrl != null -> api.channels(id = idFromUrl, key = key).items.firstOrNull()
            handle != null -> api.channels(forHandle = "@$handle", key = key).items.firstOrNull()
            else -> {
                // Try it as a bare handle first (cheap), then fall back to search.
                api.channels(forHandle = "@" + input.replace(" ", ""), key = key).items.firstOrNull()
                    ?: api.searchChannels(q = input, key = key).items.firstOrNull()?.id?.channelId
                        ?.let { api.channels(id = it, key = key).items.firstOrNull() }
            }
        }
    }

    /** Continues a channel's first import from its saved page until the end of its uploads. */
    private suspend fun backfillRest(channelId: String) {
        var ch = dao.channelsOnce().first { it.id == channelId }
        while (!ch.backfillDone) {
            backfillPage(ch, ch.backfillToken)
            ch = dao.channelsOnce().first { it.id == channelId }
        }
        dao.markSynced(ch.id, System.currentTimeMillis())
    }

    /** One page of the first import. Videos already stored are skipped, not treated as the end. */
    private suspend fun backfillPage(ch: ChannelEntity, token: String?) {
        val next = storePage(ch, token, stopAtKnown = false).nextToken
        dao.setBackfill(ch.id, next, done = next == null)
    }

    /**
     * Pages the uploads playlist (newest first) and stops at the first video already stored,
     * so a routine refresh is usually a single 1-unit call per channel.
     */
    private suspend fun syncNew(ch: ChannelEntity): Int {
        var token: String? = null
        var added = 0
        do {
            val page = storePage(ch, token, stopAtKnown = true)
            added += page.added
            token = page.nextToken
        } while (token != null && !page.hitKnown)
        dao.markSynced(ch.id, System.currentTimeMillis())
        return added
    }

    private class PageResult(val nextToken: String?, val hitKnown: Boolean, val added: Int)

    private suspend fun storePage(ch: ChannelEntity, token: String?, stopAtKnown: Boolean): PageResult {
        val page = api.playlistItems(ch.uploadsPlaylistId, token, key = key)
        val fresh = mutableListOf<VideoEntity>()
        val chapters = mutableListOf<SegmentEntity>()
        var hitKnown = false
        for (it in page.items) {
            val vid = it.contentDetails.videoId
            if (dao.hasVideo(vid)) {
                hitKnown = true
                if (stopAtKnown) break else continue
            }
            if (it.snippet.title == "Private video" || it.snippet.title == "Deleted video") continue
            fresh += VideoEntity(
                id = vid,
                channelId = ch.id,
                title = it.snippet.title,
                publishedAt = it.contentDetails.videoPublishedAt ?: it.snippet.publishedAt,
                thumbnailUrl = it.snippet.thumbnails.listSize(),
            )
            // Descriptions are only needed for chapters: parse here, never store them
            // (they'd be ~75% of the database). Re-fetch if chapter parsing changes.
            ChapterParser.parse(it.snippet.description).mapTo(chapters) { c ->
                SegmentEntity(videoId = vid, label = c.label, startSec = c.start, endSec = c.end, source = "chapter")
            }
        }
        dao.insertVideos(fresh)
        dao.insertSegments(chapters)
        // Elements come from the same title and description, so finding them here is free.
        val descriptions = page.items.associate { it.contentDetails.videoId to it.snippet.description }
        storeElements(fresh.associate { v -> v.id to Elements.scan(v.title, descriptions[v.id].orEmpty()) })
        classify(fresh.map { VideoTitle(it.id, it.title) })
        return PageResult(page.nextPageToken, hitKnown, fresh.size)
    }

    /** Re-applies the classifier to stored videos after its rules change. No API calls. */
    private suspend fun reclassifyIfRulesChanged() {
        if (prefs.getInt(PREF_CLASSIFIER_VERSION, 1) >= Classifier.VERSION) return
        val changed = dao.classified().mapNotNull { v ->
            Classifier.classify(v.title, v.durationSec, v.wasLive).takeIf { it != v.kind }?.let { KindUpdate(v.id, it) }
        }
        dao.setKinds(changed)
        Log.i(TAG, "Classifier v${Classifier.VERSION}: re-tagged ${changed.size} videos")
        prefs.edit { putInt(PREF_CLASSIFIER_VERSION, Classifier.VERSION) }
    }

    /** Classifies anything left unclassified, e.g. videos stored before classification existed. */
    private suspend fun classifyPending() {
        while (true) {
            val batch = dao.unclassified(50)
            if (batch.isEmpty()) return
            _status.value = SyncStatus(running = true, message = "Sorting tutorials from other videos…")
            classify(batch)
        }
    }

    /** Replaces the stored element mentions of these videos, and marks them as looked at. */
    private suspend fun storeElements(found: Map<String, List<Elements.Mention>>) {
        if (found.isEmpty()) return
        val ids = found.keys.toList()
        dao.deleteElements(ids)
        dao.insertElements(found.flatMap { (id, ms) -> ms.map { VideoElement(videoId = id, element = it.element, sec = it.sec) } })
        dao.setElementsVersion(ids, Elements.VERSION)
    }

    /**
     * Finds the elements of tutorials stored before element finding existed, or before the
     * element list last changed. Descriptions aren't stored, so this fetches them again: one
     * videos.list call (1 unit) per 50 tutorials.
     */
    private suspend fun findElementsPending() {
        while (true) {
            val ids = dao.elementsPending(Elements.VERSION, 50)
            if (ids.isEmpty()) return
            _status.value = SyncStatus(running = true, message = "Finding elements in tutorials…")
            val items = api.videos(ids.joinToString(","), part = "snippet", key = key).items.associateBy { it.id }
            // A video that's gone (private or deleted) still counts as looked at.
            storeElements(ids.associateWith { id -> items[id]?.snippet?.let { Elements.scan(it.title, it.description) }.orEmpty() })
        }
    }

    /** Every element mention, by video; for labels, element pages and the hide filter. */
    val elementIndex: StateFlow<ElementIndex?> =
        dao.videoElements().conflate().map { rows -> ElementIndex(rows.groupBy { it.videoId }) }.shared()

    fun elementsOf(videoId: String) = dao.elementsOf(videoId)

    /** One videos.list call (1 unit) per 50 videos, to spot livestreams. */
    private suspend fun classify(videos: List<VideoTitle>) {
        for (chunk in videos.chunked(50)) {
            val details = api.videos(chunk.joinToString(",") { it.id }, key = key).items.associateBy { it.id }
            for (v in chunk) {
                val d = details[v.id]
                val duration = Classifier.parseDuration(d?.contentDetails?.duration)
                val wasLive = d?.liveStreamingDetails != null
                dao.setKind(v.id, Classifier.classify(v.title, duration, wasLive), duration, wasLive, d?.aspect)
            }
        }
    }

    private companion object {
        const val TAG = "Repository"
        const val PREF_CLASSIFIER_VERSION = "classifier_version"
        const val RECENT_LIMIT = 10
        /** How long a built index stays shared after the last screen using it goes away. */
        const val INDEX_KEEP_MS = 5 * 60_000L
        /** Short videos (most Shorts) always start from the top. */
        const val RESUME_MIN_VIDEO_SEC = 90f
        const val RESUME_MIN_SEC = 10f
        const val RESUME_END_MARGIN_SEC = 15f
        const val ORIGIN_BUILTIN = "builtin"
        const val ORIGIN_USER = "user"
    }
}

sealed interface RecentItem {
    val at: Long
    val key: String

    data class Loop(val row: RecentLoopRow) : RecentItem {
        override val at get() = row.at
        override val key get() = "loop-${row.loop.id}"
    }

    data class Continue(val row: ContinueRow) : RecentItem {
        override val at get() = row.lastPlayedAt
        override val key get() = "video-${row.id}"
    }
}
