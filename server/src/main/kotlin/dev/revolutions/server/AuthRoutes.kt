package dev.revolutions.server

import io.ktor.http.Cookie
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.auth.principal
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.request.userAgent
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

// ---- Request and response bodies (see openapi.yaml) -----------------------------------------

@Serializable
data class SignInRequest(
    /** The ID token from Sign in with Google. */
    val idToken: String,
    /** "android" or "web". */
    val deviceType: String,
    /** Shown on the devices page, e.g. "Pixel 8" or "Firefox on Windows". */
    val deviceName: String? = null,
    /** Web: "Keep me signed in". Unticked, the sign-in ends when the browser closes. */
    val keepSignedIn: Boolean = true,
)

/** Android sends its refresh token in the body; the web's is in a cookie. */
@Serializable
data class RefreshRequest(val refreshToken: String? = null)

@Serializable
data class UserDto(val id: String, val email: String, val name: String, val picture: String? = null, val role: String)

/** A signed-in session. [refreshToken] is only in the body for Android; the web gets a cookie. */
@Serializable
data class TokenResponse(
    val accessToken: String,
    /** Seconds until [accessToken] expires. */
    val expiresIn: Long,
    val refreshToken: String? = null,
    val user: UserDto,
)

@Serializable
data class DeviceDto(
    val id: String,
    val type: String,
    val name: String,
    val createdAt: String,
    val lastUsedAt: String,
    /** The device making this request. */
    val current: Boolean,
)

@Serializable
data class AdminUserDto(
    val id: String,
    val email: String,
    val name: String,
    val role: String,
    val createdAt: String,
    val disabled: Boolean,
    val devices: Int,
    val lastSeenAt: String? = null,
)

@Serializable
data class UserUpdate(val disabled: Boolean? = null, val role: String? = null)

@Serializable
data class InviteRequest(val email: String)

@Serializable
data class InviteDto(val email: String, val invitedBy: String? = null, val createdAt: String, val usedAt: String? = null)

fun User.dto() = UserDto(id.toString(), email, name, picture, role)

// ---- Plugins -------------------------------------------------------------------------------

const val ACCESS = "access"
const val REFRESH_COOKIE = "__Host-revolutions_refresh"
private val SIGN_IN_LIMIT = RateLimitName("sign-in")

/** Bearer access tokens, each checked against its live session (#22). */
fun Application.installAuth(ctx: AppContext) {
    install(Authentication) {
        jwt(ACCESS) {
            verifier(ctx.tokens.verifier)
            validate { credential ->
                val userId = runCatching { UUID.fromString(credential.payload.subject) }.getOrNull() ?: return@validate null
                val sessionId = runCatching { UUID.fromString(credential.payload.getClaim(TokenService.SESSION_CLAIM).asString()) }.getOrNull()
                    ?: return@validate null
                ctx.accounts.caller(userId, sessionId)
            }
            challenge { _, _ -> call.respond(HttpStatusCode.Unauthorized, ApiError("unauthorized", "Sign in first.")) }
        }
    }
    install(RateLimit) {
        // Sign-in and refresh, per client address: plenty for people, a wall for scripts.
        register(SIGN_IN_LIMIT) {
            rateLimiter(limit = 30, refillPeriod = 5.minutes)
            requestKey { call -> call.request.headers["CF-Connecting-IP"] ?: call.request.origin.remoteAddress }
        }
    }
}

val ApplicationCall.caller: Caller get() = principal<Caller>() ?: throw ApiException(HttpStatusCode.Unauthorized, "unauthorized")

/** For admin-only routes: 403 for everyone else. */
fun ApplicationCall.requireAdmin(): Caller = caller.also {
    if (!it.user.isAdmin) throw ApiException(HttpStatusCode.Forbidden, "admin_only", "Only an admin can do that.")
}

fun ApplicationCall.uuidParam(name: String): UUID =
    runCatching { UUID.fromString(parameters[name]) }.getOrNull() ?: throw ApiException(HttpStatusCode.NotFound, "not_found")

// ---- Routes --------------------------------------------------------------------------------

