package dev.revolutions.server

import io.ktor.http.HttpStatusCode
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID

enum class DeviceType(val db: String) {
    ANDROID("android"), WEB("web");

    companion object {
        fun of(s: String) = entries.firstOrNull { it.db == s.lowercase() }
            ?: throw ApiException(HttpStatusCode.BadRequest, "invalid_device_type", "deviceType must be android or web.")
    }
}

data class User(
    val id: UUID,
    val email: String,
    val name: String,
    val picture: String?,
    val role: String,
    val createdAt: Instant,
    val disabledAt: Instant?,
) {
    val isAdmin get() = role == ADMIN

    companion object {
        const val ADMIN = "admin"
        const val USER = "user"
    }
}

/** A signed-in request: who, and from which device. */
data class Caller(val user: User, val sessionId: UUID)

data class Session(
    val id: UUID,
    val userId: UUID,
    val deviceType: String,
    val deviceName: String,
    val persistent: Boolean,
    val createdAt: Instant,
    val lastUsedAt: Instant,
)

/** A new or rotated refresh token, with what the response needs. */
data class Issued(val user: User, val session: Session, val refreshToken: String)

data class Invite(val email: String, val invitedBy: String?, val createdAt: Instant, val usedAt: Instant?)

data class UserSummary(val user: User, val devices: Int, val lastSeenAt: Instant?)

/** Users, invites and sessions (#22). Every write is one transaction. */
class Accounts(private val db: Database, private val clock: Clock) {
    private fun now() = clock.instant()

    // ---- Sign-in and tokens ----------------------------------------------------------------

    /**
     * Signs in a verified Google identity on a new device. Only invited emails and [adminEmail]
     * get in; the admin email is made an admin. A disabled user is refused.
     */
    suspend fun signIn(identity: GoogleIdentity, device: DeviceType, deviceName: String, persistent: Boolean, adminEmail: String?, newToken: String): Issued = db.tx {
        val email = identity.email.lowercase()
        val isAdminEmail = adminEmail != null && email == adminEmail
        val invited = one("select 1 from invites where email = ?", email) { true } ?: false
        if (!invited && !isAdminEmail) {
            throw ApiException(HttpStatusCode.Forbidden, "not_invited", "This Google account hasn't been invited. Ask the admin for an invite.")
        }
        val user = one(
            """
            insert into users (email, name, picture, role) values (?, ?, ?, ?)
            on conflict (email) do update set name = excluded.name, picture = excluded.picture,
                role = case when ? then 'admin' else users.role end
            returning *
            """,
            email, identity.name, identity.picture, if (isAdminEmail) User.ADMIN else User.USER, isAdminEmail,
        ) { it.toUser() }!!
        if (user.disabledAt != null) throw ApiException(HttpStatusCode.Forbidden, "account_disabled", "This account has been disabled.")
        update("update invites set used_at = ? where email = ? and used_at is null", now(), email)
        val session = one(
            "insert into sessions (user_id, device_type, device_name, persistent, created_at, last_used_at) values (?, ?, ?, ?, ?, ?) returning *",
            user.id, device.db, deviceName.take(100), persistent, now(), now(),
        ) { it.toSession() }!!
        storeToken(newToken, session.id)
        Issued(user, session, newToken)
    }

    /**
     * Exchanges a refresh token for a new one (rotation). A token that was already replaced
     * means it was copied: the device is signed out, unless it's within the grace period of a
     * concurrent refresh.
     */
    suspend fun refresh(token: String, newToken: String): Issued {
        // A reused token's revocation must be committed before the error goes back, so the
        // transaction returns the error instead of throwing it (a throw would roll it back).
        val outcome: Any = db.tx { refreshIn(token, newToken) }
        if (outcome is ApiException) throw outcome
        return outcome as Issued
    }

    private fun Tx.refreshIn(token: String, newToken: String): Any {
        data class Row(val sessionId: UUID, val expiresAt: Instant, val rotatedAt: Instant?)
        val row = one(
            "select session_id, expires_at, rotated_at from refresh_tokens where token_hash = ? for update",
            TokenService.hash(token),
        ) { Row(it.uuid("session_id")!!, it.instant("expires_at")!!, it.instant("rotated_at")) }
            ?: throw signedOut()
        val session = one("select * from sessions where id = ? and revoked_at is null for update", row.sessionId) { it.toSession() }
            ?: throw signedOut()
        val user = one("select * from users where id = ?", session.userId) { it.toUser() }!!
        if (user.disabledAt != null) throw signedOut()
        if (row.rotatedAt != null) {
            if (row.rotatedAt + TokenService.REUSE_GRACE > now()) {
                throw ApiException(HttpStatusCode.Conflict, "refresh_retry", "Another refresh just happened; retry with the new token.")
            }
            update("update sessions set revoked_at = ? where id = ?", now(), session.id)
            return ApiException(HttpStatusCode.Unauthorized, "token_reused", "This sign-in was used somewhere else, so this device was signed out. Sign in again.")
        }
        if (row.expiresAt <= now()) throw signedOut()
        update("update refresh_tokens set rotated_at = ? where token_hash = ?", now(), TokenService.hash(token))
        update("update sessions set last_used_at = ? where id = ?", now(), session.id)
        // Retired tokens are kept only as long as reuse detection needs them.
        update("delete from refresh_tokens where session_id = ? and rotated_at < ?", session.id, now() - TokenService.REFRESH_TTL)
        storeToken(newToken, session.id)
        return Issued(user, session.copy(lastUsedAt = now()), newToken)
    }

