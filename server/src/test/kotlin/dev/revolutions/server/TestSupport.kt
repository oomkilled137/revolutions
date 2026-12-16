package dev.revolutions.server

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.call.body
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.DriverManager
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger

/**
 * One Postgres in Docker for the whole test run (Testcontainers), and a fresh, migrated
 * database for each caller, so tests never see each other's rows.
 */
object TestPostgres {
    private val container: PostgreSQLContainer by lazy {
        PostgreSQLContainer("postgres:17-alpine").apply { start() }
    }
    private val counter = AtomicInteger()

    fun freshDatabase(): Database = Database.connect(freshUrl(), user, password, poolSize = 4)

    /** A new, empty database's JDBC URL (log in with [user] and [password]). */
    fun freshUrl(): String {
        val name = "t${counter.incrementAndGet()}"
        DriverManager.getConnection(container.jdbcUrl, container.username, container.password).use { c ->
            c.createStatement().use { it.execute("create database $name") }
        }
        return container.jdbcUrl.replace(Regex("/[^/?]+(\\?|$)"), "/$name$1")
    }

    val user: String get() = container.username
    val password: String get() = container.password
}

/** A clock tests can move forward. */
class TestClock(var now: Instant = Instant.parse("2027-01-01T12:00:00Z")) : Clock() {
    override fun instant(): Instant = now
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    fun advance(d: Duration) { now += d }
}

const val ADMIN_EMAIL = "admin@example.com"
const val TEST_CLIENT_ID = "test-client.apps.googleusercontent.com"

fun testConfig() = Config(
    port = 0,
    databaseUrl = "unused",
    databaseUser = "unused",
    databasePassword = "unused",
    version = "test",
    tokenSecret = "test-secret-that-is-at-least-32-characters-long",
    googleClientIds = setOf(TEST_CLIENT_ID),
    googleWebClientId = TEST_CLIENT_ID,
    adminEmail = ADMIN_EMAIL,
)

/**
 * Stands in for Google: mints ID tokens with a key generated for the test run, and the server
 * verifies them with the real verifier against that key.
 */
object FakeGoogle {
    private val key: RSAKey = RSAKeyGenerator(2048).keyID("test-key").generate()
    private val otherKey: RSAKey = RSAKeyGenerator(2048).keyID("test-key").generate()
    val verifier = NimbusGoogleVerifier(setOf(TEST_CLIENT_ID), ImmutableJWKSet<SecurityContext>(JWKSet(key.toPublicJWK())))

    fun idToken(
        email: String,
        name: String = email.substringBefore('@'),
        audience: String = TEST_CLIENT_ID,
        issuer: String = "https://accounts.google.com",
        verified: Boolean = true,
        expiresIn: Duration = Duration.ofHours(1),
        signedByOtherKey: Boolean = false,
    ): String {
        val now = Instant.now()
        val claims = JWTClaimsSet.Builder()
            .issuer(issuer).audience(audience).subject("google-$email")
            .claim("email", email).claim("email_verified", verified).claim("name", name)
            .issueTime(Date.from(now)).expirationTime(Date.from(now + expiresIn))
            .build()
        val jwt = SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-key").build(), claims)
        jwt.sign(RSASSASigner(if (signedByOtherKey) otherKey else key))
        return jwt.serialize()
    }
}

class TestEnv(val builder: ApplicationTestBuilder, val db: Database, val ctx: AppContext, val clock: TestClock, val youtube: FakeYouTube) {
    val client: HttpClient = builder.createClient { install(ContentNegotiation) { json(ApiJson) } }

    /** Signs in on Android (invites the email first unless [invite] is false). */
    /**
     * Sends [t]'s access token, re-signed at the test clock's time for the same session: tests
     * that move the clock days ahead would otherwise send expired tokens. The session itself is
     * still checked, so a revoked or expired session fails as it would for a real client.
     */
    fun HttpRequestBuilder.auth(t: TokenResponse) {
        val claims = com.auth0.jwt.JWT.decode(t.accessToken)
        val session = java.util.UUID.fromString(claims.getClaim(TokenService.SESSION_CLAIM).asString())
        bearerAuth(ctx.tokens.accessToken(java.util.UUID.fromString(claims.subject), session))
    }

    suspend fun signIn(email: String, invite: Boolean = true, device: String = "android"): TokenResponse {
        if (invite && email != ADMIN_EMAIL) ctx.db.tx { update("insert into invites (email) values (?) on conflict do nothing", email) }
        val r = signInRaw(email, device)
        check(r.status.value == 200) { "sign-in failed: ${r.status}" }
        return r.body()
    }

    suspend fun signInRaw(email: String, device: String = "android", keepSignedIn: Boolean = true): HttpResponse =
        client.post("/auth/google") {
            contentType(ContentType.Application.Json)
            setBody(SignInRequest(FakeGoogle.idToken(email), device, "Test device", keepSignedIn))
        }
}


/** A Ktor test app on a fresh database, with a fake Google and a fake YouTube. */
fun withServer(config: Config = testConfig(), quota: QuotaLimits = QuotaLimits(), block: suspend TestEnv.() -> Unit) {
    val db = TestPostgres.freshDatabase()
    val clock = TestClock()
    val youtube = FakeYouTube()
    val ctx = AppContext(config, db, FakeGoogle.verifier, youtube, clock, quota)
    try {
        testApplication {
            application { module(ctx) }
            TestEnv(this, db, ctx, clock, youtube).block()
        }
    } finally {
        db.close()
    }
}
