package dev.revolutions.server

import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HealthTest {
    @Test fun healthAnswersWithTheDatabase() = withServer {
        val r = client.get("/health")
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("""{"status":"ok","database":"ok","version":"test"}""", r.bodyAsText())
        // Migrations ran on start.
        assertEquals(1, db.tx { one("select count(*) from server_info") { it.getInt(1) } })
    }

    @Test fun unknownPathsAreJson404s() = withServer {
        val r = client.get("/nope")
        assertEquals(HttpStatusCode.NotFound, r.status)
        assertTrue(r.bodyAsText().contains("not_found"))
    }

    @Test fun malformedBodiesAreJson400s() = withServer {
        val r = client.post("/auth/google") {
            contentType(ContentType.Application.Json)
            setBody("""{"wrong":"shape"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, r.status)
        assertTrue(r.bodyAsText().contains("bad_request"))
    }

    @Test fun configComesFromTheEnvironment() {
        val c = Config.fromEnv(mapOf("DATABASE_PASSWORD" to "secret", "PORT" to "9000", "TOKEN_SECRET" to "x".repeat(32), "ADMIN_EMAIL" to " Admin@Example.com "))
        assertEquals(9000, c.port)
        assertEquals("jdbc:postgresql://db:5432/revolutions", c.databaseUrl)
        assertEquals("dev", c.version)
        assertEquals("admin@example.com", c.adminEmail)
        assertEquals(emptySet(), c.googleClientIds)
    }
}