fun Application.authRoutes(ctx: AppContext) = routing {
    rateLimit(SIGN_IN_LIMIT) {
        post("/auth/google") {
            val req = call.receive<SignInRequest>()
            val device = DeviceType.of(req.deviceType)
            val identity = ctx.google.verify(req.idToken)
            val name = req.deviceName?.trim()?.takeIf { it.isNotEmpty() } ?: guessDeviceName(device, call.request.userAgent())
            val issued = ctx.accounts.signIn(
                identity, device, name,
                persistent = device == DeviceType.ANDROID || req.keepSignedIn,
                adminEmail = ctx.config.adminEmail,
                newToken = ctx.tokens.newRefreshToken(),
            )
            call.respondSignedIn(ctx, issued)
        }

        post("/auth/refresh") {
            val token = refreshTokenOf(call) ?: throw ApiException(HttpStatusCode.Unauthorized, "signed_out", "Signed out. Sign in again.")
            val issued = try {
                ctx.accounts.refresh(token, ctx.tokens.newRefreshToken())
            } catch (e: ApiException) {
                if (e.status == HttpStatusCode.Unauthorized) call.clearRefreshCookie()
                throw e
            }
            call.respondSignedIn(ctx, issued)
        }
    }

    /** Signs out this device, by access token or refresh token (so an expired session can too). */
    post("/auth/signout") {
        val sessionFromToken = refreshTokenOf(call)?.let { ctx.accounts.sessionOfToken(it) }
        val sessionFromAccess = call.request.headers["Authorization"]?.removePrefix("Bearer ")?.let { bearer ->
            runCatching { ctx.tokens.verifier.verify(bearer) }.getOrNull()?.let { jwt ->
                runCatching { UUID.fromString(jwt.subject) to UUID.fromString(jwt.getClaim(TokenService.SESSION_CLAIM).asString()) }.getOrNull()
            }
        }
        sessionFromAccess?.let { (user, session) -> ctx.accounts.revokeSession(user, session) }
        sessionFromToken?.let { session ->
            ctx.db.tx { update("update sessions set revoked_at = now() where id = ? and revoked_at is null", session) }
        }
        call.clearRefreshCookie()
        call.respond(HttpStatusCode.NoContent)
    }

    authenticate(ACCESS) {
        get("/me") { call.respond(call.caller.user.dto()) }

        route("/me/devices") {
            get {
                val caller = call.caller
                call.respond(ctx.accounts.sessions(caller.user.id).map {
                    DeviceDto(it.id.toString(), it.deviceType, it.deviceName, it.createdAt.toString(), it.lastUsedAt.toString(), it.id == caller.sessionId)
                })
            }
            /** "Sign out everywhere", this device included. */
            delete {
                ctx.accounts.revokeAll(call.caller.user.id)
                call.clearRefreshCookie()
                call.respond(HttpStatusCode.NoContent)
            }
            delete("/{id}") {
                val caller = call.caller
                val id = call.uuidParam("id")
                if (!ctx.accounts.revokeSession(caller.user.id, id)) throw ApiException(HttpStatusCode.NotFound, "not_found")
                if (id == caller.sessionId) call.clearRefreshCookie()
                call.respond(HttpStatusCode.NoContent)
            }
        }

        adminRoutes(ctx)
    }
}

