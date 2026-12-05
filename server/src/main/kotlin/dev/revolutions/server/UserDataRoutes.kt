package dev.revolutions.server

import dev.revolutions.server.UserStore.applyChanges
import dev.revolutions.server.UserStore.changesSince
import dev.revolutions.server.UserStore.clearHistory
import dev.revolutions.server.UserStore.export
import io.ktor.http.ContentDisposition
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing

/** Each user's own data, synced across their devices (#25). */
fun Application.userDataRoutes(ctx: AppContext) = routing {
    authenticate(ACCESS) {
        /**
         * The caller's rows changed since `since` (0 or absent: everything), oldest change first,
         * in pages. Deleted rows come as `deleted: true`; from 0 they're left out.
         */
        get("/me/sync") {
            val user = call.caller.user
            val since = call.request.queryParameters["since"]?.let {
                it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: throw ApiException(HttpStatusCode.BadRequest, "invalid_cursor", "since must be a cursor from an earlier sync.")
            } ?: 0L
            val limit = (call.request.queryParameters["limit"]?.toIntOrNull() ?: 1000).coerceIn(1, 5000)
            call.respond(ctx.db.tx { changesSince(user.id, since, limit) })
        }

        /** Stores what this device changed; per row, the newest updatedAt wins. */
        post("/me/sync") {
            val user = call.caller.user
            val changes = call.receive<SyncChanges>()
            call.respond(ctx.db.tx { applyChanges(user.id, changes, ctx.clock.instant()) })
        }

        /** Empties the history. Resume points stay. */
        delete("/me/history") {
            val user = call.caller.user
            ctx.db.tx { clearHistory(user.id, null, ctx.clock.instant()) }
            call.respond(HttpStatusCode.NoContent)
        }

        /** Takes one video out of the history. */
        delete("/me/history/{videoId}") {
            val user = call.caller.user
            val removed = ctx.db.tx { clearHistory(user.id, call.parameters["videoId"].orEmpty(), ctx.clock.instant()) }
            if (!removed) throw ApiException(HttpStatusCode.NotFound, "not_found")
            call.respond(HttpStatusCode.NoContent)
        }

        /** All of the caller's data as one JSON file. */
        get("/me/export") {
            val caller = call.caller
            val now = ctx.clock.instant()
            val devices = ctx.accounts.sessions(caller.user.id).map {
                DeviceDto(it.id.toString(), it.deviceType, it.deviceName, it.createdAt.toString(), it.lastUsedAt.toString(), it.id == caller.sessionId)
            }
            val data = ctx.db.tx { export(caller.user.id) }
            call.response.header(
                HttpHeaders.ContentDisposition,
                ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "revolutions-${now.toString().take(10)}.json").toString(),
            )
            call.respond(ExportDto(now.toString(), caller.user.dto(), devices, data))
        }

        /**
         * Deletes the caller's account and everything of theirs, and their invite: they'd need a
         * new one to come back. The email is typed again to confirm.
         */
        delete("/me") {
            val user = call.caller.user
            val confirm = call.receive<DeleteAccountRequest>().email
            if (confirm.trim().lowercase() != user.email) {
                throw ApiException(HttpStatusCode.BadRequest, "confirm_email", "Type your account's email to confirm.")
            }
            if (user.isAdmin && ctx.db.tx { one("select count(*) from users where role = 'admin' and disabled_at is null") { it.getInt(1) } } == 1) {
                throw ApiException(HttpStatusCode.BadRequest, "last_admin", "You're the only admin. Make someone else an admin first.")
            }
            ctx.accounts.deleteUser(user.id)
            call.clearRefreshCookie()
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
