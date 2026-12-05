package dev.revolutions.server

import kotlinx.coroutines.future.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

/** A channel as YouTube describes it. */
data class YtChannel(
    val id: String,
    val title: String,
    val handle: String?,
    val thumbnailUrl: String?,
    val uploadsPlaylistId: String,
    val videoCount: Int?,
)

/** One entry of an uploads playlist (a page holds up to 50). */
data class YtPlaylistItem(
    val videoId: String,
    val title: String,
    val description: String,
    val publishedAt: Instant?,
    val thumbnailUrl: String?,
)

data class YtPage(val items: List<YtPlaylistItem>, val nextPageToken: String?, val totalResults: Int?)

/** A video's details from videos.list. */
data class YtVideo(
    val id: String,
    val channelId: String,
    val title: String,
    val description: String,
    val publishedAt: Instant?,
    val thumbnailUrl: String?,
    val durationSec: Int?,
    val wasLive: Boolean,
    val aspect: Float?,
    /** public, unlisted or private. */
    val privacyStatus: String?,
    val embeddable: Boolean,
)

/**
 * The YouTube Data API v3 calls the server makes (#24), the same ones the app makes today.
 * Quota cost per call: [COST] (search 100, everything else 1). [QuotaYouTube] counts them.
 */
interface YouTube {
    suspend fun channels(ids: List<String>): List<YtChannel>
    suspend fun channelByHandle(handle: String): YtChannel?
    suspend fun playlistItems(playlistId: String, pageToken: String? = null, maxResults: Int = 50): YtPage
    /** Up to 50 ids; missing ids are private or deleted. */
    suspend fun videos(ids: List<String>): List<YtVideo>
    /** Channel ids for a search, most relevant first. */
    suspend fun searchChannels(query: String, maxResults: Int = 10): List<String>

    companion object {
        const val SEARCH_COST = 100
        const val COST = 1
    }
}

class YouTubeException(val status: Int, message: String) : RuntimeException(message) {
    val quotaExceeded get() = status == 403 && message.orEmpty().contains("quota", ignoreCase = true)
}

