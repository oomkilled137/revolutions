package dev.revolutions.server

import dev.revolutions.core.Elements
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClientRoutesTest {
    @Test fun configNeedsNoSignIn() = withServer {
        val r = client.get("/config")
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals(TEST_CLIENT_ID, r.body<ClientConfig>().googleClientId)
    }

    @Test fun elementsAreCoresList() = withServer {
        assertEquals(HttpStatusCode.Unauthorized, client.get("/elements").status)
        val user = signIn("friend@example.com")
        val e = client.get("/elements") { auth(user) }.body<ElementsDto>()
        assertEquals(Elements.VERSION, e.version)
        assertEquals(Elements.all.map { it.key }, e.elements.map { it.key })
        assertTrue(e.elements.any { it.type != null })
    }
}
