package dev.revolutions.server

import dev.revolutions.core.BUILT_IN_CHANNELS
import dev.revolutions.core.TrickNamer
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatalogTest {
    private val atc = "UCaaaaaaaaaaaaaaaaaaaaaa"
    private val jake = "UCbbbbbbbbbbbbbbbbbbbbbb"

    private suspend fun TestEnv.add(t: TokenResponse, channel: String): HttpResponse = client.post("/channels") {
        auth(t); contentType(ContentType.Application.Json); setBody(AddChannelRequest(channel))
    }

    private suspend fun TestEnv.library(t: TokenResponse, since: String = "0", channel: String? = null, limit: Int? = null): LibraryPage =
        client.get("/library?since=$since" + (channel?.let { "&channel=$it" } ?: "") + (limit?.let { "&limit=$it" } ?: "")) { auth(t) }.ok().body()

    /** Fails with the body, so a test shows the server's error instead of a parse error. */
    private suspend fun HttpResponse.ok(): HttpResponse {
        assertEquals(HttpStatusCode.OK, status, bodyAsText())
        return this
    }

    private suspend fun TestEnv.unitsToday(purpose: QuotaPurpose) = ctx.quota.usedToday(purpose, null)

    // ---- Importing -----------------------------------------------------------------------

    @Test fun aNewChannelIsImportedByTheServerWithProgress() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 120)
        val user = signIn("friend@example.com")

        val r = add(user, "https://www.youtube.com/@atc")
        assertEquals(HttpStatusCode.Accepted, r.status)
        val added = r.body<AddChannelResponse>()
        assertEquals("queued", added.channel.importStatus)
        assertEquals("queued", added.import!!.status)

        assertEquals(1, ctx.catalog.importStep())
        val progress = client.get("/channels/$atc/import") { auth(user) }.ok().body<ImportDto>()
        assertEquals("running", progress.status)
        assertEquals(50, progress.done)
        assertEquals(120, progress.total)

        ctx.catalog.importAll()
        val done = client.get("/channels/$atc/import") { auth(user) }.ok().body<ImportDto>()
        assertEquals("done", done.status)
        assertEquals(120, done.done)
        val lib = library(user)
        assertEquals(120, lib.videos.size)
        assertEquals("ready", lib.channels.single().importStatus)
        assertEquals(120, lib.channels.single().videoCount)
        // 3 pages: a playlist call and a details call each.
        assertEquals(6, youtube.calls.count { it == "playlistItems" || it == "videos" })
    }

    @Test fun addingAChannelSomeoneAlreadyImportedIsInstant() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 10)
        val first = signIn("first@example.com")
        add(first, "@atc")
        ctx.catalog.importAll()
        youtube.calls.clear()

        val second = signIn("second@example.com")
        val r = add(second, "@ATC")
        assertEquals(HttpStatusCode.OK, r.status)
        assertNull(r.body<AddChannelResponse>().import)
        assertEquals(emptyList(), youtube.calls)
        assertEquals(10, library(second).videos.size)
    }

    @Test fun theServerRunsCoreOverEachVideo() = withServer {
        val c = youtube.channel(atc, "Average Throwers Club", "@atc")
        youtube.upload(atc, youtube.video("v1", atc, "ATC Tutorial - Spirit Bomb", description = "0:00 Intro\n1:23 Trapeze\n2:40 Double or Nothing"))
        youtube.upload(atc, youtube.video("v2", atc, "Weekly vlog #12"))
        youtube.upload(atc, youtube.video("v3", atc, "Live Q&A", wasLive = true, durationSec = 3600))
        c.info = c.info.copy(videoCount = 3)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()

        val videos = library(user).videos.associateBy { it.id }
        val bomb = videos.getValue("v1")
        assertEquals("tutorial", bomb.kind)
        assertEquals(TrickNamer.name("ATC Tutorial - Spirit Bomb", "Average Throwers Club")!!.key, bomb.trick!!.key)
        assertEquals("Spirit Bomb", bomb.trick!!.name)
        assertEquals(listOf("Intro", "Trapeze", "Double or Nothing"), bomb.chapters.map { it.label })
        assertEquals(83f, bomb.chapters[1].start)
        assertTrue(bomb.elements.any { it.element == "trapeze" && it.sec == 83f })
        assertEquals("other", videos.getValue("v2").kind)
        assertEquals("other", videos.getValue("v3").kind)
    }

    @Test fun privateAndUnembeddableVideosAreLeftOut() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc")
        youtube.upload(atc, youtube.video("ok", atc, "Trapeze Tutorial"))
        youtube.upload(atc, youtube.video("noembed", atc, "Hook Tutorial", embeddable = false))
        youtube.upload(atc, youtube.video("private", atc, "Private video", privacy = "private"))
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        assertEquals(listOf("ok"), library(user).videos.map { it.id })
    }

    @Test fun anInterruptedImportResumesWhereItStopped() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 120)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importStep()
        // The server restarts mid-import.
        ctx.catalog.requeueInterrupted()
        youtube.calls.clear()
        ctx.catalog.importAll()
        assertEquals(2, youtube.calls.count { it == "playlistItems" })
        assertEquals(120, library(user).videos.size)
    }

    @Test fun aChannelThatIsntOnYouTubeIs404() = withServer {
        val user = signIn("friend@example.com")
        assertEquals(HttpStatusCode.NotFound, add(user, "@nobody").status)
        assertEquals(HttpStatusCode.BadRequest, add(user, "just some words").status)
    }

    // ---- The library and its cursor ------------------------------------------------------

    @Test fun theLibraryOnlyHoldsTheCallersChannels() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        youtube.channel(jake, "Jacob Gross", "@g2jake", videos = 4)
        val a = signIn("a@example.com")
        val b = signIn("b@example.com")
        add(a, atc)
        add(b, jake)
        ctx.catalog.importAll()
        assertEquals(setOf(atc), library(a).videos.map { it.channelId }.toSet())
        assertEquals(setOf(jake), library(b).videos.map { it.channelId }.toSet())
        assertEquals(emptyList(), library(a, channel = jake).videos)
    }

    @Test fun theCursorReturnsOnlyWhatChanged() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 5)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val first = library(user)
        val again = library(user, first.cursor)
        assertEquals(emptyList(), again.videos)
        assertEquals(emptyList(), again.channels)
        assertEquals(first.cursor, again.cursor)

        youtube.upload(atc, youtube.video("new", atc, "Kwyjibo Tutorial"))
        clock.advance(Duration.ofHours(7))
        assertEquals(1, ctx.catalog.syncDue())
        val changes = library(user, first.cursor)
        assertEquals(listOf("new"), changes.videos.map { it.id })
        assertEquals(6, changes.channels.single().videoCount)
    }

    @Test fun bigLibrariesComeInPages() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 25)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val seen = mutableListOf<String>()
        var cursor = "0"
        var pages = 0
        do {
            val page = library(user, cursor, limit = 10)
            seen += page.videos.map { it.id }
            cursor = page.cursor
            pages++
        } while (page.more)
        assertEquals(3, pages)
        assertEquals(25, seen.toSet().size)
    }

    @Test fun aChannelAddedLaterIsFetchedWholeWithItsOwnQuery() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        youtube.channel(jake, "Jacob Gross", "@g2jake", videos = 4)
        val other = signIn("other@example.com")
        add(other, jake)
        ctx.catalog.importAll()
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val cursor = library(user).cursor
        // jake's rows are older than the cursor, so a channel-specific full fetch gets them.
        add(user, jake)
        assertEquals(emptyList(), library(user, cursor).videos)
        assertEquals(4, library(user, "0", channel = jake).videos.size)
    }

    @Test fun removingAChannelTakesItOutOfTheLibrary() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        assertEquals(HttpStatusCode.NoContent, client.delete("/me/channels/$atc") { auth(user) }.status)
        assertEquals(emptyList(), library(user).videos)
        assertEquals(emptyList(), client.get("/me/channels") { auth(user) }.body<List<ChannelDto>>())
    }

    // ---- New uploads ---------------------------------------------------------------------

    @Test fun theScheduledSyncStopsAtTheFirstKnownVideo() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 120)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        youtube.calls.clear()
        clock.advance(Duration.ofHours(7))
        assertEquals(0, ctx.catalog.syncDue())
        // One page, nothing new: no details call.
        assertEquals(listOf("playlistItems"), youtube.calls)
        // Not due again for 6 hours.
        youtube.calls.clear()
        ctx.catalog.syncDue()
        assertEquals(emptyList(), youtube.calls)
    }

    @Test fun channelsNobodyFollowsAreNotSynced() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        client.delete("/me/channels/$atc") { auth(user) }
        youtube.calls.clear()
        clock.advance(Duration.ofHours(7))
        ctx.catalog.syncDue()
        assertEquals(emptyList(), youtube.calls)
    }

    // ---- The 30-day rule (#45) -----------------------------------------------------------

    @Test fun staleRowsAreRefreshedAndChangesReachClients() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val cursor = library(user).cursor
        val renamed = youtube.channels[atc]!!.uploads[0]
        youtube.replace(renamed.copy(title = "Spirit Bomb Tutorial"))
        youtube.remove(youtube.channels[atc]!!.uploads[1].id)
        val gone = library(user).videos.map { it.id } - youtube.channels[atc]!!.uploads.map { it.id }.toSet()

        clock.advance(Duration.ofDays(24))
        assertEquals(RefreshResultCount(0, 0), ctx.catalog.refreshStale().count())
        clock.advance(Duration.ofDays(2))
        val r = ctx.catalog.refreshStale()
        assertEquals(1, r.deleted)
        assertEquals(3, r.refreshed) // the channel and its two remaining videos

        val changes = library(user, cursor)
        assertEquals(listOf(renamed.id), changes.videos.map { it.id })
        assertEquals("Spirit Bomb Tutorial", changes.videos.single().title)
        assertEquals("Spirit Bomb", changes.videos.single().trick!!.name)
        assertEquals(gone, changes.deleted.videos)
        assertTrue(unitsToday(QuotaPurpose.REFRESH) > 0)

        // Nothing is older than 25 days now.
        val admin = signIn(ADMIN_EMAIL)
        val health = client.get("/admin/catalog") { auth(admin) }.body<CatalogHealthDto>()
        assertEquals(0, health.olderThanRefresh)
        assertEquals(2, health.videos)
    }

    @Test fun aRefreshThatChangesNothingSendsNothing() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val cursor = library(user).cursor
        clock.advance(Duration.ofDays(26))
        ctx.catalog.refreshStale()
        val changes = library(user, cursor)
        assertEquals(emptyList(), changes.videos)
        assertEquals(emptyList(), changes.channels)
    }

    @Test fun videosThatTurnPrivateOrUnembeddableAreDeleted() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val (a, b) = youtube.channels[atc]!!.uploads
        youtube.replace(a.copy(privacyStatus = "private"))
        youtube.replace(b.copy(embeddable = false))
        clock.advance(Duration.ofDays(26))
        assertEquals(2, ctx.catalog.refreshStale().deleted)
        assertEquals(1, library(user).videos.size)
    }

    @Test fun aChannelThatsGoneIsDeletedWithATombstone() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val cursor = library(user).cursor
        youtube.channels.remove(atc)
        clock.advance(Duration.ofDays(26))
        ctx.catalog.refreshStale()
        assertEquals(listOf(atc), library(user, cursor).deleted.channels)
        assertEquals(emptyList(), library(user).videos)
    }

    @Test fun theHardStopDeletesWhatTheRefreshMissed() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val cursor = library(user).cursor
        youtube.failWith = QuotaExceeded("out of quota")
        clock.advance(Duration.ofDays(29))
        ctx.catalog.refreshStale()
        assertEquals(0, ctx.catalog.hardStop())
        clock.advance(Duration.ofDays(2))
        ctx.catalog.refreshStale()
        assertEquals(1, ctx.catalog.hardStop()) // the channel; its videos go with it
        assertEquals(listOf(atc), library(user, cursor).deleted.channels)
        assertEquals(0, ctx.db.tx { one("select count(*) from videos") { it.getInt(1) } })
    }

    // ---- When core changes ---------------------------------------------------------------

    @Test fun storedVideosAreProcessedAgainWhenCoreChanges() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc")
        youtube.upload(atc, youtube.video("v1", atc, "ATC Tutorial - Spirit Bomb"))
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val cursor = library(user).cursor
        // As if stored by an older version of core.
        ctx.db.tx { update("update videos set processing_version = 'old', kind = 'other', trick_name = null, content_hash = 'old'") }
        youtube.calls.clear()

        assertEquals(1, ctx.catalog.reprocessOutdated())
        assertEquals(emptyList(), youtube.calls)
        val changed = library(user, cursor).videos.single()
        assertEquals("tutorial", changed.kind)
        assertEquals("Spirit Bomb", changed.trick!!.name)
        assertEquals(0, ctx.catalog.reprocessOutdated())
    }

    // ---- Quota ---------------------------------------------------------------------------

    @Test fun searchCostsAHundredAndIsCappedPerUser() = withServer(quota = QuotaLimits(searchPerUser = 250)) {
        youtube.channel(atc, "Average Throwers Club", "@atc")
        val user = signIn("friend@example.com")
        val found = client.get("/channels/search?q=average%20throwers") { auth(user) }.body<List<FoundChannelDto>>()
        assertEquals(listOf(atc), found.map { it.id })
        assertFalse(found.single().inCatalog)
        assertEquals(101, ctx.quota.usedToday(QuotaPurpose.SEARCH, java.util.UUID.fromString(user.user.id)))

        // A handle costs 1, not 100.
        assertEquals(listOf(atc), client.get("/channels/search?q=@atc") { auth(user) }.body<List<FoundChannelDto>>().map { it.id })
        assertEquals(102, ctx.quota.usedToday(QuotaPurpose.SEARCH, java.util.UUID.fromString(user.user.id)))

        client.get("/channels/search?q=average%20throwers") { auth(user) }
        val r = client.get("/channels/search?q=average%20throwers") { auth(user) }
        assertEquals(HttpStatusCode.TooManyRequests, r.status)
        assertEquals("quota_exceeded", r.body<ApiError>().error)
    }

    @Test fun theDailyBudgetStopsRunawayUseButKeepsTheRefreshReserve() = withServer(quota = QuotaLimits(daily = 10, refreshReserve = 5)) {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 500)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        // Imports stop at daily - reserve.
        assertEquals(5, ctx.quota.usedToday())
        assertEquals("running", client.get("/channels/$atc/import") { auth(user) }.ok().body<ImportDto>().status)
        // The refresh may still use its reserve.
        ctx.quota.spend(QuotaPurpose.REFRESH, 5)
        assertEquals(10, ctx.quota.usedToday())

        // Tomorrow (Pacific) the import carries on.
        clock.advance(Duration.ofDays(1))
        ctx.catalog.importStep()
        assertTrue(client.get("/channels/$atc/import") { auth(user) }.ok().body<ImportDto>().done > 100)
    }

    @Test fun newImportsAreCappedPerUserPerDay() = withServer(quota = QuotaLimits(importsPerUser = 1)) {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 1)
        youtube.channel(jake, "Jacob Gross", "@g2jake", videos = 1)
        val user = signIn("friend@example.com")
        assertEquals(HttpStatusCode.Accepted, add(user, atc).status)
        val r = add(user, jake)
        assertEquals(HttpStatusCode.TooManyRequests, r.status)
        assertEquals("import_limit", r.body<ApiError>().error)
    }

    // ---- Built-ins, preview, admin -------------------------------------------------------

    @Test fun builtInChannelsAreImportedForEveryone() = withServer {
        BUILT_IN_CHANNELS.take(2).forEachIndexed { i, b -> youtube.channel("UC${"x".repeat(21)}$i", b.name, b.handle, videos = 2) }
        ctx.catalog.ensureBuiltIns()
        ctx.catalog.importAll()
        val user = signIn("friend@example.com")
        val builtIns = client.get("/channels/builtin") { auth(user) }.body<List<BuiltInDto>>()
        assertEquals(BUILT_IN_CHANNELS.size, builtIns.size)
        assertEquals(listOf("ready", "ready"), builtIns.mapNotNull { it.channel?.importStatus })

        // A new user adding one waits for nothing.
        youtube.calls.clear()
        assertEquals(HttpStatusCode.OK, add(user, BUILT_IN_CHANNELS[0].handle).status)
        assertEquals(emptyList(), youtube.calls)
        // Built-ins are kept fresh even when nobody follows them.
        clock.advance(Duration.ofHours(7))
        ctx.catalog.syncDue()
        assertEquals(2, youtube.calls.count { it == "playlistItems" })
    }

    @Test fun previewShowsTheNewestUploads() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 5)
        val user = signIn("friend@example.com")
        val preview = client.get("/channels/$atc/preview") { auth(user) }.body<List<UploadDto>>()
        assertEquals(3, preview.size)
        assertEquals(youtube.channels[atc]!!.uploads[0].id, preview[0].videoId)
    }

    @Test fun adminsSeeImportsAndQuota() = withServer {
        youtube.channel(atc, "Average Throwers Club", "@atc", videos = 3)
        val admin = signIn(ADMIN_EMAIL)
        val user = signIn("friend@example.com")
        add(user, atc)
        ctx.catalog.importAll()
        val imports = client.get("/admin/imports") { auth(admin) }.body<List<AdminImportDto>>()
        assertEquals("Average Throwers Club", imports.single().channelTitle)
        assertEquals("done", imports.single().status)
        val quota = client.get("/admin/quota") { auth(admin) }.body<QuotaDto>()
        assertTrue(quota.used >= 3)
        assertNotNull(quota.byPurpose["import"])
        assertEquals(HttpStatusCode.Forbidden, client.get("/admin/quota") { auth(user) }.status)
    }

    private data class RefreshResultCount(val refreshed: Int, val deleted: Int)
    private fun CatalogService.RefreshResult.count() = RefreshResultCount(refreshed, deleted)
}
