package dev.revolutions.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import dev.revolutions.data.Repository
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
 * division, or by player. Laid out like the Tricks tab: one search box, the views, Favorites.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContestsTab(repo: Repository, refreshing: Boolean, onRefresh: () -> Unit, onOpen: (ContestRoute) -> Unit, onSources: () -> Unit) {
    val index by repo.contestIndex.collectAsState()
    val status by repo.status.collectAsState()
    var view by rememberSaveable { mutableStateOf(ContestsView.Contests) }
    var onlyFav by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val contestList = rememberLazyListState()
    val divisionList = rememberLazyListState()
    val playerList = rememberLazyListState()
    LaunchedEffect(query) { contestList.scrollToItem(0); divisionList.scrollToItem(0); playerList.scrollToItem(0) }

    SearchAndViews(query, { query = it }) { modifier ->
        SingleChoiceSegmentedButtonRow(modifier) {
            ContestsView.entries.forEachIndexed { i, v ->
                SegmentedButton(view == v, { view = v }, SegmentedButtonDefaults.itemShape(i, ContestsView.entries.size)) {
                    Text(v.label, maxLines = 1)
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.screen), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FavoritesChip(onlyFav) { onlyFav = !onlyFav }
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
        val idx = index ?: run { LoadingState("Loading contests…"); return@PullToRefreshBox }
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
            return@PullToRefreshBox
        }
        when (view) {
            ContestsView.Contests -> LazyColumn(Modifier.fillMaxSize(), state = contestList) {
                // Year headers on the plain list; a search lists best matches first instead.
                if (query.isBlank()) sections(contests, { it.yearLabel }, { it.key }) { c -> ContestRow(c) { onOpen(ContestRoute.Contest(c.key)) } }
                else items(contests, key = { it.key }) { c -> ContestRow(c) { onOpen(ContestRoute.Contest(c.key)) } }
            }
            ContestsView.Divisions -> LazyColumn(Modifier.fillMaxSize(), state = divisionList) {
                if (query.isBlank()) sections(divisions, { it.group }, { it.key }) { d -> DivisionRow(d) { onOpen(ContestRoute.Division(d.key)) } }
                else items(divisions, key = { it.key }) { d -> DivisionRow(d) { onOpen(ContestRoute.Division(d.key)) } }
            }
            ContestsView.Players -> LazyColumn(Modifier.fillMaxSize(), state = playerList) {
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
private fun ContestPage(title: String, supporting: String? = null, onBack: () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    // The top bar slides away as the list scrolls down and comes back on any scroll up.
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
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
    val index by repo.contestIndex.collectAsState()
    val contest = index?.contest(key)
    ContestPage(contest?.name ?: "", onBack = onBack) { pad ->
        if (contest == null) { if (index != null) NotFound("This contest isn't in your library any more.", pad) else Box(Modifier.padding(pad)) { LoadingState() }; return@ContestPage }
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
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
    val index by repo.contestIndex.collectAsState()
    val contest = index?.contest(contestKey)
    val division = contest?.division(divisionKey)
    ContestPage(division?.label ?: "", contest?.name, onBack) { pad ->
        if (division == null) { if (index != null) NotFound("This division isn't in your library any more.", pad) else Box(Modifier.padding(pad)) { LoadingState() }; return@ContestPage }
        // No round header when the titles never say the round (the archive's).
        val headers = division.rounds.any { it.round != null }
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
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
    val index by repo.contestIndex.collectAsState()
    val division = index?.division(key)
    ContestPage(division?.label ?: "", onBack = onBack) { pad ->
        if (division == null) { if (index != null) NotFound("This division isn't in your library any more.", pad) else Box(Modifier.padding(pad)) { LoadingState() }; return@ContestPage }
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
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
    val index by repo.contestIndex.collectAsState()
    val player = index?.player(key)
    ContestPage(player?.name ?: "", onBack = onBack) { pad ->
        if (player == null) { if (index != null) NotFound("This player isn't in your library any more.", pad) else Box(Modifier.padding(pad)) { LoadingState() }; return@ContestPage }
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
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
