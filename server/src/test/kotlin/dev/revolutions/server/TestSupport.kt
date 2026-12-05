package dev.revolutions.server

import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.DriverManager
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

    fun freshDatabase(): Database {
        val name = "t${counter.incrementAndGet()}"
        DriverManager.getConnection(container.jdbcUrl, container.username, container.password).use { c ->
            c.createStatement().use { it.execute("create database $name") }
        }
        val url = container.jdbcUrl.replace(Regex("/[^/?]+(\\?|$)"), "/$name$1")
        return Database.connect(url, container.username, container.password, poolSize = 4)
    }
}

fun testConfig() = Config(
    port = 0,
    databaseUrl = "unused",
    databaseUser = "unused",
    databasePassword = "unused",
    version = "test",
)

/** A Ktor test app on a fresh database. */
fun withServer(config: Config = testConfig(), block: suspend ApplicationTestBuilder.(Database) -> Unit) {
    val db = TestPostgres.freshDatabase()
    try {
        testApplication {
            application { module(config, db) }
            block(db)
        }
    } finally {
        db.close()
    }
}
