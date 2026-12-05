package dev.revolutions.server

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Timestamp
import java.sql.Types
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * Postgres through a small connection pool, with plain SQL. Migrations in
 * src/main/resources/db/migration (V<n>__name.sql) run on start, before the API serves anything.
 */
class Database(private val dataSource: HikariDataSource) : AutoCloseable {

    /** Runs [block] in one transaction on an IO thread: committed if it returns, rolled back if it throws. */
    suspend fun <T> tx(block: Tx.() -> T): T = withContext(Dispatchers.IO) { txBlocking(block) }

    fun <T> txBlocking(block: Tx.() -> T): T = dataSource.connection.use { c ->
        c.autoCommit = false
        try {
            Tx(c).block().also { c.commit() }
        } catch (e: Throwable) {
            c.rollback()
            throw e
        }
    }

    override fun close() = dataSource.close()

    companion object {
        fun connect(url: String, user: String, password: String, poolSize: Int = 10): Database {
            val ds = HikariDataSource(HikariConfig().apply {
                jdbcUrl = url
                username = user
                this.password = password
                maximumPoolSize = poolSize
                poolName = "revolutions"
            })
            Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate()
            return Database(ds)
        }
    }
}

/** One transaction's connection, with helpers that bind `?` parameters in order. */
class Tx(val connection: Connection) {
    fun <T> query(sql: String, vararg params: Any?, map: (ResultSet) -> T): List<T> =
        connection.prepareStatement(sql).use { st ->
            st.bind(params)
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(map(rs)) } }
        }

    fun <T> one(sql: String, vararg params: Any?, map: (ResultSet) -> T): T? = query(sql, *params, map = map).firstOrNull()

    fun update(sql: String, vararg params: Any?): Int =
        connection.prepareStatement(sql).use { st -> st.bind(params); st.executeUpdate() }

    /** Runs [sql] once per row of [rows], as one JDBC batch. */
    fun batch(sql: String, rows: List<List<Any?>>) {
        if (rows.isEmpty()) return
        connection.prepareStatement(sql).use { st ->
            for (row in rows) { st.bind(row.toTypedArray()); st.addBatch() }
            st.executeBatch()
        }
    }

    private fun PreparedStatement.bind(params: Array<out Any?>) {
        params.forEachIndexed { i, p ->
            val at = i + 1
            when (p) {
                null -> setNull(at, Types.NULL)
                is Instant -> setObject(at, OffsetDateTime.ofInstant(p, ZoneOffset.UTC))
                is UUID -> setObject(at, p)
                is List<*> -> setArray(at, connection.createArrayOf("text", p.toTypedArray()))
                else -> setObject(at, p)
            }
        }
    }
}

fun ResultSet.instant(column: String): Instant? = getObject(column, OffsetDateTime::class.java)?.toInstant()
fun ResultSet.uuid(column: String): UUID? = getObject(column, UUID::class.java)
fun ResultSet.intOrNull(column: String): Int? = getInt(column).takeUnless { wasNull() }
fun ResultSet.longOrNull(column: String): Long? = getLong(column).takeUnless { wasNull() }
fun ResultSet.floatOrNull(column: String): Float? = getFloat(column).takeUnless { wasNull() }
fun Timestamp.toUtc(): Instant = toInstant()
