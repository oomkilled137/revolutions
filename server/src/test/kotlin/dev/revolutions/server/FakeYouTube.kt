package dev.revolutions.server

import java.time.Instant

/** YouTube in memory: channels with uploads (newest first), counting every call like the quota does. */
class FakeYouTube : YouTube {
    class Channel(var info: YtChannel, val uploads: MutableList<YtVideo> = mutableListOf())

    val channels = linkedMapOf<String, Channel>()
    val calls = mutableListOf<String>()
    var failWith: Exception? = null

    fun channel(id: String, title: String, handle: String, videos: Int = 0, titles: (Int) -> String = { "Trick $it Tutorial" }): Channel {
        val c = Channel(YtChannel(id, title, handle, "https://img/$id.jpg", "UU${id.drop(2)}", videos))
        channels[id] = c
        repeat(videos) { i -> c.uploads += video("$id-v$i", id, titles(i), publishedAt = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(i * 3600L)) }
        c.uploads.reverse() // newest first, like an uploads playlist
        return c
    }

    fun video(
        id: String,
        channelId: String,
        title: String,
        description: String = "",
        durationSec: Int = 300,
        wasLive: Boolean = false,
        privacy: String = "public",
        embeddable: Boolean = true,
        publishedAt: Instant = Instant.parse("2026-06-01T00:00:00Z"),
    ) = YtVideo(id, channelId, title, description, publishedAt, "https://img/$id.jpg", durationSec, wasLive, 16f / 9, privacy, embeddable)

    /** Puts a new upload at the top of the channel's playlist. */
    fun upload(channelId: String, v: YtVideo) {
        channels[channelId]!!.uploads.add(0, v)
    }

    fun replace(v: YtVideo) {
        val list = channels[v.channelId]!!.uploads
        list[list.indexOfFirst { it.id == v.id }] = v
    }

    fun remove(videoId: String) = channels.values.forEach { c -> c.uploads.removeAll { it.id == videoId } }

    private fun check(call: String) {
        calls += call
        failWith?.let { throw it }
    }

    override suspend fun channels(ids: List<String>): List<YtChannel> { check("channels"); return ids.mapNotNull { channels[it]?.info } }

    override suspend fun channelByHandle(handle: String): YtChannel? {
        check("channelByHandle")
        return channels.values.firstOrNull { it.info.handle.equals(handle, ignoreCase = true) }?.info
    }

    override suspend fun playlistItems(playlistId: String, pageToken: String?, maxResults: Int): YtPage {
        check("playlistItems")
        val c = channels.values.first { it.info.uploadsPlaylistId == playlistId }
        val from = pageToken?.toInt() ?: 0
        val page = c.uploads.drop(from).take(maxResults)
        val next = (from + maxResults).takeIf { it < c.uploads.size }?.toString()
        return YtPage(page.map { YtPlaylistItem(it.id, it.title, it.description, it.publishedAt, it.thumbnailUrl) }, next, c.uploads.size)
    }

    override suspend fun videos(ids: List<String>): List<YtVideo> {
        check("videos")
        val all = channels.values.flatMap { it.uploads }.associateBy { it.id }
        return ids.mapNotNull { all[it] }
    }

    override suspend fun searchChannels(query: String, maxResults: Int): List<String> {
        check("search")
        return channels.values.filter { it.info.title.contains(query, ignoreCase = true) }.map { it.info.id }.take(maxResults)
    }
}
