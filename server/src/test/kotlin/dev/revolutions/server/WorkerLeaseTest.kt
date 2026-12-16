package dev.revolutions.server

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.sql.DriverManager
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** #62: every host runs the API, but only one instance at a time does the background work. */
class WorkerLeaseTest {
    private val url = TestPostgres.freshUrl()
    private fun lease() = WorkerLease.forDatabase(url, TestPostgres.user, TestPostgres.password)

    @Test fun onlyOneInstanceHoldsTheLease() {
        lease().use { a ->
            lease().use { b ->
                assertTrue(a.check())
                assertFalse(b.check())
                // The holder keeps it on later checks, and the other keeps being refused.
                assertTrue(a.check())
                assertFalse(b.check())
                assertTrue(a.isHeld)
                assertFalse(b.isHeld)
            }
        }
    }

    @Test fun anotherInstanceTakesOverWhenTheHolderStops() {
        lease().use { b ->
            val a = lease()
            assertTrue(a.check())
            assertFalse(b.check())
            a.close()
            assertTrue(b.check())
        }
    }

    @Test fun aLostSessionLosesTheLease() {
        // As in a failover: the primary goes away and takes the holder's session with it.
        lease().use { a ->
            lease().use { b ->
                assertTrue(a.check())
                DriverManager.getConnection(url, TestPostgres.user, TestPostgres.password).use { c ->
                    c.createStatement().use {
                        it.execute(
                            "select pg_terminate_backend(pid) from pg_locks " +
                                "where locktype = 'advisory' and objid = ${WorkerLease.KEY} and granted",
                        )
                    }
                }
                assertTrue(b.check())
                assertFalse(a.check())
            }
        }
    }

    @Test fun noDatabaseMeansNoLease() {
        val down = WorkerLease({ error("connection refused") })
        assertFalse(down.check())
    }

    @Test fun onlyTheHolderRunsTheStartUpSteps() = runBlocking {
        val db = Database.connect(url, TestPostgres.user, TestPostgres.password, poolSize = 4)
        val clock = TestClock()
        db.tx {
            update("insert into channels (id, title, uploads_playlist_id, fetched_at) values ('UC1', 'One', 'UU1', now())")
            update("insert into import_jobs (channel_id, status) values ('UC1', 'running')")
        }
        fun status() = db.txBlocking { one("select status from import_jobs") { it.getString(1) } }
        val schedule = CatalogSchedule(tick = Duration.ofMillis(50))
        fun service() = CatalogService(db, FakeYouTube(), Quota(db, clock, QuotaLimits()), clock, schedule)

        val holder = lease()
        assertTrue(holder.check())
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            // A second instance waits: the job another instance is running stays running.
            service().start(scope, youtubeEnabled = false, lease = lease())
            delay(500)
            assertEquals("running", status())

            // The holder goes away: the waiting instance takes over and requeues the job, so
            // the import resumes from its saved page.
            holder.close()
            var waited = 0
            while (status() != "queued" && waited < 5000) { delay(50); waited += 50 }
            assertEquals("queued", status())
        } finally {
            scope.cancel()
            db.close()
        }
    }
}
