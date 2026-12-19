package dev.revolutions.data

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// The client build's server API (the server's openapi.yaml). Only the fields the app uses.

@Serializable data class SignInRequest(val idToken: String, val deviceType: String = "android", val deviceName: String = "")
@Serializable data class RefreshRequest(val refreshToken: String? = null)
@Serializable data class ServerUser(val id: String, val email: String, val name: String, val picture: String? = null, val role: String)
@Serializable data class TokenResponse(val accessToken: String, val expiresIn: Int, val refreshToken: String? = null, val user: ServerUser)
@Serializable data class ServerError(val error: String, val message: String? = null)

// Admin (the web app's Admin page): users and invites.
@Serializable data class AdminUser(
    val id: String,
    val email: String,
    val name: String = "",
    val role: String,
    val disabled: Boolean = false,
    val devices: Int = 0,
    val lastSeenAt: String? = null,
)
@Serializable data class UserUpdate(val disabled: Boolean? = null, val role: String? = null)
@Serializable data class Invite(val email: String, val createdAt: String, val usedAt: String? = null)
@Serializable data class InviteRequest(val email: String)

@Serializable data class ServerChannel(
    val id: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val handle: String? = null,
    val builtIn: Boolean = false,
    val importStatus: String = "ready",
    val videoCount: Int = 0,
)
@Serializable data class ServerImport(val channelId: String, val status: String, val done: Int = 0, val total: Int? = null, val error: String? = null)
@Serializable data class AddChannelRequest(val channel: String)
@Serializable data class AddChannelResponse(val channel: ServerChannel, val import: ServerImport? = null)
@Serializable data class FoundChannel(
    val id: String,
    val title: String,
    val handle: String? = null,
    val thumbnailUrl: String? = null,
    val videoCount: Int? = null,
    val inCatalog: Boolean = false,
)
@Serializable data class ServerUpload(val videoId: String, val title: String, val thumbnailUrl: String? = null, val publishedAt: String? = null)

@Serializable data class ServerChapter(val label: String, val start: Float, val end: Float? = null)
@Serializable data class ServerMention(val element: String, val sec: Float? = null)
@Serializable data class ServerVideo(
    val id: String,
    val channelId: String,
    val title: String,
    val publishedAt: String? = null,
    val thumbnailUrl: String? = null,
    val durationSec: Int? = null,
    val aspect: Float? = null,
    val wasLive: Boolean = false,
    val kind: String = "other",
    /** The contest freestyle its title describes (core's ContestNamer), if any. */
    val contest: ServerContest? = null,
    val chapters: List<ServerChapter> = emptyList(),
    val elements: List<ServerMention> = emptyList(),
)
@Serializable data class ServerContest(
    val contest: String,
    val year: Int? = null,
    val division: String? = null,
    val round: String? = null,
    val place: Int? = null,
    val player: String? = null,
    val key: String,
) {
    fun entry() = dev.revolutions.core.ContestNamer.ContestEntry(contest, year, division, round, place, player)
}