/** The real API over HTTPS, with the server's key (#32). */
class HttpYouTube(private val key: String, private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) : YouTube {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend inline fun <reified T> get(path: String, params: Map<String, Any?>): T {
        val query = (params + ("key" to key)).filterValues { it != null }
            .entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v.toString(), Charsets.UTF_8)}" }
        val request = HttpRequest.newBuilder(URI("https://www.googleapis.com/youtube/v3/$path?$query"))
            .timeout(Duration.ofSeconds(30)).GET().build()
        val response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).await()
        if (response.statusCode() != 200) {
            // Never log the URL: it holds the key.
            throw YouTubeException(response.statusCode(), "YouTube $path answered ${response.statusCode()}: ${response.body().take(300)}")
        }
        return json.decodeFromString(response.body())
    }

    override suspend fun channels(ids: List<String>): List<YtChannel> {
        if (ids.isEmpty()) return emptyList()
        return get<ListResponse<ChannelItem>>("channels", mapOf("part" to "snippet,contentDetails,statistics", "id" to ids.joinToString(","), "maxResults" to 50))
            .items.map { it.toChannel() }
    }

    override suspend fun channelByHandle(handle: String): YtChannel? =
        get<ListResponse<ChannelItem>>("channels", mapOf("part" to "snippet,contentDetails,statistics", "forHandle" to handle))
            .items.firstOrNull()?.toChannel()

    override suspend fun playlistItems(playlistId: String, pageToken: String?, maxResults: Int): YtPage {
        val r = get<ListResponse<PlaylistItem>>(
            "playlistItems",
            mapOf("part" to "snippet,contentDetails", "playlistId" to playlistId, "pageToken" to pageToken, "maxResults" to maxResults),
        )
        return YtPage(
            r.items.map {
                YtPlaylistItem(
                    videoId = it.contentDetails.videoId,
                    title = it.snippet.title,
                    description = it.snippet.description,
                    publishedAt = parseInstant(it.contentDetails.videoPublishedAt ?: it.snippet.publishedAt),
                    thumbnailUrl = it.snippet.thumbnails.listSize(),
                )
            },
            r.nextPageToken,
            r.pageInfo?.totalResults,
        )
    }

    override suspend fun videos(ids: List<String>): List<YtVideo> {
        if (ids.isEmpty()) return emptyList()
        // maxWidth makes `player` report the embed size, which gives the video's shape.
        return get<ListResponse<VideoItem>>(
            "videos",
            mapOf("part" to "snippet,contentDetails,liveStreamingDetails,player,status", "id" to ids.joinToString(","), "maxWidth" to 1000, "maxResults" to 50),
        ).items.map {
            YtVideo(
                id = it.id,
                channelId = it.snippet?.channelId.orEmpty(),
                title = it.snippet?.title.orEmpty(),
                description = it.snippet?.description.orEmpty(),
                publishedAt = parseInstant(it.snippet?.publishedAt),
                thumbnailUrl = it.snippet?.thumbnails?.listSize(),
                durationSec = dev.revolutions.core.Classifier.parseDuration(it.contentDetails?.duration),
                wasLive = it.liveStreamingDetails != null,
                aspect = it.player?.let { p -> if (p.embedWidth != null && (p.embedHeight ?: 0) > 0) p.embedWidth.toFloat() / p.embedHeight!! else null },
                privacyStatus = it.status?.privacyStatus,
                embeddable = it.status?.embeddable ?: true,
            )
        }
    }

    override suspend fun searchChannels(query: String, maxResults: Int): List<String> =
        get<ListResponse<SearchItem>>("search", mapOf("part" to "snippet", "type" to "channel", "q" to query, "maxResults" to maxResults))
            .items.mapNotNull { it.id.channelId }

    private fun ChannelItem.toChannel() = YtChannel(
        id = id,
        title = snippet.title,
        handle = snippet.customUrl,
        thumbnailUrl = snippet.thumbnails.listSize(),
        uploadsPlaylistId = contentDetails.relatedPlaylists.uploads,
        videoCount = statistics?.videoCount?.toIntOrNull(),
    )

    private fun parseInstant(s: String?) = s?.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }

    // The parts of YouTube's JSON the server reads (the app's YouTubeApi.kt has the same).
    @Serializable private data class ListResponse<T>(val items: List<T> = emptyList(), val nextPageToken: String? = null, val pageInfo: PageInfo? = null)
    @Serializable private data class PageInfo(val totalResults: Int? = null)
    @Serializable private data class Thumb(val url: String)
    @Serializable private data class Thumbs(val default: Thumb? = null, val medium: Thumb? = null, val high: Thumb? = null) {
        /** mqdefault (320x180), as the app uses. */
        fun listSize() = (medium ?: default ?: high)?.url
    }
    @Serializable private data class ChannelItem(val id: String, val snippet: ChannelSnippet, val contentDetails: ChannelContentDetails, val statistics: ChannelStatistics? = null)
    @Serializable private data class ChannelSnippet(val title: String, val customUrl: String? = null, val thumbnails: Thumbs = Thumbs())
    @Serializable private data class ChannelContentDetails(val relatedPlaylists: RelatedPlaylists)
    @Serializable private data class RelatedPlaylists(val uploads: String)
    @Serializable private data class ChannelStatistics(val videoCount: String? = null)
    @Serializable private data class PlaylistItem(val snippet: PlaylistSnippet, val contentDetails: PlaylistContentDetails)
    @Serializable private data class PlaylistSnippet(val title: String, val description: String = "", val publishedAt: String = "", val thumbnails: Thumbs = Thumbs())
    @Serializable private data class PlaylistContentDetails(val videoId: String, val videoPublishedAt: String? = null)
    @Serializable private data class VideoItem(
        val id: String,
        val snippet: VideoSnippet? = null,
        val contentDetails: VideoContentDetails? = null,
        val liveStreamingDetails: JsonObject? = null,
        val player: VideoPlayerInfo? = null,
        val status: VideoStatus? = null,
    )
    @Serializable private data class VideoSnippet(val channelId: String = "", val title: String = "", val description: String = "", val publishedAt: String? = null, val thumbnails: Thumbs = Thumbs())
    @Serializable private data class VideoContentDetails(val duration: String? = null)
    @Serializable private data class VideoPlayerInfo(val embedWidth: Int? = null, val embedHeight: Int? = null)
    @Serializable private data class VideoStatus(val privacyStatus: String? = null, val embeddable: Boolean? = null)
    @Serializable private data class SearchItem(val id: SearchId)
    @Serializable private data class SearchId(val channelId: String? = null)
}