    private fun Tx.storeToken(token: String, sessionId: UUID) {
        update(
            "insert into refresh_tokens (token_hash, session_id, created_at, expires_at) values (?, ?, ?, ?)",
            TokenService.hash(token), sessionId, now(), now() + TokenService.REFRESH_TTL,
        )
    }

    private fun signedOut() = ApiException(HttpStatusCode.Unauthorized, "signed_out", "Signed out. Sign in again.")

    /** The caller behind an access token, if its session is still live and the user enabled. */
    suspend fun caller(userId: UUID, sessionId: UUID): Caller? = db.tx {
        one(
            """
            select u.* from sessions s join users u on u.id = s.user_id
            where s.id = ? and s.user_id = ? and s.revoked_at is null and u.disabled_at is null
            """,
            sessionId, userId,
        ) { Caller(it.toUser(), sessionId) }
    }

    /** The session a refresh token belongs to, for signing out with only the token. */
    suspend fun sessionOfToken(token: String): UUID? = db.tx {
        one("select session_id from refresh_tokens where token_hash = ?", TokenService.hash(token)) { it.uuid("session_id") }
    }

    // ---- Devices ---------------------------------------------------------------------------

    suspend fun sessions(userId: UUID): List<Session> = db.tx {
        query("select * from sessions where user_id = ? and revoked_at is null order by last_used_at desc", userId) { it.toSession() }
    }

    /** Signs out one device; false if it isn't one of [userId]'s live sessions. */
    suspend fun revokeSession(userId: UUID, sessionId: UUID): Boolean = db.tx {
        update("update sessions set revoked_at = ? where id = ? and user_id = ? and revoked_at is null", now(), sessionId, userId) > 0
    }

    suspend fun revokeAll(userId: UUID) = db.tx { revokeAllIn(userId) }

    private fun Tx.revokeAllIn(userId: UUID) = update("update sessions set revoked_at = ? where user_id = ? and revoked_at is null", now(), userId)

    // ---- Admin -----------------------------------------------------------------------------

    suspend fun users(): List<UserSummary> = db.tx {
        query(
            """
            select u.*, count(s.id) filter (where s.revoked_at is null) as devices, max(s.last_used_at) as last_seen
            from users u left join sessions s on s.user_id = u.id
            group by u.id order by u.created_at
            """,
        ) { UserSummary(it.toUser(), it.getInt("devices"), it.instant("last_seen")) }
    }

    suspend fun user(id: UUID): User? = db.tx { one("select * from users where id = ?", id) { it.toUser() } }

    /** Disables or enables an account; disabling signs it out everywhere at once. */
    suspend fun setDisabled(id: UUID, disabled: Boolean): User? = db.tx {
        val user = one("update users set disabled_at = ? where id = ? returning *", if (disabled) now() else null, id) { it.toUser() }
        if (user != null && disabled) revokeAllIn(id)
        user
    }

    suspend fun setRole(id: UUID, role: String): User? = db.tx {
        one("update users set role = ? where id = ? returning *", role, id) { it.toUser() }
    }

    /** Removes an account and its invite; everything of theirs goes with it (cascades). */
    suspend fun deleteUser(id: UUID): Boolean = db.tx {
        val email = one("delete from users where id = ? returning email", id) { it.getString("email") } ?: return@tx false
        update("delete from invites where email = ?", email)
        true
    }

    suspend fun invites(): List<Invite> = db.tx {
        query(
            "select i.*, u.email as by_email from invites i left join users u on u.id = i.invited_by order by i.created_at",
        ) { Invite(it.getString("email"), it.getString("by_email"), it.instant("created_at")!!, it.instant("used_at")) }
    }

    suspend fun invite(email: String, by: UUID): Invite = db.tx {
        val e = normalizeEmail(email)
        update("insert into invites (email, invited_by, created_at) values (?, ?, ?) on conflict (email) do nothing", e, by, now())
        one(
            "select i.*, u.email as by_email from invites i left join users u on u.id = i.invited_by where i.email = ?",
            e,
        ) { Invite(it.getString("email"), it.getString("by_email"), it.instant("created_at")!!, it.instant("used_at")) }!!
    }

    /** Removes an invite; a user who signed in with it is signed out everywhere and can't return. */
    suspend fun removeInvite(email: String): Boolean = db.tx {
        val e = email.trim().lowercase()
        val removed = update("delete from invites where email = ?", e) > 0
        one("select id from users where email = ?", e) { it.uuid("id") }?.let { revokeAllIn(it) }
        removed
    }

    companion object {
        private val EMAIL = Regex("""^[^@\s]+@[^@\s]+\.[^@\s]+$""")

        fun normalizeEmail(email: String): String {
            val e = email.trim().lowercase()
            if (!EMAIL.matches(e)) throw ApiException(HttpStatusCode.BadRequest, "invalid_email", "That isn't an email address.")
            return e
        }
    }
}

private fun ResultSet.toUser() = User(
    id = uuid("id")!!,
    email = getString("email"),
    name = getString("name"),
    picture = getString("picture"),
    role = getString("role"),
    createdAt = instant("created_at")!!,
    disabledAt = instant("disabled_at"),
)

private fun ResultSet.toSession() = Session(
    id = uuid("id")!!,
    userId = uuid("user_id")!!,
    deviceType = getString("device_type"),
    deviceName = getString("device_name"),
    persistent = getBoolean("persistent"),
    createdAt = instant("created_at")!!,
    lastUsedAt = instant("last_used_at")!!,
)