// Server-side browsing (/browse/…): the Contests lists and pages, grouped, sorted and searched by
// the server and read a page at a time.
@Serializable data class BrowsePage<T>(val items: List<T> = emptyList(), val more: Boolean = false)
@Serializable data class BrowseContest(
    val key: String,
    val name: String,
    val contest: String,
    val year: Int? = null,
    val videoCount: Int,
    val divisionCount: Int,
    val thumbnailUrl: String? = null,
)
@Serializable data class BrowseDivision(
    val key: String,
    val label: String,
    val group: String,
    val videoCount: Int,
    val contestCount: Int,
    val thumbnailUrl: String? = null,
)
@Serializable data class BrowsePlayer(
    val key: String,
    val name: String,
    val letter: String,
    val videoCount: Int,
    val firstYear: Int? = null,
    val lastYear: Int? = null,
    val thumbnailUrl: String? = null,
) {
    /** "2015–2025", "2019", or null. */
    val yearRange get() = if (firstYear == null || lastYear == null) null else if (firstYear == lastYear) "$firstYear" else "$firstYear–$lastYear"
}
@Serializable data class BrowseTrickRef(val style: String, val name: String, val key: String)
@Serializable data class BrowseTutorial(val video: ServerVideo, val channelTitle: String, val trick: BrowseTrickRef? = null)
@Serializable data class BrowseTrick(
    val key: String,
    val name: String,
    val style: String,
    val videoCount: Int,
    val channelCount: Int,
    /** The channel, when they all come from one. */
    val channelTitle: String? = null,
    val thumbnailUrl: String? = null,
)
@Serializable data class BrowseTrickList(
    val items: List<BrowseTrick> = emptyList(),
    val more: Boolean = false,
    val unmatchedCount: Int = 0,
    val unmatchedThumbnailUrl: String? = null,
)
@Serializable data class BrowseTrickDetail(
    val trick: BrowseTrick? = null,
    /** The elements its videos name, most named first. */
    val elements: List<String> = emptyList(),
    /** Every video of it, for a rename. */
    val videoIds: List<String> = emptyList(),
    val videos: BrowsePage<BrowseTutorial> = BrowsePage(),
)
@Serializable data class BrowseElement(
    val key: String,
    val trickCount: Int,
    val videoCount: Int,
    val otherVideoCount: Int,
    val variants: Int = 0,
    val thumbnailUrl: String? = null,
) {
    /** "5 elements · 12 tricks · 3 other videos", as ElementSummary.counts. */
    val counts get() = listOfNotNull(
        variants.takeIf { it > 0 }?.let { if (it == 1) "1 element" else "$it elements" },
        trickCount.takeIf { it > 0 }?.let { if (it == 1) "1 trick" else "$it tricks" },
        otherVideoCount.takeIf { it > 0 }?.let { if (it == 1) "1 other video" else "$it other videos" },
    ).joinToString("  ·  ")
}
@Serializable data class BrowseElementDetail(
    val element: BrowseElement,
    val tricks: BrowsePage<BrowseTrick> = BrowsePage(),
    /** Tutorials naming it that aren't matched to a trick. */
    val videos: List<BrowseTutorial> = emptyList(),
)
@Serializable data class BrowseFreestyle(val video: ServerVideo, val channelTitle: String, val playerName: String? = null)
@Serializable data class BrowseContestDivision(
    val key: String,
    val label: String,
    val group: String,
    val videoCount: Int,
    val rounds: List<String> = emptyList(),
    val thumbnailUrl: String? = null,
)
@Serializable data class BrowseContestDetail(val contest: BrowseContest, val divisions: List<BrowseContestDivision>)
@Serializable data class BrowseRound(val round: String? = null, val freestyles: List<BrowseFreestyle>)
@Serializable data class BrowseContestDivisionDetail(val contest: BrowseContest, val division: BrowseContestDivision, val rounds: List<BrowseRound>)
@Serializable data class BrowseDivisionContest(val contestKey: String, val name: String, val year: Int? = null, val videoCount: Int, val thumbnailUrl: String? = null)
@Serializable data class BrowseDivisionDetail(val division: BrowseDivision, val contests: BrowsePage<BrowseDivisionContest>)
@Serializable data class BrowsePlayerDetail(val player: BrowsePlayer, val freestyles: BrowsePage<BrowseFreestyle>)

@Serializable data class Deleted(val channels: List<String> = emptyList(), val videos: List<String> = emptyList())
@Serializable data class LibraryPage(
    val cursor: String,
    val more: Boolean,
    val channels: List<ServerChannel> = emptyList(),
    val videos: List<ServerVideo> = emptyList(),
    val deleted: Deleted = Deleted(),
)

@Serializable data class SyncChannel(val channelId: String, val deleted: Boolean = false, val addedAt: String? = null, val updatedAt: String)
@Serializable data class SyncVideoState(
    val videoId: String,
    val favorite: Boolean = false,
    val userKind: String? = null,
    val userTrick: String? = null,
    val resumeSec: Float? = null,
    val lastPlayedAt: String? = null,
    val updatedAt: String,
)
@Serializable data class SyncLoop(
    val id: String,
    val videoId: String,
    val label: String = "",
    val startSec: Float,
    val endSec: Float? = null,
    val lastRate: String? = null,
    val createdAt: String,
    val lastUsedAt: String? = null,
    val deleted: Boolean = false,
    val updatedAt: String,
)
@Serializable data class SyncAlias(val key: String, val name: String, val deleted: Boolean = false, val updatedAt: String)
@Serializable data class SyncHiddenElement(val element: String, val deleted: Boolean = false, val updatedAt: String)
@Serializable data class SyncSetting(val key: String, val value: String? = null, val updatedAt: String)
@Serializable data class SyncChanges(
    val channels: List<SyncChannel> = emptyList(),
    val videoStates: List<SyncVideoState> = emptyList(),
    val loops: List<SyncLoop> = emptyList(),
    val aliases: List<SyncAlias> = emptyList(),
    val hiddenElements: List<SyncHiddenElement> = emptyList(),
    val settings: List<SyncSetting> = emptyList(),
) {
    val size get() = channels.size + videoStates.size + loops.size + aliases.size + hiddenElements.size + settings.size
}
@Serializable data class SyncPage(val cursor: String, val more: Boolean, val changes: SyncChanges = SyncChanges())
@Serializable data class Rejected(val kind: String, val id: String, val reason: String)
@Serializable data class SyncResult(val applied: Int = 0, val ignored: Int = 0, val rejected: List<Rejected> = emptyList())

