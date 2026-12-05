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
) {
    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): Config {
            fun get(name: String, default: String? = null) =
                env[name]?.takeIf { it.isNotBlank() } ?: default ?: error("Environment variable $name is not set (see deploy/.env.example)")
            return Config(
                port = get("PORT", "8080").toInt(),
                databaseUrl = get("DATABASE_URL", "jdbc:postgresql://db:5432/revolutions"),
                databaseUser = get("DATABASE_USER", "revolutions"),
                databasePassword = get("DATABASE_PASSWORD"),
                version = get("REVOLUTIONS_VERSION", "dev"),
            )
        }
    }
}
