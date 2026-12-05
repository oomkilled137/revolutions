package dev.revolutions.server

import java.time.Clock

/** What the API's routes share: settings, the database, and the outside services (fakes in tests). */
class AppContext(
    val config: Config,
    val db: Database,
    val google: GoogleVerifier,
    val clock: Clock = Clock.systemUTC(),
) {
    val tokens = TokenService(config.tokenSecret, clock)
    val accounts = Accounts(db, clock)
}
