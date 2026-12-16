package dev.revolutions.server

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.respond
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import org.slf4j.event.Level

private val log = LoggerFactory.getLogger("dev.revolutions.server")

fun main() {
    val config = Config.fromEnv()
    val db = Database.connect(config.databaseUrl, config.databaseUser, config.databasePassword)
    val ctx = AppContext(
        config, db, NimbusGoogleVerifier(config.googleClientIds), HttpYouTube(config.youtubeApiKey),
        quotaLimits = QuotaLimits(daily = config.youtubeDailyQuota),
    )
    if (config.googleClientIds.isEmpty()) log.warn("GOOGLE_WEB_CLIENT_ID isn't set: nobody can sign in")
    if (config.youtubeApiKey.isEmpty()) {
        log.warn("YOUTUBE_API_KEY isn't set: no imports, sync or refresh (the hard stop still runs)")
    }
    // The catalog's background work (#24, #45) runs for the life of the process, on whichever
    // instance holds the lease (#62: one at a time, however many hosts run the API).
    val lease = WorkerLease.forDatabase(config.databaseUrl, config.databaseUser, config.databasePassword)
    Runtime.getRuntime().addShutdownHook(Thread { lease.close() })
    ctx.catalog.start(CoroutineScope(Dispatchers.IO + SupervisorJob()), youtubeEnabled = config.youtubeApiKey.isNotEmpty(), lease = lease)
    log.info("Revolutions server {} listening on {}", config.version, config.port)
    embeddedServer(Netty, port = config.port) { module(ctx) }.start(wait = true)
}

/** A JSON error body: `{"error": "not_found", "message": "…"}`. */
@Serializable
data class ApiError(val error: String, val message: String? = null)

/** An error that becomes a JSON response with [status]. */
class ApiException(val status: HttpStatusCode, val error: String, message: String? = null) : RuntimeException(message ?: error)

val ApiJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

fun Application.module(ctx: AppContext) {
    install(ContentNegotiation) { json(ApiJson) }
    install(Compression) { gzip() }
    // Requests arrive through cloudflared (and Caddy for the web app); trust their headers for
    // the client's address, which rate limits use.
    install(XForwardedHeaders)
    install(CallLogging) {
        level = Level.INFO
        filter { it.request.path() != "/health" }
    }
    install(StatusPages) {
        exception<ApiException> { call, e -> call.respond(e.status, ApiError(e.error, e.message)) }
        // A body that isn't the JSON a route expects is the client's mistake, not a server error.
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ApiError("bad_request", "The request body isn't valid for this endpoint."))
        }
        exception<QuotaExceeded> { call, e -> call.respond(HttpStatusCode.TooManyRequests, ApiError("quota_exceeded", e.message)) }
        exception<YouTubeException> { call, e ->
            log.warn("YouTube error on {}: {}", call.request.path(), e.message)
            call.respond(HttpStatusCode.BadGateway, ApiError("youtube_error", "YouTube didn't answer properly. Try again in a minute."))
        }
        exception<Throwable> { call, e ->
            log.error("Unhandled error on {}", call.request.path(), e)
            call.respond(HttpStatusCode.InternalServerError, ApiError("internal", "Something went wrong on the server."))
        }
        status(HttpStatusCode.NotFound) { call, status -> call.respond(status, ApiError("not_found")) }
    }
    installAuth(ctx)
    healthRoutes(ctx.config, ctx.db)
    openApiRoutes()
    authRoutes(ctx)
    catalogRoutes(ctx)
    userDataRoutes(ctx)
    clientRoutes(ctx)
}
