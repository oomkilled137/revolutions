package dev.revolutions.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.revolutions.data.ContestGroup
import dev.revolutions.data.ContestIndex
import dev.revolutions.data.DivisionGroup
import dev.revolutions.data.Freestyle
import dev.revolutions.data.PlayerGroup
import dev.revolutions.data.BrowseContest
import dev.revolutions.data.BrowseDivision
import dev.revolutions.data.BrowseFreestyle
import dev.revolutions.data.BrowsePlayer
import dev.revolutions.data.Repository
import dev.revolutions.data.ServerApi
import dev.revolutions.data.VideoEntity
import dev.revolutions.data.VideoWithChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A page under the Contests tab (#68); MainActivity turns it into a route. */
sealed interface ContestRoute {
    data class Contest(val key: String) : ContestRoute
    data class ContestDivision(val contestKey: String, val divisionKey: String) : ContestRoute
    data class Division(val key: String) : ContestRoute
    data class Player(val key: String) : ContestRoute
}

private enum class ContestsView(val label: String) { Contests("Contests"), Divisions("Divisions"), Players("Players") }

private const val SEP = "  ·  "

private fun count(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "%,d $many".format(n)

/**
 * Contest freestyles from every channel, read from their titles: by contest and year, by
 * division, or by player. Laid out like the Tutorials tab: one search box and the views.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContestsTab(repo: Repository, refreshing: Boolean, onRefresh: () -> Unit, onOpen: (ContestRoute) -> Unit, onSources: () -> Unit) {
    // Client build: the server groups and pages the lists; the standalone app groups its own.
    repo.server?.let { return ServerContestsTab(repo, it.browse, refreshing, onRefresh, onOpen, onSources) }
    val index by repo.contestIndex.collectAsState()
    val status by repo.status.collectAsState()
    var view by rememberSaveable { mutableStateOf(ContestsView.Contests) }
    // Favorites has its own tab, so the list has no Favorites filter.
    val onlyFav = false
    var query by rememberSaveable { mutableStateOf("") }
    val contestList = rememberLazyListState()
    val divisionList = rememberLazyListState()
    val playerList = rememberLazyListState()
    LaunchedEffect(query) { contestList.scrollToItem(0); divisionList.scrollToItem(0); playerList.scrollToItem(0) }

    HideOnScroll {
    SearchAndViews(query, { query = it }) { modifier ->
        SingleChoiceSegmentedButtonRow(modifier) {
            ContestsView.entries.forEachIndexed { i, v ->
                SegmentedButton(view == v, { view = v }, SegmentedButtonDefaults.itemShape(i, ContestsView.entries.size)) {
                    Text(v.label, maxLines = 1)
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    }

    HomeRefreshBox(refreshing, onRefresh) {
        val idx = index ?: run { LoadingState("Loading contests…"); return@HomeRefreshBox }
        // Filtering thousands of players is quick, but not free on every recomposition.
        val contests = remember(idx, query, onlyFav, view) { if (view == ContestsView.Contests) idx.filterContests(query, onlyFav) else emptyList() }
        val divisions = remember(idx, query, onlyFav, view) { if (view == ContestsView.Divisions) idx.filterDivisions(query, onlyFav) else emptyList() }
        val players = remember(idx, query, onlyFav, view) { if (view == ContestsView.Players) idx.filterPlayers(query, onlyFav) else emptyList() }
        val empty = when (view) {
            ContestsView.Contests -> contests.isEmpty()
            ContestsView.Divisions -> divisions.isEmpty()
            ContestsView.Players -> players.isEmpty()
        }
        if (empty) {
            val what = when (view) { ContestsView.Contests -> "contest"; ContestsView.Divisions -> "division"; ContestsView.Players -> "player" }
            when {
                idx.contests.isEmpty() && status.running -> EmptyState("Importing videos. They'll appear here as they arrive.")
                idx.contests.isEmpty() -> EmptyState("No contest freestyles yet. Add a contest channel in Sources.") {
                    Button(onClick = onSources) { Text("Choose channels") }
                }
                query.isNotBlank() -> EmptyState("No $what matches \"$query\".")
                onlyFav -> EmptyState("No favorites yet. Tap a video's heart to add one.")
                else -> EmptyState("No ${what}s yet.")
            }
            return@HomeRefreshBox
        }
        when (view) {
            ContestsView.Contests -> LazyColumn(Modifier.fillMaxSize(), state = contestList, contentPadding = chromePadding()) {
                // Year headers on the plain list; a search lists best matches first instead.
                if (query.isBlank()) sections(contests, { it.yearLabel }, { it.key }) { c -> ContestRow(c) { onOpen(ContestRoute.Contest(c.key)) } }
                else items(contests, key = { it.key }) { c -> ContestRow(c) { onOpen(ContestRoute.Contest(c.key)) } }
            }
            ContestsView.Divisions -> LazyColumn(Modifier.fillMaxSize(), state = divisionList, contentPadding = chromePadding()) {
                if (query.isBlank()) sections(divisions, { it.group }, { it.key }) { d -> DivisionRow(d) { onOpen(ContestRoute.Division(d.key)) } }
                else items(divisions, key = { it.key }) { d -> DivisionRow(d) { onOpen(ContestRoute.Division(d.key)) } }
            }
            ContestsView.Players -> LazyColumn(Modifier.fillMaxSize(), state = playerList, contentPadding = chromePadding()) {
                sections(players, { it.letter }, { it.key }) { p -> PlayerRow(p) { onOpen(ContestRoute.Player(p.key)) } }
            }
        }
    }
}

/** Rows under a header wherever [section] changes; [rows] already in section order. */
private fun <T> LazyListScope.sections(rows: List<T>, section: (T) -> String, key: (T) -> String, row: @Composable (T) -> Unit) {
    var start = 0
    while (start < rows.size) {
        val name = section(rows[start])
        var end = start
        while (end < rows.size && section(rows[end]) == name) end++
        item(key = "section-$name", contentType = "section") { SectionHeader(name) }
        items(rows.subList(start, end), key = key, contentType = { "row" }) { row(it) }
        start = end
    }
}

@Composable
private fun ContestRow(c: ContestGroup, onClick: () -> Unit) = MediaRow(
    thumbnailUrl = c.thumbnailUrl,
    title = c.name,
    subtitle = count(c.videoCount, "video") + SEP + count(c.divisions.size, "division"),
    onClick = onClick,
)

@Composable
private fun DivisionRow(d: DivisionGroup, onClick: () -> Unit) = MediaRow(
    thumbnailUrl = d.thumbnailUrl,
    title = d.label,
    subtitle = count(d.videoCount, "video") + SEP + count(d.contests.size, "contest"),
    onClick = onClick,
)

@Composable
private fun PlayerRow(p: PlayerGroup, onClick: () -> Unit) = MediaRow(
    thumbnailUrl = p.thumbnailUrl,
    title = p.name,
    subtitle = listOfNotNull(count(p.freestyles.size, "freestyle"), p.yearRange).joinToString(SEP),
    onClick = onClick,
)

/** One freestyle: tap to watch, long-press for the same options as any video row. */
@Composable
private fun FreestyleRow(repo: Repository, f: Freestyle, subtitle: String?, onOpenVideo: (String) -> Unit, title: String = f.title) {
    val scope = rememberCoroutineScope()
    VideoRow(
        f.video,
        showTricksState = false,
        title = title,
        subtitle = subtitle,
        accentSubtitle = false,
        onOpen = { onOpenVideo(f.video.id) },
        onFavorite = { scope.launch { repo.toggleFavorite(f.video.id) } },
        onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(f.video.id, inTricks) } },
    )
}