private fun Route.adminRoutes(ctx: AppContext) = route("/admin") {
    get("/users") {
        call.requireAdmin()
        call.respond(ctx.accounts.users().map { it.dto() })
    }
    /** Disable or enable a user, or change their role. Disabling signs them out everywhere. */
    patch("/users/{id}") {
        val admin = call.requireAdmin()
        val id = call.uuidParam("id")
        val change = call.receive<UserUpdate>()
        if (id == admin.user.id && (change.disabled == true || change.role == User.USER)) {
            throw ApiException(HttpStatusCode.BadRequest, "cannot_change_self", "You can't disable yourself or remove your own admin role.")
        }
        change.role?.let {
            if (it != User.ADMIN && it != User.USER) throw ApiException(HttpStatusCode.BadRequest, "invalid_role", "role must be admin or user.")
            ctx.accounts.setRole(id, it) ?: throw ApiException(HttpStatusCode.NotFound, "not_found")
        }
        change.disabled?.let { ctx.accounts.setDisabled(id, it) ?: throw ApiException(HttpStatusCode.NotFound, "not_found") }
        val summary = ctx.accounts.users().firstOrNull { it.user.id == id } ?: throw ApiException(HttpStatusCode.NotFound, "not_found")
        call.respond(summary.dto())
    }
    /** Removes the user, their invite and everything of theirs. */
    delete("/users/{id}") {
        val admin = call.requireAdmin()
        val id = call.uuidParam("id")
        if (id == admin.user.id) throw ApiException(HttpStatusCode.BadRequest, "cannot_change_self", "You can't remove yourself.")
        if (!ctx.accounts.deleteUser(id)) throw ApiException(HttpStatusCode.NotFound, "not_found")
        call.respond(HttpStatusCode.NoContent)
    }
    get("/invites") {
        call.requireAdmin()
        call.respond(ctx.accounts.invites().map { it.dto() })
    }
    post("/invites") {
        val admin = call.requireAdmin()
        val invite = ctx.accounts.invite(call.receive<InviteRequest>().email, admin.user.id)
        call.respond(HttpStatusCode.Created, invite.dto())
    }
    /** Removes an invite; whoever used it is signed out everywhere and can't sign in again. */
    delete("/invites/{email}") {
        call.requireAdmin()
        if (!ctx.accounts.removeInvite(call.parameters["email"].orEmpty())) throw ApiException(HttpStatusCode.NotFound, "not_found")
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun UserSummary.dto() = AdminUserDto(
    user.id.toString(), user.email, user.name, user.role, user.createdAt.toString(),
    user.disabledAt != null, devices, lastSeenAt?.toString(),
)

private fun Invite.dto() = InviteDto(email, invitedBy, createdAt.toString(), usedAt?.toString())

// ---- Tokens in responses -------------------------------------------------------------------

private suspend fun refreshTokenOf(call: ApplicationCall): String? =
    call.request.cookies[REFRESH_COOKIE]
        ?: runCatching { call.receive<RefreshRequest>().refreshToken }.getOrNull()

/**
 * Android gets the refresh token in the body (it stores it encrypted). The web gets it as a
 * `__Host-` cookie scripts can't read: persistent for 90 days, renewed on every refresh, with
 * "Keep me signed in"; otherwise without an expiry, so it ends when the browser closes.
 */
private suspend fun ApplicationCall.respondSignedIn(ctx: AppContext, issued: Issued) {
    val web = issued.session.deviceType == DeviceType.WEB.db
    if (web) {
        response.cookies.append(
            Cookie(
                name = REFRESH_COOKIE,
                value = issued.refreshToken,
                maxAge = if (issued.session.persistent) TokenService.REFRESH_TTL.seconds.toInt() else null,
                path = "/",
                secure = true,
                httpOnly = true,
                extensions = mapOf("SameSite" to "Strict"),
            ),
        )
    }
    respond(
        TokenResponse(
            accessToken = ctx.tokens.accessToken(issued.user.id, issued.session.id),
            expiresIn = TokenService.ACCESS_TTL.seconds,
            refreshToken = if (web) null else issued.refreshToken,
            user = issued.user.dto(),
        ),
    )
}

internal fun ApplicationCall.clearRefreshCookie() {
    if (request.cookies[REFRESH_COOKIE] == null) return
    response.cookies.append(
        Cookie(REFRESH_COOKIE, "", maxAge = 0, path = "/", secure = true, httpOnly = true, extensions = mapOf("SameSite" to "Strict")),
    )
}

/** "Firefox on Windows" from a User-Agent, for the devices page when the client gives no name. */
fun guessDeviceName(device: DeviceType, userAgent: String?): String {
    if (device == DeviceType.ANDROID) return "Android"
    val ua = userAgent.orEmpty()
    val browser = when {
        "Edg/" in ua -> "Edge"
        "Firefox/" in ua -> "Firefox"
        "Chrome/" in ua -> "Chrome"
        "Safari/" in ua -> "Safari"
        else -> "Browser"
    }
    val os = when {
        "Android" in ua -> "Android"
        "iPhone" in ua || "iPad" in ua -> "iOS"
        "Mac OS X" in ua -> "macOS"
        "Windows" in ua -> "Windows"
        "Linux" in ua -> "Linux"
        else -> null
    }
    return if (os != null) "$browser on $os" else browser
}
