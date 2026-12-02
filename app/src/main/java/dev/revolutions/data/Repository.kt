package dev.revolutions.data

import dev.revolutions.BuildConfig

/**
 * Seed channels. Each entry is anything [resolveChannelId] accepts: @handle, channel URL, UC… id,
 * or a free-text name (falls back to search.list, 100 quota units, once).
 * @yotricks is confirmed; the other three are name searches — check the result in the app
 * and swap in the exact @handle if the wrong channel comes back.
 */
val SEED_CHANNELS = listOf(
    "@yotricks",
    "Rewind yoyo English",
    "YoYoRecreation",
    "Mr Matio yoyo",
)

class Repository(private val dao: YoyoDao, private val api: YouTubeApi) {
    private val key = BuildConfig.YOUTUBE_API_KEY

    val channels = dao.channels()
    fun videos(channelId: String?, q: String, onlyFav: Boolean) = dao.videos(channelId, q, onlyFav)
    fun segments(videoId: String) = dao.segments(videoId)
    suspend fun video(id: String) = dao.video(id)
    suspend fun toggleFavorite(id: String) = dao.toggleFavorite(id)
    suspend fun deleteChannel(id: String) = dao.deleteChannel(id)
    suspend fun saveSegment(s: SegmentEntity) = dao.insertSegment(s)
    suspend fun deleteSegment(s: SegmentEntity) = dao.deleteSegment(s)

    suspend fun seedIfEmpty() {
        if (dao.channelsOnce().isNotEmpty()) return
        SEED_CHANNELS.forEach { runCatching { addChannel(it) } }
    }

    /** Resolve input → channel, store it, and pull its uploads. Returns channel title. */
    suspend fun addChannel(input: String): String {
        check(key.isNotBlank()) { "Set YOUTUBE_API_KEY in local.properties" }
        val item = resolveChannel(input.trim()) ?: error("No channel found for \"$input\"")
        val ch = ChannelEntity(
            id = item.id,
            title = item.snippet.title,
            thumbnailUrl = item.snippet.thumbnails.listSize(),
            uploadsPlaylistId = item.contentDetails.relatedPlaylists.uploads,
        )
        dao.upsertChannel(ch)
        sync(ch)
        return ch.title
    }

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

    suspend fun syncAll(): Int = dao.channelsOnce().sumOf { runCatching { sync(it) }.getOrDefault(0) }

    /**
     * Pages the uploads playlist (newest first) and stops at the first video we already have,
     * so a routine refresh is usually a single 1-unit call per channel.
     */
    suspend fun sync(ch: ChannelEntity): Int {
        var token: String? = null
        var added = 0
        do {
            val page = api.playlistItems(ch.uploadsPlaylistId, token, key = key)
            val fresh = mutableListOf<VideoEntity>()
            val chapters = mutableListOf<SegmentEntity>()
            var hitKnown = false
            for (it in page.items) {
                val vid = it.contentDetails.videoId
                if (dao.hasVideo(vid)) { hitKnown = true; break }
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
            added += fresh.size
            token = page.nextPageToken
        } while (token != null && !hitKnown)
        dao.markSynced(ch.id, System.currentTimeMillis())
        return added
    }
}
