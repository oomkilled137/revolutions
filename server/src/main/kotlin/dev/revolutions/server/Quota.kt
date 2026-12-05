package dev.revolutions.server

import io.ktor.http.HttpStatusCode
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** What YouTube units are spent on, for the budget and the admin page. */
enum class QuotaPurpose(val db: String) {
    /** The 30-day refresh (#45): first in line, with a reserve nothing else may touch. */
    REFRESH("refresh"),
    /** Background imports of new channels. */
    IMPORT("import"),
    /** The scheduled check for new uploads. */
    SYNC("sync"),
    /** A user's channel search, lookup or preview. */
    SEARCH("search"),
}

data class QuotaLimits(
    /** Units the server allows itself per day; YouTube's default allowance is 10,000. */
    val daily: Int = 9_000,
    /** Kept for the refresh job: the other purposes stop this far short of [daily]. */
    val refreshReserve: Int = 1_500,
    /** Units one user's searches and lookups may spend per day (a search costs 100). */
    val searchPerUser: Int = 1_000,
    /** New channel imports one user may start per day. */
    val importsPerUser: Int = 10,
)

class QuotaExceeded(message: String) : RuntimeException(message)

/**
 * Counts YouTube units per Pacific day (YouTube's quota resets at midnight Pacific), per purpose
 * and per user, and refuses calls that would go over the budget (#24). Every call is logged in
 * quota_usage before it's made, so a crash can't hide spending.
 */
class Quota(private val db: Database, private val clock: Clock, val limits: QuotaLimits) {
    fun today(): LocalDate = LocalDate.now(clock.withZone(PACIFIC))

    suspend fun usedToday(): Int = db.tx { one("select coalesce(sum(units), 0) from quota_usage where day = ?", today()) { it.getInt(1) }!! }

    suspend fun usedToday(purpose: QuotaPurpose, user: UUID?): Int = db.tx {
        one(
            "select coalesce(sum(units), 0) from quota_usage where day = ? and purpose = ? and user_id is not distinct from ?",
            today(), purpose.db, user,
        ) { it.getInt(1) }!!
    }

    /** Records [units] for [purpose], or throws [QuotaExceeded] if that would break a limit. */
    suspend fun spend(purpose: QuotaPurpose, units: Int, user: UUID? = null) {
        db.tx {
            // One spender at a time, so two calls can't both squeeze under the limit.
            one("select pg_advisory_xact_lock(4242)") { }
            val total = one("select coalesce(sum(units), 0) from quota_usage where day = ?", today()) { it.getInt(1) }!!
            val ceiling = if (purpose == QuotaPurpose.REFRESH) limits.daily else limits.daily - limits.refreshReserve
            if (total + units > ceiling) throw QuotaExceeded("The server's YouTube budget for today is used up ($total of ${limits.daily} units).")
            if (purpose == QuotaPurpose.SEARCH && user != null) {
                val mine = one(
                    "select coalesce(sum(units), 0) from quota_usage where day = ? and purpose = 'search' and user_id = ?",
                    today(), user,
                ) { it.getInt(1) }!!
                if (mine + units > limits.searchPerUser) throw QuotaExceeded("You've used today's channel searches. Paste a channel link or @handle instead (those are nearly free), or try again tomorrow.")
            }
            update(
                """
                insert into quota_usage (day, purpose, user_id, units) values (?, ?, ?, ?)
                on conflict (day, purpose, coalesce(user_id, '00000000-0000-0000-0000-000000000000'))
                do update set units = quota_usage.units + excluded.units
                """,
                today(), purpose.db, user, units,
            )
        }
    }

    companion object {
        val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")
    }
}

/** [YouTube] with every call paid for through [Quota] first, under the given purpose and user. */
class QuotaYouTube(private val api: YouTube, private val quota: Quota, private val purpose: QuotaPurpose, private val user: UUID? = null) : YouTube {
    private suspend fun <T> paid(units: Int, call: suspend () -> T): T {
        quota.spend(purpose, units, user)
        return call()
    }

    override suspend fun channels(ids: List<String>) = if (ids.isEmpty()) emptyList() else paid(YouTube.COST) { api.channels(ids) }
    override suspend fun channelByHandle(handle: String) = paid(YouTube.COST) { api.channelByHandle(handle) }
    override suspend fun playlistItems(playlistId: String, pageToken: String?, maxResults: Int) = paid(YouTube.COST) { api.playlistItems(playlistId, pageToken, maxResults) }
    override suspend fun videos(ids: List<String>) = if (ids.isEmpty()) emptyList() else paid(YouTube.COST) { api.videos(ids) }
    override suspend fun searchChannels(query: String, maxResults: Int) = paid(YouTube.SEARCH_COST) { api.searchChannels(query, maxResults) }
}

fun QuotaExceeded.asApiError() = ApiException(HttpStatusCode.TooManyRequests, "quota_exceeded", message)