interface ServerApi {
    @POST("auth/google") suspend fun signIn(@Body body: SignInRequest): Response<TokenResponse>
    @POST("auth/signout") suspend fun signOut(@Body body: RefreshRequest): Response<Unit>

    @GET("library") suspend fun library(
        @Query("since") since: String,
        @Query("channel") channel: String? = null,
        @Query("limit") limit: Int = 1000,
    ): LibraryPage
    @GET("me/sync") suspend fun sync(@Query("since") since: String, @Query("limit") limit: Int = 1000): SyncPage
    @POST("me/sync") suspend fun upload(@Body changes: SyncChanges): SyncResult

    @GET("channels/search") suspend fun searchChannels(@Query("q") q: String): List<FoundChannel>
    @GET("channels/{id}/preview") suspend fun preview(@Path("id") id: String): List<ServerUpload>
    @POST("channels") suspend fun addChannel(@Body body: AddChannelRequest): AddChannelResponse
    @GET("channels/{id}/import") suspend fun importProgress(@Path("id") id: String): ServerImport
    @DELETE("me/channels/{id}") suspend fun removeChannel(@Path("id") id: String): Response<Unit>

    @GET("browse/contests") suspend fun contests(@Query("q") q: String?, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowsePage<BrowseContest>
    @GET("browse/contests/divisions") suspend fun divisions(@Query("q") q: String?, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowsePage<BrowseDivision>
    @GET("browse/contests/players") suspend fun players(@Query("q") q: String?, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowsePage<BrowsePlayer>
    @GET("browse/contest") suspend fun contest(@Query("key") key: String): BrowseContestDetail
    @GET("browse/contest/division") suspend fun contestDivision(@Query("key") key: String, @Query("division") division: String): BrowseContestDivisionDetail
    @GET("browse/division") suspend fun division(@Query("key") key: String, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowseDivisionDetail
    @GET("browse/player") suspend fun player(@Query("key") key: String, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowsePlayerDetail
    @GET("browse/tutorials") suspend fun tutorials(@Query("q") q: String?, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowsePage<BrowseTutorial>
    @GET("browse/tutorials/others") suspend fun otherVideos(@Query("q") q: String, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowsePage<BrowseTutorial>
    @GET("browse/tricks") suspend fun tricks(@Query("q") q: String?, @Query("style") style: String?, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowseTrickList
    @GET("browse/trick") suspend fun trick(@Query("key") key: String, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowseTrickDetail
    @GET("browse/channel") suspend fun channel(
        @Query("id") id: String, @Query("q") q: String?, @Query("tutorials") tutorials: Boolean, @Query("favorites") favorites: Boolean,
        @Query("offset") offset: Int, @Query("limit") limit: Int,
    ): BrowsePage<BrowseTutorial>
    @GET("browse/elements") suspend fun elements(@Query("exact") exact: Boolean): List<BrowseElement>
    @GET("browse/element") suspend fun element(@Query("key") key: String, @Query("exact") exact: Boolean, @Query("offset") offset: Int, @Query("limit") limit: Int): BrowseElementDetail

    @GET("admin/users") suspend fun adminUsers(): Response<List<AdminUser>>
    @PATCH("admin/users/{id}") suspend fun updateUser(@Path("id") id: String, @Body body: UserUpdate): Response<AdminUser>
    @DELETE("admin/users/{id}") suspend fun removeUser(@Path("id") id: String): Response<Unit>
    @GET("admin/invites") suspend fun invites(): Response<List<Invite>>
    @POST("admin/invites") suspend fun invite(@Body body: InviteRequest): Response<Invite>
    @DELETE("admin/invites/{email}") suspend fun removeInvite(@Path("email") email: String): Response<Unit>
}

/** The server's answer to a request that failed, with its error code (e.g. not_invited). */
class ServerException(val status: Int, val code: String, message: String) : Exception(message)

val serverJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

/**
 * The sign-in: the refresh token, encrypted with a key in the Android Keystore (it never leaves
 * the device), and the short-lived access token in memory only.
 */
class TokenStore(private val prefs: SharedPreferences) {
    @Volatile private var access: String? = null
    @Volatile private var accessUntil = 0L

    var user: ServerUser?
        get() = prefs.getString(KEY_USER, null)?.let { runCatching { serverJson.decodeFromString(ServerUser.serializer(), it) }.getOrNull() }
        private set(v) = prefs.edit { if (v == null) remove(KEY_USER) else putString(KEY_USER, serverJson.encodeToString(ServerUser.serializer(), v)) }

    val refreshToken: String? get() = prefs.getString(KEY_REFRESH, null)?.let { runCatching { decrypt(it) }.getOrNull() }

    fun accessToken(): String? = access?.takeIf { System.currentTimeMillis() < accessUntil }

    fun save(t: TokenResponse) {
        access = t.accessToken
        // A minute early, so a request never goes out with a token about to expire.
        accessUntil = System.currentTimeMillis() + (t.expiresIn - 60).coerceAtLeast(30) * 1000L
        t.refreshToken?.let { prefs.edit { putString(KEY_REFRESH, encrypt(it)) } }
        user = t.user
    }

    fun clear() {
        access = null
        accessUntil = 0
        prefs.edit { remove(KEY_REFRESH); remove(KEY_USER) }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
        return String(c.doFinal(bytes, 12, bytes.size - 12))
    }

    private companion object {
        const val ALIAS = "revolutions-refresh-token"
        const val KEY_REFRESH = "refresh"
        const val KEY_USER = "user"
    }
}

/**
 * Talks to the server: adds the access token to every request, refreshes it (once at a time)
 * when it's missing or the server says it expired, and reports a sign-in that can't be renewed
 * through [onSignedOut].
 */
class ServerClient(baseUrl: String, private val tokens: TokenStore, private val onSignedOut: () -> Unit) {
    private val base = baseUrl.trimEnd('/') + "/"
    private val plain = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val refreshLock = Any()

    private val authed = plain.newBuilder()
        .addInterceptor { chain ->
            val token = tokens.accessToken() ?: refresh()
            val res = chain.proceed(chain.request().withToken(token))
            if (res.code != 401 || token == null) return@addInterceptor res
            res.close()
            chain.proceed(chain.request().withToken(refresh(force = true)))
        }
        .build()

    val api: ServerApi = Retrofit.Builder()
        .baseUrl(base)
        .client(authed)
        .addConverterFactory(serverJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(ServerApi::class.java)

    private fun Request.withToken(t: String?) = if (t == null) this else newBuilder().header("Authorization", "Bearer $t").build()

    /** A new access token from the refresh token; null (and signed out) if the server refuses it. */
    fun refresh(force: Boolean = false): String? = synchronized(refreshLock) {
        if (!force) tokens.accessToken()?.let { return it }
        val refreshToken = tokens.refreshToken ?: return null
        repeat(3) {
            val body = serverJson.encodeToString(RefreshRequest.serializer(), RefreshRequest(refreshToken)).toRequestBody("application/json".toMediaType())
            plain.newCall(Request.Builder().url(base + "auth/refresh").post(body).build()).execute().use { res ->
                when (res.code) {
                    200 -> { tokens.save(serverJson.decodeFromString(TokenResponse.serializer(), res.body.string())); return tokens.accessToken() }
                    409 -> Thread.sleep(1000) // another refresh just happened; try again
                    401, 403 -> { tokens.clear(); onSignedOut(); return null }
                    else -> throw ServerException(res.code, "refresh_failed", "The server couldn't renew the sign-in (${res.code}).")
                }
            }
        }
        null
    }
}

/** The body of an error response as a [ServerException]. */
fun Response<*>.toServerException(): ServerException {
    val e = runCatching { serverJson.decodeFromString(ServerError.serializer(), errorBody()?.string().orEmpty()) }.getOrNull()
    return ServerException(code(), e?.error ?: "http_${code()}", e?.message ?: "The server answered ${code()}.")
}