/** A Contests page: a top bar with Back, then its list; "Not found" once loaded if it's gone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContestPage(
    title: String,
    supporting: String? = null,
    onBack: () -> Unit,
    /** The page's list, so the top bar only slides away when the list can scroll. */
    listState: LazyListState,
    content: @Composable (PaddingValues) -> Unit,
) {
    // The top bar slides away as the list scrolls down and comes back on any scroll up.
    val scrollBehavior = listScrollBehavior(listState)
    Scaffold(modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection), topBar = {
        TopAppBar(
            scrollBehavior = scrollBehavior,
            title = {
                Column {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    supporting?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }, content = content)
}

@Composable
private fun NotFound(text: String, pad: PaddingValues) = Box(Modifier.padding(pad)) { EmptyState(text) }

/** One contest in one year: its divisions under their play styles. */
@Composable
fun ContestScreen(repo: Repository, key: String, onOpen: (ContestRoute) -> Unit, onBack: () -> Unit) {
    repo.server?.let { return ServerContestScreen(it.browse, key, onOpen, onBack) }
    val index by repo.contestIndex.collectAsState()
    val contest = index?.contest(key)
    val pageList = rememberLazyListState()
    ContestPage(contest?.name ?: "", onBack = onBack, listState = pageList) { pad ->
        if (contest == null) { if (index != null) NotFound("This contest isn't in your library any more.", pad) else Box(Modifier.padding(pad)) { LoadingState() }; return@ContestPage }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            sections(contest.divisions, { ContestIndex.styleGroup(it.key) }, { it.key }) { d ->
                MediaRow(
                    thumbnailUrl = d.freestyles.first().video.thumbnailUrl,
                    title = d.label,
                    subtitle = listOf(count(d.size, "video"), d.roundNames).filter { it.isNotEmpty() }.joinToString(SEP),
                    onClick = { onOpen(ContestRoute.ContestDivision(contest.key, d.key)) },
                )
            }
        }
    }
}

/** One division at one contest: its rounds, Final first, each in place order. */
@Composable
fun ContestDivisionScreen(repo: Repository, contestKey: String, divisionKey: String, onOpenVideo: (String) -> Unit, onBack: () -> Unit) {
    repo.server?.let { return ServerContestDivisionScreen(repo, it.browse, contestKey, divisionKey, onOpenVideo, onBack) }
    val index by repo.contestIndex.collectAsState()
    val contest = index?.contest(contestKey)
    val division = contest?.division(divisionKey)
    val pageList = rememberLazyListState()
    ContestPage(division?.label ?: "", contest?.name, onBack, listState = pageList) { pad ->
        if (division == null) { if (index != null) NotFound("This division isn't in your library any more.", pad) else Box(Modifier.padding(pad)) { LoadingState() }; return@ContestPage }
        // No round header when the titles never say the round (the archive's).
        val headers = division.rounds.any { it.round != null }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            division.rounds.forEach { r ->
                if (headers) item(key = "round-${r.label}", contentType = "section") { SectionHeader(r.label) }
                items(r.freestyles, key = { it.video.id }, contentType = { "row" }) { f ->
                    FreestyleRow(repo, f, f.entry.place?.let(ContestIndex::ordinal), onOpenVideo)
                }
            }
        }
    }
}

