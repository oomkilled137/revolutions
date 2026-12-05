package dev.revolutions.server

/**
 * Everything the server needs, from environment variables (deploy/.env on a host; see
 * deploy/.env.example). Secrets only ever come from the environment, never the repository.
 */
data class Config(
    val port: Int,
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    /** The build, shown by /health: the git commit the image was built from. */
    val version: String,
    /** Signs access tokens (HMAC-SHA256). At least 32 characters; setup.sh generates one. */
    val tokenSecret: String,
    /** Google OAuth client IDs whose ID tokens are accepted (the `aud` claim) (#32). */
    val googleClientIds: Set<String>,
    /** The first admin (#29): may always sign in, and is made an admin when they do. */
    val adminEmail: String?,
    /** The server's YouTube Data API key (#32); empty means no imports. */
    val youtubeApiKey: String = "",
    /** YouTube units the server allows itself per day (YouTube's default allowance is 10,000). */
    val youtubeDailyQuota: Int = 9_000,
    /** The web client's ID, for the web app's Sign in with Google button (GET /config). */
    val googleWebClientId: String? = null,
) {
    init {
        require(tokenSecret.length >= 32) { "TOKEN_SECRET must be at least 32 characters (openssl rand -hex 32)" }
    }

    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): Config {
            fun opt(name: String) = env[name]?.trim()?.takeIf { it.isNotEmpty() }
            fun get(name: String, default: String? = null) =
                opt(name) ?: default ?: error("Environment variable $name is not set (see deploy/.env.example)")
            return Config(
                port = get("PORT", "8080").toInt(),
                databaseUrl = get("DATABASE_URL", "jdbc:postgresql://db:5432/revolutions"),
                databaseUser = get("DATABASE_USER", "revolutions"),
                databasePassword = get("DATABASE_PASSWORD"),
                version = get("REVOLUTIONS_VERSION", "dev"),
                tokenSecret = get("TOKEN_SECRET"),
                googleClientIds = listOfNotNull(opt("GOOGLE_WEB_CLIENT_ID"), opt("GOOGLE_ANDROID_CLIENT_ID")).toSet(),
                adminEmail = opt("ADMIN_EMAIL")?.lowercase(),
                youtubeApiKey = opt("YOUTUBE_API_KEY").orEmpty(),
                youtubeDailyQuota = get("YOUTUBE_DAILY_QUOTA", "9000").toInt(),
                googleWebClientId = opt("GOOGLE_WEB_CLIENT_ID"),
            )
        }
    }
}
