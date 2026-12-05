package dev.revolutions.server

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.jwk.source.JWKSource
import com.nimbusds.jose.jwk.source.JWKSourceBuilder
import com.nimbusds.jose.proc.JWSVerificationKeySelector
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier
import com.nimbusds.jwt.proc.DefaultJWTProcessor
import io.ktor.http.HttpStatusCode
import java.net.URI

/** Who a Google ID token says signed in. */
data class GoogleIdentity(val email: String, val name: String, val picture: String?)

/** Checks a Google ID token from Sign in with Google (Android Credential Manager or the web). */
fun interface GoogleVerifier {
    /** The token's identity; throws [ApiException] (401) if it isn't a valid token for this app. */
    fun verify(idToken: String): GoogleIdentity
}

/**
 * Verifies ID tokens locally against Google's public keys: signature (RS256), issuer, audience
 * (one of our client IDs, #32), expiry, and a verified email. Google is only asked for its keys,
 * which are cached; it's only involved at sign-in (#22), never afterwards.
 */
class NimbusGoogleVerifier(
    private val clientIds: Set<String>,
    keys: JWKSource<SecurityContext> = JWKSourceBuilder.create<SecurityContext>(URI(GOOGLE_KEYS).toURL()).retrying(true).build(),
) : GoogleVerifier {
    private val processor = DefaultJWTProcessor<SecurityContext>().apply {
        jwsKeySelector = JWSVerificationKeySelector(JWSAlgorithm.RS256, keys)
        jwtClaimsSetVerifier = DefaultJWTClaimsVerifier(
            clientIds,
            JWTClaimsSet.Builder().build(),
            setOf("iss", "aud", "exp", "email"),
            null,
        )
    }

    override fun verify(idToken: String): GoogleIdentity {
        if (clientIds.isEmpty()) throw ApiException(HttpStatusCode.ServiceUnavailable, "sign_in_not_configured", "Google sign-in isn't configured on this server (GOOGLE_WEB_CLIENT_ID).")
        val claims = try {
            processor.process(idToken, null)
        } catch (e: Exception) {
            throw ApiException(HttpStatusCode.Unauthorized, "invalid_google_token", "That Google sign-in couldn't be verified.")
        }
        if (claims.issuer !in ISSUERS) throw ApiException(HttpStatusCode.Unauthorized, "invalid_google_token", "Not a Google token.")
        if (claims.getBooleanClaim("email_verified") != true) throw ApiException(HttpStatusCode.Unauthorized, "email_not_verified", "That Google account's email isn't verified.")
        return GoogleIdentity(
            email = claims.getStringClaim("email").lowercase(),
            name = claims.getStringClaim("name").orEmpty(),
            picture = claims.getStringClaim("picture"),
        )
    }

    companion object {
        const val GOOGLE_KEYS = "https://www.googleapis.com/oauth2/v3/certs"
        val ISSUERS = setOf("https://accounts.google.com", "accounts.google.com")
    }
}
