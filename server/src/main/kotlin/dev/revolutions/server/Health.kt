package dev.revolutions.server

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable

@Serializable
data class Health(val status: String, val database: String, val version: String)

/** `GET /health`: 200 when the API and its database answer, 503 when the database doesn't. */
fun Application.healthRoutes(config: Config, db: Database) = routing {
    get("/health") {
        val dbOk = runCatching { db.tx { one("select 1") { it.getInt(1) } } == 1 }.getOrDefault(false)
        call.respond(
            if (dbOk) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable,
            Health(if (dbOk) "ok" else "degraded", if (dbOk) "ok" else "unreachable", config.version),
        )
    }
}