/** One division across contests: the contests that had it, newest first. */
@Composable
fun DivisionScreen(repo: Repository, key: String, onOpen: (ContestRoute) -> Unit, onBack: () -> Unit) {
    repo.server?.let { return ServerDivisionScreen(it.browse, key, onOpen, onBack) }
    val index by repo.contestIndex.collectAsState()
    val division = index?.division(key)
    val pageList = rememberLazyListState()
    ContestPage(division?.label ?: "", onBack = onBack, listState = pageList) { pad ->
        if (division == null) { if (index != null) NotFound("This division isn't in your library any more.", pad) else Box(Modifier.padding(pad)) { LoadingState() }; return@ContestPage }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            items(division.contests, key = { it.contest.key }) { d ->
                MediaRow(
                    thumbnailUrl = d.freestyles.first().video.thumbnailUrl,
                    title = d.contest.name,
                    subtitle = count(d.size, "video"),
                    onClick = { onOpen(ContestRoute.ContestDivision(d.contest.key, d.key)) },
                )
            }
        }
    }
}

/** One player: their freestyles by year, newest first. */
@Composable
fun ContestantScreen(repo: Repository, key: String, onOpenVideo: (String) -> Unit, onBack: () -> Unit) {
    repo.server?.let { return ServerContestantScreen(repo, it.browse, key, onOpenVideo, onBack) }
    val index by repo.contestIndex.collectAsState()
    val player = index?.player(key)
    val pageList = rememberLazyListState()
    ContestPage(player?.name ?: "", onBack = onBack, listState = pageList) { pad ->
        if (player == null) { if (index != null) NotFound("This player isn't in your library any more.", pad) else Box(Modifier.padding(pad)) { LoadingState() }; return@ContestPage }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            sections(player.freestyles, { it.entry.year?.toString() ?: ContestIndex.YEAR_UNKNOWN }, { it.video.id }) { f ->
                // The page is the player's: which contest leads, their name underneath.
                FreestyleRow(repo, f, subtitle = f.title, onOpenVideo = onOpenVideo, title = playerLine(f).ifEmpty { f.video.title })
            }
        }
    }
}

