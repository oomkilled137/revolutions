package dev.revolutions.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.RoutingRoot
import io.ktor.server.routing.getAllRoutes
import io.ktor.server.application.pluginOrNull
import org.yaml.snakeyaml.Yaml
import kotlin.test.Test
import kotlin.test.assertEquals

/** openapi.yaml lists exactly the routes the server has (#27 generates the web's types from it). */
class OpenApiTest {
    @Test fun theSpecMatchesTheRoutes() = withServer {
        builder.startApplication()
        val root = builder.application.pluginOrNull(RoutingRoot)!!
        val served = root.getAllRoutes().mapNotNull { route ->
            val method = (route.selector as? HttpMethodRouteSelector)?.method ?: return@mapNotNull null
            "${method.value} ${pathOf(route)}"
        }.toSortedSet()

        @Suppress("UNCHECKED_CAST")
        val spec = Yaml().load<Map<String, Any>>(javaClass.getResource("/openapi.yaml")!!.readText())
        val paths = spec["paths"] as Map<String, Map<String, Any>>
        val documented = paths.flatMap { (path, ops) ->
            ops.keys.filter { it.uppercase() in HttpMethod.DefaultMethods.map(HttpMethod::value) }.map { "${it.uppercase()} $path" }
        }.toSortedSet()

        assertEquals(documented, served, "openapi.yaml and the server's routes differ")
    }

    @Test fun theSpecIsServed() = withServer {
        val r = client.get("/openapi.yaml")
        assertEquals(HttpStatusCode.OK, r.status)
        assert(r.bodyAsText().startsWith("openapi: 3.1.0"))
    }

    private fun pathOf(route: RoutingNode): String {
        val segments = generateSequence(route) { it.parent }.toList().reversed().mapNotNull {
            when (val s = it.selector) {
                is PathSegmentConstantRouteSelector -> s.value
                is PathSegmentParameterRouteSelector -> "{${s.name}}"
                else -> null
            }
        }
        return "/" + segments.joinToString("/")
    }
}
