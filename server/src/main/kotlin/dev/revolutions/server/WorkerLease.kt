package dev.revolutions.server

import org.slf4j.LoggerFactory
import java.sql.Connection
import java.sql.DriverManager

/**
 * Decides which server instance runs the catalog's background work (#62). Every host runs the
 * API, but imports, the scheduled sync, the refresh and the hard stop must run on exactly one,
 * or two instances would import the same page and spend quota twice.
 *
 * The holder keeps a Postgres session-level advisory lock on a connection of its own, outside
 * the pool. The lock lives exactly as long as that session: if the instance dies, or the
 * primary goes away in a failover, the session ends, the lock is released, and another
 * instance takes it on its next [check]. The connection uses the same URL as the pool, so with
 * a multi-host URL (`targetServerType=primary`) it's always on the current primary.
 */
class WorkerLease(
    private val connect: () -> Connection,
    private val key: Long = KEY,
) : AutoCloseable {
    private val log = LoggerFactory.getLogger(WorkerLease::class.java)
    private var held: Connection? = null

    /** Whether this instance held the lease at its last [check]. */
    val isHeld: Boolean get() = held != null

    /**
     * Returns whether this instance holds the lease now: a held lease is kept if its session is
     * still alive; otherwise it tries to take it. Never throws (a database outage means "no").
     */
    @Synchronized
    fun check(): Boolean {
        held?.let { c ->
            if (alive(c)) return true
            log.warn("Lost the background-work lease (its database session ended)")
            closeQuietly(c)
            held = null
        }
        val c = try {
            connect()
        } catch (e: Exception) {
            log.debug("Couldn't connect to take the background-work lease: {}", e.message)
            return false
        }
        val got = try {
            c.createStatement().use { st ->
                st.executeQuery("select pg_try_advisory_lock($key)").use { rs -> rs.next() && rs.getBoolean(1) }
            }
        } catch (e: Exception) {
            log.debug("Couldn't take the background-work lease: {}", e.message)
            false
        }
        if (got) held = c else closeQuietly(c)
        return got
    }

    /** Gives the lease up, so another instance can take it straight away (on shutdown). */
    @Synchronized
    override fun close() {
        held?.let { closeQuietly(it) }
        held = null
    }

    private fun alive(c: Connection): Boolean = try {
        c.isValid(5)
    } catch (e: Exception) {
        false
    }

    private fun closeQuietly(c: Connection) {
        try { c.close() } catch (_: Exception) {}
    }

    companion object {
        /** The advisory lock key. The other keys the server uses (1001, 2002, 4242) are per transaction. */
        const val KEY = 6262L

        /** A lease whose session uses the same URL and login as the pool. */
        fun forDatabase(url: String, user: String, password: String) =
            WorkerLease({ DriverManager.getConnection(url, user, password) })
    }
}
