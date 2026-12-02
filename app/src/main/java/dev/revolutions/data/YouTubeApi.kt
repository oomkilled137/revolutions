package dev.revolutions.data

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * YouTube Data API v3. Quota costs (default 10k units/day):
 *   channels.list = 1, playlistItems.list = 1, search.list = 100 (only used as a fallback).
 */
interface YouTubeApi {
    @GET("channels")
    suspend fun channels(
        @Query("part") part: String = "snippet,contentDetails",
        @Query("id") id: String? = null,
        @Query("forHandle") forHandle: String? = null,
        @Query("key") key: String,
    ): ListResponse<ChannelItem>

    @GET("playlistItems")
    suspend fun playlistItems(
        @Query("playlistId") playlistId: String,
        @Query("pageToken") pageToken: String? = null,
        @Query("part") part: String = "snippet,contentDetails",
        @Query("maxResults") maxResults: Int = 50,
        @Query("key") key: String,
    ): ListResponse<PlaylistItem>

    @GET("search")
    suspend fun searchChannels(
        @Query("q") q: String,
        @Query("part") part: String = "snippet",
        @Query("type") type: String = "channel",
        @Query("maxResults") maxResults: Int = 1,
        @Query("key") key: String,
    ): ListResponse<SearchItem>

    companion object {
        fun create(): YouTubeApi {
            val json = Json { ignoreUnknownKeys = true }
            return Retrofit.Builder()
                .baseUrl("https://www.googleapis.com/youtube/v3/")
                .client(OkHttpClient())
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(YouTubeApi::class.java)
        }
    }
}

@Serializable data class ListResponse<T>(val items: List<T> = emptyList(), val nextPageToken: String? = null)

@Serializable data class Thumb(val url: String)
@Serializable data class Thumbs(val default: Thumb? = null, val medium: Thumb? = null, val high: Thumb? = null) {
    /** mqdefault (320x180, ~10 KB): enough for list rows and keeps the image cache small. */
    fun listSize() = (medium ?: default ?: high)?.url
}

@Serializable data class ChannelItem(val id: String, val snippet: ChannelSnippet, val contentDetails: ChannelContentDetails)
@Serializable data class ChannelSnippet(val title: String, val customUrl: String? = null, val thumbnails: Thumbs = Thumbs())
@Serializable data class ChannelContentDetails(val relatedPlaylists: RelatedPlaylists)
@Serializable data class RelatedPlaylists(val uploads: String)

@Serializable data class PlaylistItem(val snippet: PlaylistSnippet, val contentDetails: PlaylistContentDetails)
@Serializable data class PlaylistSnippet(
    val title: String,
    val description: String = "",
    val publishedAt: String = "",
    val thumbnails: Thumbs = Thumbs(),
)
@Serializable data class PlaylistContentDetails(val videoId: String, val videoPublishedAt: String? = null)

@Serializable data class SearchItem(val id: SearchId)
@Serializable data class SearchId(val channelId: String? = null)