/** "World YoYo Contest 2025  ·  1A Final  ·  22nd", leaving out what the title didn't say. */
private fun playerLine(f: Freestyle): String {
    val e = f.entry
    val contest = listOfNotNull(e.contest, e.year?.toString()).joinToString(" ")
    val stage = listOfNotNull(e.division, e.round).joinToString(" ").takeIf { it.isNotEmpty() }
    return listOfNotNull(contest, stage, e.place?.let(ContestIndex::ordinal)).joinToString(SEP)
}

// ---- Client build: the server groups and pages the Contests lists (/browse/…) --------------

/** A row for a freestyle the server listed: the library's row when the app has the video. */
private fun BrowseFreestyle.toFreestyle(local: Map<String, VideoEntity>): Freestyle? {
    val c = video.contest ?: return null
    val v = local[video.id] ?: VideoEntity(
        id = video.id, channelId = video.channelId, title = video.title, publishedAt = video.publishedAt.orEmpty(),
        thumbnailUrl = video.thumbnailUrl, kind = video.kind, durationSec = video.durationSec, wasLive = video.wasLive, aspect = video.aspect,
    )
    return Freestyle(VideoWithChannel(v, channelTitle), c.entry().let { e -> playerName?.let { e.copy(player = it) } ?: e })
}

