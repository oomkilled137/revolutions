package dev.revolutions.server

import com.auth0.jwt.JWT
import com.auth0.jwt.JWTVerifier
import com.auth0.jwt.algorithms.Algorithm
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.Date
import java.util.UUID

/**
 * The server's own tokens (#22). Google is only used at sign-in; after that these keep the
 * session:
 * - an access token: a JWT (HMAC-SHA256) naming the user and the session, valid for
 *   [ACCESS_TTL]. Every request also checks that the session is live and the user enabled, so
 *   signing out or disabling someone takes effect at once.
 * - a refresh token: 32 random bytes, stored only as a SHA-256 hash, valid for [REFRESH_TTL]
 *   from its last use and replaced on every use.
 */
class TokenService(secret: String, private val clock: Clock) {
    private val algorithm = Algorithm.HMAC256(secret)
    private val random = SecureRandom()

    val verifier: JWTVerifier = (JWT.require(algorithm).withIssuer(ISSUER).withAudience(AUDIENCE) as JWTVerifier.BaseVerification)
        .build(clock)

    fun accessToken(userId: UUID, sessionId: UUID): String {
        val now = clock.instant()
        return JWT.create()
            .withIssuer(ISSUER)
            .withAudience(AUDIENCE)
            .withSubject(userId.toString())
            .withClaim(SESSION_CLAIM, sessionId.toString())
            .withIssuedAt(Date.from(now))
            .withExpiresAt(Date.from(now + ACCESS_TTL))
            .sign(algorithm)
    }

    fun newRefreshToken(): String = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    companion object {
        const val ISSUER = "revolutions"
        const val AUDIENCE = "revolutions-api"
        const val SESSION_CLAIM = "sid"
        val ACCESS_TTL: Duration = Duration.ofMinutes(15)
        val REFRESH_TTL: Duration = Duration.ofDays(90)
        /**
         * A refresh token used again within this long of being replaced is a race (two browser
         * tabs refreshing at once), not theft: the client is told to retry with its new cookie.
         */
        val REUSE_GRACE: Duration = Duration.ofSeconds(10)

        fun hash(token: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
    }
}
