package dev.revolutions.server

import java.time.Clock

/** What the API's routes share: settings, the database, and the outside services (fakes in tests). */
class AppContext(
    val config: Config,
    val db: Database,
    val google: GoogleVerifier,
    /** The raw YouTube API; spend through [QuotaYouTube] (CatalogService and the routes do). */
    val youtube: YouTube,
    val clock: Clock = Clock.systemUTC(),
    quotaLimits: QuotaLimits = QuotaLimits(),
    schedule: CatalogSchedule = CatalogSchedule(),
) {
    val tokens = TokenService(config.tokenSecret, clock)
    val accounts = Accounts(db, clock)
    val quota = Quota(db, clock, quotaLimits)
    val catalog = CatalogService(db, youtube, quota, clock, schedule)
}
