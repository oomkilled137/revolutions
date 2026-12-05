package dev.revolutions.server

import dev.revolutions.core.Elements
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable

/** What a client needs before signing in. Nothing secret: the client ID is public. */
@Serializable
data class ClientConfig(
    /** For Sign in with Google on the web; null until GOOGLE_WEB_CLIENT_ID is set. */
    val googleClientId: String? = null,
    val version: String,
)

/** One of core's elements (#13), for clients that don't run core (the web). */
@Serializable
data class ElementInfo(
    val key: String,
    val name: String,
    /** Mount, Combo or Element: the Elements view's sections. */
    val kind: String,
    /** The type it belongs to (Beefhook is a kind of Hook), or null. */
    val type: String? = null,
)

@Serializable
data class ElementsDto(val version: Int, val elements: List<ElementInfo>)

fun Application.clientRoutes(ctx: AppContext) = routing {
    get("/config") {
        call.respond(ClientConfig(ctx.config.googleWebClientId, ctx.config.version))
    }

    authenticate(ACCESS) {
        /** Core's element list, in its order; changes only with Elements.VERSION. */
        get("/elements") {
            call.respond(ElementsDto(Elements.VERSION, Elements.all.map { ElementInfo(it.key, it.name, it.kind.name, it.type) }))
        }
    }
}
