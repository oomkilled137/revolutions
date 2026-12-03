package dev.revolutions.data

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.security.MessageDigest
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * YouTube Data API v3. Quota costs (default 10k units/day):
 *   channels.list = 1, playlistItems.list = 1, videos.list = 1, search.list = 100 (only used as a fallback).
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

    /**
     * Up to 50 IDs per call, 1 unit whatever the parts. Used for livestreams, lengths and
     * shape: with maxWidth set, `player` reports the embed size (1000x1778 for vertical).
     */
    @GET("videos")
    suspend fun videos(
        @Query("id") ids: String,
        @Query("part") part: String = "contentDetails,liveStreamingDetails,player",
        @Query("maxWidth") maxWidth: Int = 1000,
        @Query("maxResults") maxResults: Int = 50,
        @Query("key") key: String,
    ): ListResponse<VideoItem>

    @GET("search")
    suspend fun searchChannels(
        @Query("q") q: String,
        @Query("part") part: String = "snippet",
        @Query("type") type: String = "channel",
        @Query("maxResults") maxResults: Int = 1,
        @Query("key") key: String,
    ): ListResponse<SearchItem>

    companion object {
        fun create(context: Context): YouTubeApi {
            val json = Json { ignoreUnknownKeys = true }
            val pkg = context.packageName
            val cert = signingCertSha1(context)
            // An API key restricted to Android apps only accepts requests that name the calling
            // app. Google's client libraries send these headers; plain OkHttp has to add them.
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request().newBuilder().header("X-Android-Package", pkg)
                    if (cert != null) req.header("X-Android-Cert", cert)
                    chain.proceed(req.build())
                }
                .build()
            return Retrofit.Builder()
                .baseUrl("https://www.googleapis.com/youtube/v3/")
                .client(client)
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(YouTubeApi::class.java)
        }
    }
}

/** SHA-1 of the APK's signing certificate as uppercase hex without colons, the form Google expects. */
private fun signingCertSha1(context: Context): String? {
    val pm = context.packageManager
    val signers: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo?.apkContentsSigners
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
    }
    val sig = signers?.firstOrNull() ?: return null
    return MessageDigest.getInstance("SHA-1").digest(sig.toByteArray())
        .joinToString("") { "%02X".format(it) }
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

@Serializable data class VideoItem(
    val id: String,
    val contentDetails: VideoContentDetails? = null,
    /** Present only for videos that were broadcast live (or premiered). */
    val liveStreamingDetails: kotlinx.serialization.json.JsonObject? = null,
    val player: VideoPlayerInfo? = null,
    /** Asked for only when looking for elements again (part = "snippet"). */
    val snippet: VideoSnippet? = null,
) {
    val aspect get() = player?.let { p -> if (p.embedWidth != null && (p.embedHeight ?: 0) > 0) p.embedWidth.toFloat() / p.embedHeight!! else null }
}
@Serializable data class VideoSnippet(val title: String = "", val description: String = "")
@Serializable data class VideoPlayerInfo(val embedWidth: Int? = null, val embedHeight: Int? = null)
@Serializable data class VideoContentDetails(val duration: String? = null)

@Serializable data class SearchItem(val id: SearchId)
@Serializable data class SearchId(val channelId: String? = null)
