package dev.revolutions.server

import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthTest {
    private suspend fun TestEnv.me(t: TokenResponse) = client.get("/me") { auth(t) }

    private suspend fun TestEnv.refresh(token: String) = client.post("/auth/refresh") {
        contentType(ContentType.Application.Json)
        setBody(RefreshRequest(token))
    }

    private suspend fun HttpResponse.error() = body<ApiError>().error

    // ---- The allowlist -------------------------------------------------------------------

    @Test fun anInvitedEmailSignsInAndAnyoneElseDoesnt() = withServer {
        val t = signIn("friend@example.com")
        assertNotNull(t.refreshToken)
        assertEquals("user", t.user.role)
        assertEquals("friend@example.com", me(t).body<UserDto>().email)

        val stranger = signInRaw("stranger@example.com")
        assertEquals(HttpStatusCode.Forbidden, stranger.status)
        assertEquals("not_invited", stranger.error())
    }

    @Test fun emailsAreMatchedWithoutCase() = withServer {
        ctx.db.tx { update("insert into invites (email) values ('mixed@example.com')") }
        assertEquals(HttpStatusCode.OK, signInRaw("Mixed@Example.COM").status)
    }

    @Test fun theAdminEmailNeedsNoInviteAndIsAnAdmin() = withServer {
        val admin = signIn(ADMIN_EMAIL)
        assertEquals("admin", admin.user.role)
        assertEquals(HttpStatusCode.OK, client.get("/admin/users") { auth(admin) }.status)

        val user = signIn("friend@example.com")
        val r = client.get("/admin/users") { auth(user) }
        assertEquals(HttpStatusCode.Forbidden, r.status)
        assertEquals("admin_only", r.error())
    }

    @Test fun badGoogleTokensAreRefused() = withServer {
        ctx.db.tx { update("insert into invites (email) values ('friend@example.com')") }
        suspend fun tryToken(token: String) = client.post("/auth/google") {
            contentType(ContentType.Application.Json)
            setBody(SignInRequest(token, "android"))
        }
        for (token in listOf(
            FakeGoogle.idToken("friend@example.com", audience = "someone-elses-client"),
            FakeGoogle.idToken("friend@example.com", issuer = "https://evil.example.com"),
            FakeGoogle.idToken("friend@example.com", signedByOtherKey = true),
            FakeGoogle.idToken("friend@example.com", expiresIn = Duration.ofMinutes(-10)),
            FakeGoogle.idToken("friend@example.com", verified = false),
            "not a token",
        )) {
            assertEquals(HttpStatusCode.Unauthorized, tryToken(token).status, token)
        }
    }

    // ---- Tokens --------------------------------------------------------------------------

    @Test fun refreshRotatesTheToken() = withServer {
        val t = signIn("friend@example.com")
        val r = refresh(t.refreshToken!!)
        assertEquals(HttpStatusCode.OK, r.status)
        val next = r.body<TokenResponse>()
        assertNotEquals(t.refreshToken, next.refreshToken)
        assertEquals(HttpStatusCode.OK, me(next).status)
        assertEquals(HttpStatusCode.OK, refresh(next.refreshToken!!).status)
    }

    @Test fun reusingARetiredRefreshTokenSignsTheDeviceOut() = withServer {
        val t = signIn("friend@example.com")
        val next = refresh(t.refreshToken!!).body<TokenResponse>()
        clock.advance(Duration.ofMinutes(1))

        val stolen = refresh(t.refreshToken!!)
        assertEquals(HttpStatusCode.Unauthorized, stolen.status)
        assertEquals("token_reused", stolen.error())
        // The whole device is signed out: its newest tokens stop working too.
        assertEquals(HttpStatusCode.Unauthorized, refresh(next.refreshToken!!).status)
        assertEquals(HttpStatusCode.Unauthorized, me(next).status)
    }

    @Test fun aRefreshRaceIsToldToRetryNotSignedOut() = withServer {
        val t = signIn("friend@example.com")
        val next = refresh(t.refreshToken!!).body<TokenResponse>()
        val race = refresh(t.refreshToken!!)
        assertEquals(HttpStatusCode.Conflict, race.status)
        assertEquals("refresh_retry", race.error())
        assertEquals(HttpStatusCode.OK, refresh(next.refreshToken!!).status)
    }

    @Test fun accessTokensExpireAndRefreshTokensSlide() = withServer {
        val t = signIn("friend@example.com")
        clock.advance(Duration.ofMinutes(16))
        // The raw token: auth() would re-sign it at the clock's time.
        assertEquals(HttpStatusCode.Unauthorized, client.get("/me") { bearerAuth(t.accessToken) }.status)

        // Used every 80 days, a refresh token never runs out.
        var token = t.refreshToken!!
        repeat(3) {
            clock.advance(Duration.ofDays(80))
            val r = refresh(token)
            assertEquals(HttpStatusCode.OK, r.status)
            token = r.body<TokenResponse>().refreshToken!!
        }
        clock.advance(Duration.ofDays(91))
        assertEquals(HttpStatusCode.Unauthorized, refresh(token).status)
    }

    @Test fun signingOutRevokesAtOnce() = withServer {
        val t = signIn("friend@example.com")
        val r = client.post("/auth/signout") { auth(t) }
        assertEquals(HttpStatusCode.NoContent, r.status)
        assertEquals(HttpStatusCode.Unauthorized, me(t).status)
        assertEquals(HttpStatusCode.Unauthorized, refresh(t.refreshToken!!).status)
    }

    @Test fun signingOutWorksWithOnlyTheRefreshToken() = withServer {
        val t = signIn("friend@example.com")
        client.post("/auth/signout") { contentType(ContentType.Application.Json); setBody(RefreshRequest(t.refreshToken)) }
        assertEquals(HttpStatusCode.Unauthorized, me(t).status)
    }

    // ---- The web's cookie ----------------------------------------------------------------

    private fun HttpResponse.refreshCookie(): String? =
        headers.getAll(HttpHeaders.SetCookie)?.firstOrNull { it.startsWith("$REFRESH_COOKIE=") }

    @Test fun theWebGetsAnHttpOnlyCookieNotABodyToken() = withServer {
        ctx.db.tx { update("insert into invites (email) values ('friend@example.com')") }
        val r = signInRaw("friend@example.com", device = "web", keepSignedIn = true)
        assertEquals(HttpStatusCode.OK, r.status)
        assertNull(r.body<TokenResponse>().refreshToken)
        val cookie = r.refreshCookie()!!
        for (attr in listOf("Secure", "HttpOnly", "SameSite=Strict", "Path=/", "Max-Age=7776000")) {
            assertTrue(cookie.contains(attr, ignoreCase = true), "$attr in $cookie")
        }
        assertFalse(cookie.contains("Domain=", ignoreCase = true))

        // Refresh with the cookie: a new cookie, renewed for another 90 days.
        val value = cookie.substringAfter("=").substringBefore(";")
        val refreshed = client.post("/auth/refresh") { header(HttpHeaders.Cookie, "$REFRESH_COOKIE=$value") }
        assertEquals(HttpStatusCode.OK, refreshed.status)
        val again = refreshed.refreshCookie()!!
        assertNotEquals(value, again.substringAfter("=").substringBefore(";"))
        assertTrue(again.contains("Max-Age=7776000"))
    }

    @Test fun withoutKeepMeSignedInTheCookieEndsWithTheBrowser() = withServer {
        ctx.db.tx { update("insert into invites (email) values ('friend@example.com')") }
        val cookie = signInRaw("friend@example.com", device = "web", keepSignedIn = false).refreshCookie()!!
        assertFalse(cookie.contains("Max-Age", ignoreCase = true), cookie)
        assertFalse(cookie.contains("Expires", ignoreCase = true), cookie)
        val value = cookie.substringAfter("=").substringBefore(";")
        val again = client.post("/auth/refresh") { header(HttpHeaders.Cookie, "$REFRESH_COOKIE=$value") }.refreshCookie()!!
        assertFalse(again.contains("Max-Age", ignoreCase = true), again)
    }

    // ---- Devices -------------------------------------------------------------------------

    @Test fun theDevicesPageSignsOutOneDeviceOrAll() = withServer {
        val phone = signIn("friend@example.com")
        val laptop = signIn("friend@example.com", device = "web")
        val devices = client.get("/me/devices") { auth(phone) }.body<List<DeviceDto>>()
        assertEquals(2, devices.size)
        assertEquals(listOf(true), devices.filter { it.type == "android" }.map { it.current })
        assertEquals("Test device", devices[0].name)

        val laptopId = devices.single { it.type == "web" }.id
        assertEquals(HttpStatusCode.NoContent, client.delete("/me/devices/$laptopId") { auth(phone) }.status)
        assertEquals(HttpStatusCode.Unauthorized, me(laptop).status)
        assertEquals(HttpStatusCode.OK, me(phone).status)

        val tablet = signIn("friend@example.com")
        assertEquals(HttpStatusCode.NoContent, client.delete("/me/devices") { auth(phone) }.status)
        assertEquals(HttpStatusCode.Unauthorized, me(phone).status)
        assertEquals(HttpStatusCode.Unauthorized, me(tablet).status)
    }

    @Test fun nobodyCanSignOutSomeoneElsesDevice() = withServer {
        val mine = signIn("friend@example.com")
        val theirs = signIn("other@example.com")
        val theirId = client.get("/me/devices") { auth(theirs) }.body<List<DeviceDto>>().single().id
        assertEquals(HttpStatusCode.NotFound, client.delete("/me/devices/$theirId") { auth(mine) }.status)
        assertEquals(HttpStatusCode.OK, me(theirs).status)
    }

    // ---- Admin ---------------------------------------------------------------------------

    @Test fun adminsInviteAndThenTheInviteWorks() = withServer {
        val admin = signIn(ADMIN_EMAIL)
        val r = client.post("/admin/invites") { auth(admin); contentType(ContentType.Application.Json); setBody(InviteRequest(" New@Example.com ")) }
        assertEquals(HttpStatusCode.Created, r.status)
        assertEquals("new@example.com", r.body<InviteDto>().email)
        assertEquals(ADMIN_EMAIL, r.body<InviteDto>().invitedBy)
        assertEquals(HttpStatusCode.OK, signInRaw("new@example.com").status)
        assertNotNull(client.get("/admin/invites") { auth(admin) }.body<List<InviteDto>>().single().usedAt)

        val bad = client.post("/admin/invites") { auth(admin); contentType(ContentType.Application.Json); setBody(InviteRequest("not an email")) }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
    }

    @Test fun disablingAUserSignsThemOutEverywhereAtOnce() = withServer {
        val admin = signIn(ADMIN_EMAIL)
        val user = signIn("friend@example.com")
        val r = client.patch("/admin/users/${user.user.id}") { auth(admin); contentType(ContentType.Application.Json); setBody(UserUpdate(disabled = true)) }
        assertEquals(HttpStatusCode.OK, r.status)
        assertTrue(r.body<AdminUserDto>().disabled)
        assertEquals(HttpStatusCode.Unauthorized, me(user).status)
        assertEquals(HttpStatusCode.Unauthorized, refresh(user.refreshToken!!).status)
        assertEquals("account_disabled", signInRaw("friend@example.com").error())

        client.patch("/admin/users/${user.user.id}") { auth(admin); contentType(ContentType.Application.Json); setBody(UserUpdate(disabled = false)) }
        assertEquals(HttpStatusCode.OK, signInRaw("friend@example.com").status)
    }

    @Test fun removingAnInviteSignsTheUserOutAndKeepsThemOut() = withServer {
        val admin = signIn(ADMIN_EMAIL)
        val user = signIn("friend@example.com")
        assertEquals(HttpStatusCode.NoContent, client.delete("/admin/invites/friend@example.com") { auth(admin) }.status)
        assertEquals(HttpStatusCode.Unauthorized, me(user).status)
        assertEquals("not_invited", signInRaw("friend@example.com").error())
    }

    @Test fun removingAUserRemovesTheirInviteToo() = withServer {
        val admin = signIn(ADMIN_EMAIL)
        val user = signIn("friend@example.com")
        assertEquals(HttpStatusCode.NoContent, client.delete("/admin/users/${user.user.id}") { auth(admin) }.status)
        assertEquals(HttpStatusCode.Unauthorized, me(user).status)
        assertEquals(listOf(ADMIN_EMAIL), client.get("/admin/users") { auth(admin) }.body<List<AdminUserDto>>().map { it.email })
        assertEquals("not_invited", signInRaw("friend@example.com").error())
    }

    @Test fun adminsCantLockThemselvesOut() = withServer {
        val admin = signIn(ADMIN_EMAIL)
        val id = admin.user.id
        assertEquals(HttpStatusCode.BadRequest, client.patch("/admin/users/$id") { auth(admin); contentType(ContentType.Application.Json); setBody(UserUpdate(disabled = true)) }.status)
        assertEquals(HttpStatusCode.BadRequest, client.patch("/admin/users/$id") { auth(admin); contentType(ContentType.Application.Json); setBody(UserUpdate(role = "user")) }.status)
        assertEquals(HttpStatusCode.BadRequest, client.delete("/admin/users/$id") { auth(admin) }.status)
    }

    @Test fun adminsCanMakeAnotherAdmin() = withServer {
        val admin = signIn(ADMIN_EMAIL)
        val user = signIn("friend@example.com")
        client.patch("/admin/users/${user.user.id}") { auth(admin); contentType(ContentType.Application.Json); setBody(UserUpdate(role = "admin")) }
        assertEquals(HttpStatusCode.OK, client.get("/admin/invites") { auth(user) }.status)
    }

    // ---- Abuse ---------------------------------------------------------------------------

    @Test fun signInIsRateLimited() = withServer {
        val statuses = (1..35).map { signInRaw("stranger@example.com").status }
        assertEquals(HttpStatusCode.Forbidden, statuses.first())
        assertEquals(HttpStatusCode.TooManyRequests, statuses.last())
    }

    @Test fun requestsWithoutATokenAreRefused() = withServer {
        val r = client.get("/me")
        assertEquals(HttpStatusCode.Unauthorized, r.status)
        assertTrue(r.bodyAsText().contains("unauthorized"))
        assertEquals(HttpStatusCode.Unauthorized, client.get("/me") { header(HttpHeaders.Authorization, "Bearer junk") }.status)
    }

    @Test fun deviceNamesAreGuessedFromTheBrowser() {
        assertEquals("Firefox on Windows", guessDeviceName(DeviceType.WEB, "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"))
        assertEquals("Safari on macOS", guessDeviceName(DeviceType.WEB, "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_0) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"))
        assertEquals("Chrome on Android", guessDeviceName(DeviceType.WEB, "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Mobile Safari/537.36"))
    }
}
