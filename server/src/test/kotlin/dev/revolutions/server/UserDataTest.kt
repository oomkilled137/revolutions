package dev.revolutions.server

import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.time.Duration
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserDataTest {
    private val v1 = "aaaaaaaaaa1"
    private val v2 = "bbbbbbbbbb2"
    private val atc = "UCaaaaaaaaaaaaaaaaaaaaaa"

    // ---- Helpers ---------------------------------------------------------------------------

    private suspend fun HttpResponse.ok(expected: HttpStatusCode = HttpStatusCode.OK): HttpResponse {
        assertEquals(expected, status, bodyAsText())
        return this
    }

    private suspend fun TestEnv.push(t: TokenResponse, changes: SyncChanges): SyncResult = client.post("/me/sync") {
        auth(t); contentType(ContentType.Application.Json); setBody(changes)
    }.ok().body()

    private suspend fun TestEnv.pull(t: TokenResponse, since: String = "0", limit: Int? = null): SyncPage =
        client.get("/me/sync?since=$since" + (limit?.let { "&limit=$it" } ?: "")) { auth(t) }.ok().body()

    /** Pulls every page from [since]; returns the merged changes and the final cursor. */
    private suspend fun TestEnv.pullAll(t: TokenResponse, since: String = "0", limit: Int? = null): Pair<SyncChanges, String> {
        var cursor = since
        var all = SyncChanges()
        do {
            val page = pull(t, cursor, limit)
            all = all.plus(page.changes)
            cursor = page.cursor
        } while (page.more)
        return all to cursor
    }

    private fun SyncChanges.plus(o: SyncChanges) = SyncChanges(
        channels + o.channels, videoStates + o.videoStates, loops + o.loops, history + o.history,
        aliases + o.aliases, hiddenElements + o.hiddenElements, settings + o.settings,
    )

    private fun TestEnv.at(minutesAgo: Long = 0): String = (clock.instant() - Duration.ofMinutes(minutesAgo)).toString()

    private fun TestEnv.loop(id: UUID = UUID.randomUUID(), label: String = "Kwyjibo", start: Float = 10f, end: Float? = 14f, updated: String = at(), deleted: Boolean = false) =
        SyncLoop(id.toString(), v1, label, start, end, "0.5", at(60), null, deleted, updated)

    /** Puts a channel in the catalog without YouTube. */
    private fun TestEnv.catalogChannel(id: String = atc) = ctx.db.txBlocking {
        update(
            "insert into channels (id, title, uploads_playlist_id, fetched_at, import_status, backfill_done) values (?, 'ATC', ?, now(), 'ready', true)",
            id, "UU" + id.drop(2),
        )
    }

    private fun TestEnv.count(table: String, userId: String): Int =
        ctx.db.txBlocking { one("select count(*) from $table where user_id = ?", UUID.fromString(userId)) { it.getInt(1) }!! }

    // ---- Converging ------------------------------------------------------------------------

    @Test fun twoDevicesConvergeIncludingOfflineEdits() = withServer {
        val phone = signIn("friend@example.com", device = "android")
        val laptop = signIn("friend@example.com", device = "web")
        val id = UUID.randomUUID()

        push(phone, SyncChanges(
            loops = listOf(loop(id, updated = at(30))),
            videoStates = listOf(SyncVideoState(v1, favorite = true, resumeSec = 12f, lastPlayedAt = at(30), updatedAt = at(30))),
            aliases = listOf(SyncAlias("1a:kwyjibo", "Kwijibo", updatedAt = at(30))),
        ))
        val (first, laptopCursor) = pullAll(laptop)
        assertEquals(listOf("Kwyjibo"), first.loops.map { it.label })
        assertTrue(first.videoStates.single().favorite)

        // Both edit while offline; the later edit of each row wins on both devices.
        val (_, phoneCursor) = pullAll(phone)
        push(laptop, SyncChanges(loops = listOf(loop(id, label = "Kwyjibo (slow)", updated = at(10)))))
        push(phone, SyncChanges(
            loops = listOf(loop(id, label = "Older rename", updated = at(20))),
            videoStates = listOf(SyncVideoState(v1, favorite = false, resumeSec = 40f, lastPlayedAt = at(5), updatedAt = at(5))),
        ))
        val (onPhone, _) = pullAll(phone, phoneCursor)
        val (onLaptop, _) = pullAll(laptop, laptopCursor)
        for (seen in listOf(onPhone, onLaptop)) {
            assertEquals("Kwyjibo (slow)", seen.loops.single().label)
            assertFalse(seen.videoStates.single().favorite)
            assertEquals(40f, seen.videoStates.single().resumeSec)
        }
    }

    @Test fun anOlderEditIsIgnored() = withServer {
        val user = signIn("friend@example.com")
        push(user, SyncChanges(settings = listOf(SyncSetting("frame_step", "5", at(1)))))
        val r = push(user, SyncChanges(settings = listOf(SyncSetting("frame_step", "30", at(2)))))
        assertEquals(0, r.applied)
        assertEquals(1, r.ignored)
        assertEquals("5", pull(user).changes.settings.single().value)
    }

    @Test fun uploadingTheSameChangesTwiceChangesNothing() = withServer {
        val user = signIn("friend@example.com")
        val changes = SyncChanges(loops = listOf(loop()), history = listOf(SyncPlay(UUID.randomUUID().toString(), v1, startedAt = at(3), secondsWatched = 30f, updatedAt = at(2))))
        assertEquals(2, push(user, changes).applied)
        val (_, cursor) = pullAll(user)
        assertEquals(2, push(user, changes).ignored)
        assertEquals(SyncChanges(), pull(user, cursor).changes)
    }

    @Test fun aClockAheadCantWinEveryMerge() = withServer {
        val user = signIn("friend@example.com")
        push(user, SyncChanges(settings = listOf(SyncSetting("theme", "Dark", "2100-01-01T00:00:00Z"))))
        assertEquals(clock.instant().toString(), pull(user).changes.settings.single().updatedAt)
        clock.advance(Duration.ofMinutes(1))
        assertEquals(1, push(user, SyncChanges(settings = listOf(SyncSetting("theme", "Light", at())))).applied)
    }

    // ---- Deletes ---------------------------------------------------------------------------

    @Test fun deletedLoopsDontComeBack() = withServer {
        val phone = signIn("friend@example.com", device = "android")
        val laptop = signIn("friend@example.com", device = "web")
        val id = UUID.randomUUID()
        push(phone, SyncChanges(loops = listOf(loop(id, updated = at(30)))))
        val (_, cursor) = pullAll(laptop)

        push(phone, SyncChanges(loops = listOf(loop(id, updated = at(20), deleted = true))))
        // The laptop, offline, renamed it after that, and later uploads the old loop too.
        val r = push(laptop, SyncChanges(loops = listOf(loop(id, label = "Renamed offline", updated = at(10)))))
        assertEquals(1, r.ignored)
        push(laptop, SyncChanges(loops = listOf(loop(id, updated = at(30)))))

        val seen = pull(laptop, cursor).changes.loops.single()
        assertTrue(seen.deleted)
        assertEquals(emptyList(), pull(signIn("friend@example.com", device = "web")).changes.loops, "a new device gets no tombstones")
    }

    @Test fun aDeleteWinsEvenIfItsOlder() = withServer {
        val user = signIn("friend@example.com")
        val id = UUID.randomUUID()
        push(user, SyncChanges(loops = listOf(loop(id, updated = at(5)))))
        val (_, cursor) = pullAll(user)
        assertEquals(1, push(user, SyncChanges(loops = listOf(loop(id, updated = at(50), deleted = true)))).applied)
        assertTrue(pull(user, cursor).changes.loops.single().deleted)
    }

    // ---- Paging ----------------------------------------------------------------------------

    @Test fun pagesReturnEveryChangeOnceInOrder() = withServer {
        val user = signIn("friend@example.com")
        push(user, SyncChanges(
            loops = (1..9).map { loop(label = "loop $it") },
            history = (1..8).map { SyncPlay(UUID.randomUUID().toString(), v1, startedAt = at(it.toLong()), updatedAt = at()) },
            hiddenElements = (1..7).map { SyncHiddenElement("element-$it", updatedAt = at()) },
        ))
        val pages = mutableListOf<SyncPage>()
        var cursor = "0"
        do {
            val page = pull(user, cursor, limit = 5)
            pages += page
            assertTrue(page.cursor.toLong() >= cursor.toLong())
            cursor = page.cursor
        } while (page.more)
        val all = pages.map { it.changes }.reduce { a, b -> a.plus(b) }
        assertEquals(9, all.loops.map { it.id }.distinct().size)
        assertEquals(9, all.loops.size)
        assertEquals(8, all.history.size)
        assertEquals(7, all.hiddenElements.size)
        assertTrue(pages.dropLast(1).all { it.changes.size == 5 })
        assertEquals(SyncChanges(), pull(user, cursor).changes)
    }

    @Test fun aBadCursorIs400() = withServer {
        val user = signIn("friend@example.com")
        assertEquals(HttpStatusCode.BadRequest, client.get("/me/sync?since=abc") { auth(user) }.status)
    }

    // ---- Isolation -------------------------------------------------------------------------

    @Test fun usersOnlyEverSeeAndChangeTheirOwnRows() = withServer {
        val alice = signIn("alice@example.com")
        val bob = signIn("bob@example.com")
        val id = UUID.randomUUID()
        val play = UUID.randomUUID()
        push(alice, SyncChanges(
            loops = listOf(loop(id, updated = at(30))),
            history = listOf(SyncPlay(play.toString(), v1, startedAt = at(40), updatedAt = at(30))),
            videoStates = listOf(SyncVideoState(v1, favorite = true, lastPlayedAt = at(30), updatedAt = at(30))),
        ))

        assertEquals(SyncChanges(), pull(bob).changes)
        val r = push(bob, SyncChanges(
            loops = listOf(loop(id, label = "Stolen", updated = at())),
            history = listOf(SyncPlay(play.toString(), v1, startedAt = at(40), deleted = true, updatedAt = at())),
        ))
        assertEquals(listOf("not_yours", "not_yours"), r.rejected.map { it.reason })
        client.delete("/me/history") { auth(bob) }.ok(HttpStatusCode.NoContent)
        assertEquals(HttpStatusCode.NotFound, client.delete("/me/history/$v1") { auth(bob) }.status)
        assertEquals(SyncChanges(), client.get("/me/export") { auth(bob) }.ok().body<ExportDto>().data)

        val mine = pull(alice).changes
        assertEquals("Kwyjibo", mine.loops.single().label)
        assertFalse(mine.history.single().deleted)
        assertTrue(mine.videoStates.single().lastPlayedAt != null)
    }

    @Test fun syncNeedsSignIn() = withServer {
        assertEquals(HttpStatusCode.Unauthorized, client.get("/me/sync").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/me/export").status)
    }

    // ---- Checks ----------------------------------------------------------------------------

    @Test fun badRowsAreRejectedAndTheRestStored() = withServer {
        val user = signIn("friend@example.com")
        val r = push(user, SyncChanges(
            loops = listOf(
                loop(label = "good"),
                loop(start = 20f, end = 10f),
                loop(label = "x".repeat(201)),
                loop().copy(id = "not-a-uuid"),
                loop().copy(videoId = "short"),
                loop().copy(updatedAt = "yesterday"),
            ),
            settings = listOf(SyncSetting("volume", "11", at()), SyncSetting("theme", "Neon", at())),
            videoStates = listOf(SyncVideoState(v2, userKind = "music", updatedAt = at())),
        ))
        assertEquals(1, r.applied)
        assertEquals(
            listOf("unknown_setting", "invalid_value", "invalid_range", "too_long", "invalid", "invalid_id", "invalid_time", "invalid_kind").sorted(),
            r.rejected.map { it.reason }.sorted(),
        )
        assertEquals(listOf("good"), pull(user).changes.loops.map { it.label })
    }

    @Test fun tooManyChangesAtOnceIs413() = withServer {
        val user = signIn("friend@example.com")
        val many = SyncChanges(hiddenElements = (0..UserStore.MAX_CHANGES).map { SyncHiddenElement("e$it", updatedAt = at()) })
        val r = client.post("/me/sync") { auth(user); contentType(ContentType.Application.Json); setBody(many) }
        assertEquals(HttpStatusCode.PayloadTooLarge, r.status)
    }

    // ---- Channels --------------------------------------------------------------------------

    @Test fun channelsSyncWithTheLibrary() = withServer {
        val user = signIn("friend@example.com")
        val r = push(user, SyncChanges(channels = listOf(SyncChannel(atc, updatedAt = at(10)))))
        assertEquals("not_in_catalog", r.rejected.single().reason)

        catalogChannel()
        assertEquals(1, push(user, SyncChanges(channels = listOf(SyncChannel(atc, updatedAt = at(10))))).applied)
        assertEquals(listOf(atc), client.get("/me/channels") { auth(user) }.ok().body<List<ChannelDto>>().map { it.id })

        val (_, cursor) = pullAll(user)
        push(user, SyncChanges(channels = listOf(SyncChannel(atc, deleted = true, updatedAt = at(5)))))
        assertEquals(emptyList(), client.get("/me/channels") { auth(user) }.ok().body<List<ChannelDto>>())
        assertTrue(pull(user, cursor).changes.channels.single().deleted)

        // Adding it again through the catalog route brings it back for every device.
        client.post("/channels") { auth(user); contentType(ContentType.Application.Json); setBody(AddChannelRequest(atc)) }.ok()
        assertFalse(pullAll(user, cursor).first.channels.last().deleted)
    }

    @Test fun removingAChannelReachesOtherDevices() = withServer {
        catalogChannel()
        val phone = signIn("friend@example.com", device = "android")
        val laptop = signIn("friend@example.com", device = "web")
        client.post("/channels") { auth(phone); contentType(ContentType.Application.Json); setBody(AddChannelRequest(atc)) }.ok()
        val (first, cursor) = pullAll(laptop)
        assertEquals(listOf(atc), first.channels.map { it.channelId })
        client.delete("/me/channels/$atc") { auth(phone) }.ok(HttpStatusCode.NoContent)
        assertTrue(pull(laptop, cursor).changes.channels.single().deleted)
    }

    // ---- History ---------------------------------------------------------------------------

    @Test fun clearingTheHistoryKeepsResumePoints() = withServer {
        val user = signIn("friend@example.com")
        push(user, SyncChanges(
            videoStates = listOf(
                SyncVideoState(v1, resumeSec = 33f, lastPlayedAt = at(10), updatedAt = at(10)),
                SyncVideoState(v2, resumeSec = 44f, lastPlayedAt = at(10), updatedAt = at(10)),
            ),
            history = listOf(
                SyncPlay(UUID.randomUUID().toString(), v1, startedAt = at(12), updatedAt = at(10)),
                SyncPlay(UUID.randomUUID().toString(), v2, startedAt = at(12), updatedAt = at(10)),
            ),
        ))
        client.delete("/me/history/$v1") { auth(user) }.ok(HttpStatusCode.NoContent)
        var seen = pull(user).changes
        assertEquals(listOf(v2), seen.history.map { it.videoId })
        assertNull(seen.videoStates.first { it.videoId == v1 }.lastPlayedAt)
        assertEquals(33f, seen.videoStates.first { it.videoId == v1 }.resumeSec)

        client.delete("/me/history") { auth(user) }.ok(HttpStatusCode.NoContent)
        seen = pull(user).changes
        assertEquals(emptyList(), seen.history)
        assertTrue(seen.videoStates.all { it.lastPlayedAt == null && it.resumeSec != null })
        // An offline device's older history doesn't bring it back.
        push(user, SyncChanges(videoStates = listOf(SyncVideoState(v2, resumeSec = 44f, lastPlayedAt = at(10), updatedAt = at(10)))))
        assertNull(pull(user).changes.videoStates.first { it.videoId == v2 }.lastPlayedAt)
    }

    @Test fun withHistoryOffNothingIsKept() = withServer {
        val user = signIn("friend@example.com")
        push(user, SyncChanges(history = listOf(SyncPlay(UUID.randomUUID().toString(), v1, startedAt = at(12), updatedAt = at(10)))))
        val r = push(user, SyncChanges(
            settings = listOf(SyncSetting("keep_history", "false", at())),
            history = listOf(SyncPlay(UUID.randomUUID().toString(), v2, startedAt = at(2), updatedAt = at(1))),
        ))
        assertEquals(1, r.ignored)
        assertEquals(emptyList(), pull(user).changes.history, "turning it off clears what was there")
    }

    // ---- Export and deletion ---------------------------------------------------------------

    @Test fun exportHoldsEverythingOfTheUsers() = withServer {
        catalogChannel()
        val user = signIn("friend@example.com")
        client.post("/channels") { auth(user); contentType(ContentType.Application.Json); setBody(AddChannelRequest(atc)) }.ok()
        push(user, SyncChanges(
            loops = listOf(loop(label = "kept"), loop(label = "gone", deleted = true)),
            aliases = listOf(SyncAlias("1a:x", "X", updatedAt = at())),
            settings = listOf(SyncSetting("theme", "Dark", at())),
        ))
        val r = client.get("/me/export") { auth(user) }.ok()
        assertTrue(r.headers[HttpHeaders.ContentDisposition]!!.contains("attachment"))
        val export = r.body<ExportDto>()
        assertEquals("friend@example.com", export.user.email)
        assertEquals(1, export.devices.size)
        assertEquals(listOf(atc), export.data.channels.map { it.channelId })
        assertEquals(listOf("kept"), export.data.loops.map { it.label })
        assertEquals(listOf("X"), export.data.aliases.map { it.name })
        assertEquals(listOf("Dark"), export.data.settings.map { it.value })
    }

    @Test fun deletingTheAccountRemovesEveryRow() = withServer {
        catalogChannel()
        val user = signIn("friend@example.com")
        client.post("/channels") { auth(user); contentType(ContentType.Application.Json); setBody(AddChannelRequest(atc)) }.ok()
        push(user, SyncChanges(
            loops = listOf(loop()),
            history = listOf(SyncPlay(UUID.randomUUID().toString(), v1, startedAt = at(2), updatedAt = at(1))),
            videoStates = listOf(SyncVideoState(v1, favorite = true, updatedAt = at())),
            aliases = listOf(SyncAlias("1a:x", "X", updatedAt = at())),
            hiddenElements = listOf(SyncHiddenElement("slack", updatedAt = at())),
            settings = listOf(SyncSetting("theme", "Dark", at())),
        ))

        val wrong = client.delete("/me") { auth(user); contentType(ContentType.Application.Json); setBody(DeleteAccountRequest("someone@example.com")) }
        assertEquals(HttpStatusCode.BadRequest, wrong.status)
        client.delete("/me") { auth(user); contentType(ContentType.Application.Json); setBody(DeleteAccountRequest(" Friend@Example.com ")) }.ok(HttpStatusCode.NoContent)

        for (table in listOf("user_channels", "user_video_state", "loops", "play_history", "user_trick_aliases", "user_hidden_elements", "user_settings", "sessions")) {
            assertEquals(0, count(table, user.user.id), table)
        }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/me/sync") { auth(user) }.status)
        assertEquals(HttpStatusCode.Forbidden, signInRaw("friend@example.com").status, "the invite went too")
        assertEquals(1, ctx.db.tx { one("select count(*) from channels") { it.getInt(1) } }, "the shared catalog stays")
    }

    @Test fun theOnlyAdminCantDeleteThemselves() = withServer {
        val admin = signIn(ADMIN_EMAIL)
        val r = client.delete("/me") { auth(admin); contentType(ContentType.Application.Json); setBody(DeleteAccountRequest(ADMIN_EMAIL)) }
        assertEquals(HttpStatusCode.BadRequest, r.status)
        assertTrue(r.bodyAsText().contains("last_admin"))
    }

    @Test fun loopsOfVideosTheCatalogDeletedStay() = withServer {
        val user = signIn("friend@example.com")
        // No catalog row for v1 at all: the loop is the user's and is kept ("video unavailable").
        push(user, SyncChanges(loops = listOf(loop())))
        assertEquals(1, pull(user).changes.loops.size)
    }
}
