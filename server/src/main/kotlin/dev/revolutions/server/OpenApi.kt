package dev.revolutions.server

import io.ktor.http.ContentType
import io.ktor.server.application.Application
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

/**
 * The API's definition, `server/src/main/resources/openapi.yaml`, served at /openapi.yaml. The
 * web app generates its TypeScript types from it (#27). OpenApiTest fails if a route is added
 * without it, or it lists a route that doesn't exist, so the two stay in step.
 */
fun Application.openApiRoutes() = routing {
    get("/openapi.yaml") {
        val spec = Application::class.java.getResource("/openapi.yaml")!!.readText()
        call.respondText(spec, ContentType.parse("application/yaml"))
    }
}