/** [rows] as freestyles, kept up to date with the library (a heart tapped shows at once). */
@Composable
private fun rememberFreestyles(repo: Repository, rows: List<BrowseFreestyle>): List<Freestyle> {
    val ids = remember(rows) { rows.map { it.video.id } }
    val local by remember(ids) { repo.videosById(ids) }.collectAsState(initial = emptyMap())
    return remember(rows, local) { rows.mapNotNull { it.toFreestyle(local) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerContestsTab(repo: Repository, api: ServerApi, refreshing: Boolean, onRefresh: () -> Unit, onOpen: (ContestRoute) -> Unit, onSources: () -> Unit) {
    val status by repo.status.collectAsState()
    var view by rememberSaveable { mutableStateOf(ContestsView.Contests) }
    var query by rememberSaveable { mutableStateOf("") }
    // The search the list shows: the box once typing pauses (cleared at once).
    var searched by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(query) {
        if (query.isNotBlank()) delay(SEARCH_DELAY_MS)
        searched = query.trim()
    }
    HideOnScroll {
    SearchAndViews(query, { query = it }) { modifier ->
        SingleChoiceSegmentedButtonRow(modifier) {
            ContestsView.entries.forEachIndexed { i, v ->
                SegmentedButton(view == v, { view = v }, SegmentedButtonDefaults.itemShape(i, ContestsView.entries.size)) {
                    Text(v.label, maxLines = 1)
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    }

    val q = searched.ifEmpty { null }
    // The view the list was made for. The LazyColumn below must read this, not [view]: its
    // content runs again as soon as [view] changes, before this function composes the new
    // list, and casting the old view's rows to the new view's type crashed the app.
    val shownView = view
    // Each view and search is kept for the session, with where it was scrolled to.
    val entry: BrowseCache.Entry<*> = when (shownView) {
        ContestsView.Contests -> rememberCachedPaged("contests|$searched") { o, l -> api.contests(q, o, l) }
        ContestsView.Divisions -> rememberCachedPaged("divisions|$searched") { o, l -> api.divisions(q, o, l) }
        ContestsView.Players -> rememberCachedPaged("players|$searched") { o, l -> api.players(q, o, l) }
    }
    val list: PagedList<*> = entry.list
    val listState = entry.state
    LoadMoreNearEnd(listState, list)

    HomeRefreshBox(refreshing, { onRefresh(); list.reset() }) {
        if (list.items.isEmpty()) {
            val what = when (shownView) { ContestsView.Contests -> "contest"; ContestsView.Divisions -> "division"; ContestsView.Players -> "player" }
            when {
                list.first || list.error != null -> LoadErrorState(list.error, what) { list.more() }
                searched.isNotEmpty() -> EmptyState("No $what matches \"$searched\".")
                status.running -> EmptyState("Importing videos. They'll appear here as they arrive.")
                else -> EmptyState("No contest freestyles yet. Add a contest channel in Sources.") {
                    Button(onClick = onSources) { Text("Choose channels") }
                }
            }
            return@HomeRefreshBox
        }
        val searching = searched.isNotEmpty()
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = chromePadding()) {
            @Suppress("UNCHECKED_CAST")
            when (shownView) {
                // Year headers on the plain list; a search lists best matches first instead.
                ContestsView.Contests -> (list.items as List<BrowseContest>).let { rows ->
                    if (searching) items(rows, key = { it.key }) { c -> BrowseContestRow(c) { onOpen(ContestRoute.Contest(c.key)) } }
                    else sections(rows, { it.year?.toString() ?: ContestIndex.YEAR_UNKNOWN }, { it.key }) { c -> BrowseContestRow(c) { onOpen(ContestRoute.Contest(c.key)) } }
                }
                ContestsView.Divisions -> (list.items as List<BrowseDivision>).let { rows ->
                    val row: @Composable (BrowseDivision) -> Unit = { d ->
                        MediaRow(d.thumbnailUrl, d.label, count(d.videoCount, "video") + SEP + count(d.contestCount, "contest"), { onOpen(ContestRoute.Division(d.key)) })
                    }
                    if (searching) items(rows, key = { it.key }) { row(it) } else sections(rows, { it.group }, { it.key }) { row(it) }
                }
                ContestsView.Players -> sections(list.items as List<BrowsePlayer>, { it.letter }, { it.key }) { p ->
                    MediaRow(p.thumbnailUrl, p.name, listOfNotNull(count(p.videoCount, "freestyle"), p.yearRange).joinToString(SEP), { onOpen(ContestRoute.Player(p.key)) })
                }
            }
            pageFooter(list)
        }
    }
}

/** The end of a paged list: a spinner while the next page loads, or Try again if it failed. */
internal fun LazyListScope.pageFooter(list: PagedList<*>) {
    if (list.loading || list.error != null) item(key = "page-footer", contentType = "footer") {
        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            if (list.error != null) TextButton(onClick = { list.more() }) { Text("Couldn't load more. Try again") }
            else CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun BrowseContestRow(c: BrowseContest, onClick: () -> Unit) = MediaRow(
    thumbnailUrl = c.thumbnailUrl,
    title = c.name,
    subtitle = count(c.videoCount, "video") + SEP + count(c.divisionCount, "division"),
    onClick = onClick,
)

@Composable
private fun ServerContestScreen(api: ServerApi, key: String, onOpen: (ContestRoute) -> Unit, onBack: () -> Unit) {
    val page = rememberLoaded(key) { api.contest(key) }
    val contest = page.value
    val pageList = rememberLazyListState()
    ContestPage(contest?.contest?.name ?: "", onBack = onBack, listState = pageList) { pad ->
        if (contest == null) { Box(Modifier.padding(pad)) { LoadErrorState(page.error, "contest", page::retry) }; return@ContestPage }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            sections(contest.divisions, { it.group }, { it.key }) { d ->
                MediaRow(
                    thumbnailUrl = d.thumbnailUrl,
                    title = d.label,
                    subtitle = listOf(count(d.videoCount, "video"), d.rounds.joinToString(", ")).filter { it.isNotEmpty() }.joinToString(SEP),
                    onClick = { onOpen(ContestRoute.ContestDivision(contest.contest.key, d.key)) },
                )
            }
        }
    }
}

@Composable
private fun ServerContestDivisionScreen(repo: Repository, api: ServerApi, contestKey: String, divisionKey: String, onOpenVideo: (String) -> Unit, onBack: () -> Unit) {
    val page = rememberLoaded(contestKey, divisionKey) { api.contestDivision(contestKey, divisionKey) }
    val d = page.value
    val freestyles = rememberFreestyles(repo, remember(d) { d?.rounds?.flatMap { it.freestyles }.orEmpty() })
    val pageList = rememberLazyListState()
    ContestPage(d?.division?.label ?: "", d?.contest?.name, onBack, listState = pageList) { pad ->
        if (d == null) { Box(Modifier.padding(pad)) { LoadErrorState(page.error, "division", page::retry) }; return@ContestPage }
        val byId = freestyles.associateBy { it.video.id }
        // No round header when the titles never say the round (the archive's).
        val headers = d.rounds.any { it.round != null }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            d.rounds.forEach { r ->
                if (headers) item(key = "round-${r.round}", contentType = "section") { SectionHeader(r.round ?: ContestIndex.OTHER) }
                items(r.freestyles.mapNotNull { byId[it.video.id] }, key = { it.video.id }, contentType = { "row" }) { f ->
                    FreestyleRow(repo, f, f.entry.place?.let(ContestIndex::ordinal), onOpenVideo)
                }
            }
        }
    }
}

@Composable
private fun ServerDivisionScreen(api: ServerApi, key: String, onOpen: (ContestRoute) -> Unit, onBack: () -> Unit) {
    var division by remember(key) { mutableStateOf<BrowseDivision?>(null) }
    val list = rememberPaged(key) { o, l -> api.division(key, o, l).also { division = it.division }.contests }
    val listState = rememberLazyListState()
    LoadMoreNearEnd(listState, list)
    ContestPage(division?.label ?: "", onBack = onBack, listState = listState) { pad ->
        if (list.items.isEmpty()) { Box(Modifier.padding(pad)) { LoadErrorState(list.error, "division") { list.more() } }; return@ContestPage }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = listState) {
            items(list.items, key = { it.contestKey }) { c ->
                MediaRow(c.thumbnailUrl, c.name, count(c.videoCount, "video"), { onOpen(ContestRoute.ContestDivision(c.contestKey, key)) })
            }
            pageFooter(list)
        }
    }
}

@Composable
private fun ServerContestantScreen(repo: Repository, api: ServerApi, key: String, onOpenVideo: (String) -> Unit, onBack: () -> Unit) {
    var player by remember(key) { mutableStateOf<BrowsePlayer?>(null) }
    val list = rememberPaged(key) { o, l -> api.player(key, o, l).also { player = it.player }.freestyles }
    val listState = rememberLazyListState()
    LoadMoreNearEnd(listState, list)
    val freestyles = rememberFreestyles(repo, remember(list.items.size) { list.items.toList() })
    ContestPage(player?.name ?: "", onBack = onBack, listState = listState) { pad ->
        if (freestyles.isEmpty()) { Box(Modifier.padding(pad)) { LoadErrorState(list.error, "player") { list.more() } }; return@ContestPage }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = listState) {
            sections(freestyles, { it.entry.year?.toString() ?: ContestIndex.YEAR_UNKNOWN }, { it.video.id }) { f ->
                // The page is the player's: which contest leads, their name underneath.
                FreestyleRow(repo, f, subtitle = f.title, onOpenVideo = onOpenVideo, title = playerLine(f).ifEmpty { f.video.title })
            }
            pageFooter(list)
        }
    }
}
