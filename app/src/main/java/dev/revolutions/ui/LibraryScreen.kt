package dev.revolutions.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.revolutions.core.Classifier
import dev.revolutions.core.Elements
import dev.revolutions.data.RecentItem
import dev.revolutions.data.Repository
import dev.revolutions.data.Search
import dev.revolutions.data.SyncStatus
import dev.revolutions.data.TrickIndex
import dev.revolutions.data.VideoEntity
import dev.revolutions.data.VideoWithChannel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private enum class HomeTab(val label: String, val icon: ImageVector) {
    Tricks("Tricks", Icons.Default.School),
    Contests("Contests", Icons.Default.EmojiEvents),
    Channels("Channels", Icons.Default.Subscriptions),
    Favorites("Favorites", Icons.Default.Favorite),
    History("History", Icons.Default.History),
    Settings("Settings", Icons.Default.Settings),
}

/**
 * The app's main screen, its tabs the same as the web app's: Tricks (tutorials from every
 * channel), Contests (contest freestyles by contest, division and player), Channels (a grid of
 * the library's channels; each opens a page with just that channel's videos), Favorites,
 * History and Settings.
 *
 * Portrait: a top bar with the tab's name and a bottom bar of tabs, both sliding away while a
 * list scrolls down and back as soon as it scrolls up. Landscape: no top bar, and the tabs (with
 * Admin, for an admin) in a rail down the side, so the list gets the height.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    repo: Repository,
    onOpen: (String) -> Unit,
    onOpenLoop: (videoId: String, loopId: Long) -> Unit,
    onOpenTrick: (key: String) -> Unit,
    onOpenElement: (key: String) -> Unit,
    onOpenChannel: (channelId: String) -> Unit,
    onOpenContest: (ContestRoute) -> Unit,
    onSources: () -> Unit,
    settings: Settings,
    /** Client build only: the account section of Settings. */
    account: AccountSection?,
) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.Tricks) }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val status by repo.status.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    val channels by repo.channelSummaries.collectAsState(initial = null)

    fun refresh() {
        scope.launch {
            refreshing = true
            val msg = runCatching { repo.refreshNew() }.fold(
                onSuccess = { n -> if (n == 0) "Up to date" else "$n new video${if (n == 1) "" else "s"}" },
                onFailure = { it.message ?: "Refresh failed" },
            )
            refreshing = false
            // Picks up any channel whose first import was interrupted.
            if (repo.hasPendingImports()) repo.syncInBackground()
            snack.showSnackbar(msg)
        }
    }

    val tutorial = LocalTutorial.current
    LaunchedEffect(Unit) { tutorial?.onHomeShown() }
    LaunchedEffect(channels) { channels?.let { tutorial?.startIfNew(hasChannels = it.isNotEmpty()) } }
    LaunchedEffect(tab) { if (tab == HomeTab.Channels) tutorial?.complete(TutorialStep.ChannelsTab) }
    // The tutorial's library steps are on the Tricks tab (e.g. when replayed from Settings).
    LaunchedEffect(tutorial?.step) { if (tutorial?.step == TutorialStep.OpenVideo) tab = HomeTab.Tricks }

    // First launch: nothing is imported until channels are chosen, so go straight there once.
    var offeredSources by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(channels) {
        if (channels?.isEmpty() == true && !offeredSources) { offeredSources = true; onSources() }
    }

    val landscape = isLandscape()
    // Hide on scroll (portrait): a list scrolled down by more than a few pixels slides the bars
    // away; any scroll up brings them back. Never during the tour, which points at them.
    var barsHidden by remember { mutableStateOf(false) }
    val hideOnScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -HIDE_SCROLL_PX) barsHidden = true
                else if (available.y > HIDE_SCROLL_PX) barsHidden = false
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(tab, landscape) { barsHidden = false }
    val showBars = !barsHidden || tutorial?.step != null

    fun tabModifier(t: HomeTab) = when (t) {
        HomeTab.Channels -> Modifier.tutorialTarget(TutorialStep.ChannelsTab)
        HomeTab.Settings -> Modifier.tutorialTarget(TutorialStep.Settings)
        else -> Modifier
    }

    Scaffold(
        topBar = {
            if (!landscape) AnimatedVisibility(showBars, enter = expandVertically(), exit = shrinkVertically()) {
                TopAppBar(title = { Text(tab.label) })
            }
        },
        bottomBar = {
            if (!landscape) AnimatedVisibility(showBars, enter = expandVertically(expandFrom = Alignment.Top), exit = shrinkVertically(shrinkTowards = Alignment.Top)) {
                NavigationBar {
                    HomeTab.entries.forEach { t ->
                        NavigationBarItem(
                            modifier = tabModifier(t),
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label, maxLines = 1, softWrap = false) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) },
        // Landscape: the rail takes the start side's insets itself, the content the rest, so the
        // cutout or navigation bar on that side isn't padded twice.
        contentWindowInsets = if (landscape) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
    ) { pad ->
      Row(Modifier.padding(pad).fillMaxSize()) {
        if (landscape) NavigationRail(windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
            // Seven items are taller than a phone held sideways: the rail scrolls.
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                HomeTab.entries.forEach { t ->
                    NavigationRailItem(
                        modifier = tabModifier(t),
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, null) },
                        label = { Text(t.label) },
                    )
                }
                account?.onAdmin?.let { admin ->
                    NavigationRailItem(
                        selected = false,
                        onClick = admin,
                        icon = { Icon(Icons.Default.AdminPanelSettings, null) },
                        label = { Text("Admin") },
                    )
                }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxHeight()
                .then(if (landscape) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)) else Modifier)
                .nestedScroll(hideOnScroll),
        ) {
            SyncStatusLine(status)
            val list = channels
            when {
                tab == HomeTab.Favorites -> FavoritesTab(repo, onOpen)
                tab == HomeTab.History -> HistoryTab(repo, onOpen)
                tab == HomeTab.Settings -> SettingsTab(
                    settings,
                    // The tour runs on the Tricks tab.
                    onShowTutorial = {
                        tab = HomeTab.Tricks
                        tutorial?.requestReplay()
                        tutorial?.startIfNew(hasChannels = channels?.isNotEmpty() == true)
                    },
                    account,
                )
                list == null -> Unit
                list.isEmpty() -> EmptyState("Pick the channels you want to learn from.") {
                    Button(onClick = onSources) { Text("Choose channels") }
                }
                tab == HomeTab.Tricks -> TricksTab(repo, refreshing, ::refresh, onOpen, onOpenLoop, onOpenTrick, onOpenElement)
                tab == HomeTab.Contests -> ContestsTab(repo, refreshing, ::refresh, onOpenContest, onSources)
                else -> ChannelsTab(repo, list, refreshing, ::refresh, onOpenChannel, onSources)
            }
        }
      }
    }
}

/** How far one scroll step must move before the bars hide or come back, so a jitter doesn't. */
private const val HIDE_SCROLL_PX = 4f

private enum class TricksView(val label: String) { Videos("Videos"), ByTrick("Tricks"), Elements("Elements") }

/** Tutorials from every channel: as a list of videos, grouped by trick, or by element. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TricksTab(
    repo: Repository,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpen: (String) -> Unit,
    onOpenLoop: (String, Long) -> Unit,
    onOpenTrick: (String) -> Unit,
    onOpenElement: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val index by repo.trickIndex.collectAsState()
    val elements by repo.elementIndex.collectAsState()
    val hidden = LocalSettings.current?.hiddenElements.orEmpty()
    val recent by repo.recent.collectAsState(initial = emptyList())
    val status by repo.status.collectAsState()
    val channels by repo.channels.collectAsState(initial = emptyList())
    var view by rememberSaveable { mutableStateOf(TricksView.Videos) }
    // The tour's Elements step moves on once the view is showing, however it got there.
    val tour = LocalTutorial.current
    LaunchedEffect(view, tour?.step) { if (view == TricksView.Elements) tour?.complete(TutorialStep.ElementsView) }
    var onlyFav by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val videoList = rememberLazyListState()
    val trickList = rememberLazyListState()
    // The tour's video steps point at the first video, so it has to be there: a tour started
    // from Settings can find the library on Elements, filtered, or scrolled down.
    LaunchedEffect(tour?.step) {
        val step = tour?.step
        if (step == TutorialStep.OpenVideo) { view = TricksView.Videos; onlyFav = false; query = "" }
        if (step == TutorialStep.OpenVideo || step == TutorialStep.LongPress) videoList.scrollToItem(0)
    }
    var changingTrick by remember { mutableStateOf<VideoEntity?>(null) }
    val videos by remember(query, onlyFav) { repo.videos(null, query, onlyFav) }.collectAsState(initial = null)
    // A new search starts at the top: lists keep the first visible row in view as they change,
    // which would leave a better match (moved above it) scrolled out of sight.
    LaunchedEffect(query) { videoList.scrollToItem(0); trickList.scrollToItem(0) }
    // A search also looks outside Tricks, so a video the classifier left out (e.g. a contest
    // entry that's really one trick) can still be found by name.
    val others by remember(query, onlyFav) {
        if (query.isBlank()) flowOf(emptyList()) else repo.outOfTricks(query, onlyFav)
    }.collectAsState(initial = emptyList())

    changingTrick?.let { v ->
        val channelTitle = channels.firstOrNull { it.id == v.channelId }?.title.orEmpty()
        ChangeTrickDialog(repo, VideoWithChannel(v, channelTitle), index, onDone = { changingTrick = null })
    }

    SearchAndViews(query, { query = it }) { modifier ->
        SingleChoiceSegmentedButtonRow(modifier) {
            TricksView.entries.forEachIndexed { i, v ->
                SegmentedButton(
                    view == v, { view = v }, SegmentedButtonDefaults.itemShape(i, TricksView.entries.size),
                    modifier = if (v == TricksView.Elements) Modifier.tutorialTarget(TutorialStep.ElementsView) else Modifier,
                ) { Text(v.label, maxLines = 1) }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.screen),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FavoritesChip(onlyFav) { onlyFav = !onlyFav }
        HideElementsChip(Modifier.tutorialTarget(TutorialStep.HideElements))
    }

    // Only on the plain view, so it doesn't get in the way of a search.
    val showRecent = query.isBlank() && !onlyFav && recent.isNotEmpty()
    val idx = index
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
        val els = elements
        if (view == TricksView.Elements) {
            val search = Search(query)
            val summary = if (idx == null || els == null) emptyList()
                else els.summary(idx).filter { s ->
                    // Types and untyped elements; a search for "beefhook" finds Hook.
                    s.element.type == null && (search.isEmpty || (listOf(s.element) + Elements.descendants(s.element.key)).any { search.matches(it.name) })
                }
            if (idx == null || els == null) LoadingState()
            else if (summary.isEmpty()) EmptyState(
                if (!search.isEmpty) "No element matches \"$query\"."
                else "No elements found yet. They're picked out of titles and descriptions as channels import.",
            )
            else ElementList(summary, hidden, onOpenElement)
        } else if (view == TricksView.ByTrick) {
            val tricks = idx?.filter(query, onlyFav)?.filterNot { els?.hides(it, hidden) == true }
            when {
                tricks == null -> LoadingState()
                tricks.isEmpty() && query.isNotBlank() -> EmptyState("No trick matches \"$query\".")
                tricks.isEmpty() && onlyFav -> EmptyState("No favorites yet. Tap a video's heart to add one.")
                else -> LazyColumn(Modifier.fillMaxSize(), state = trickList) {
                    if (showRecent) item(key = "recent") { RecentRow(recent, onOpen, onOpenLoop) }
                    items(tricks.orEmpty(), key = { it.key }) { g -> TrickRow(g) { onOpenTrick(g.key) } }
                    if (idx != null && idx.unmatched.isNotEmpty() && query.isBlank() && !onlyFav) item(key = "unmatched") {
                        MediaRow(
                            thumbnailUrl = idx.unmatched.first().video.thumbnailUrl,
                            title = "Not matched to a trick",
                            subtitle = "${idx.unmatched.size} videos",
                            onClick = { onOpenTrick(TrickIndex.UNMATCHED_KEY) },
                        )
                    }
                }
            }
        } else {
            val list = videos?.filterNot { els?.hides(it.id, hidden) == true }
            val extra = others.filterNot { els?.hides(it.id, hidden) == true }
            if (list == null) {
                LoadingState()
            } else if (list.isEmpty() && extra.isEmpty()) {
                EmptyState(
                    when {
                        status.running -> "Importing videos. They'll appear here as they arrive."
                        query.isNotBlank() -> "Nothing matches \"$query\"."
                        onlyFav -> "No favorites yet. Tap a video's heart to add one."
                        hidden.isNotEmpty() && videos?.isNotEmpty() == true -> "Every video here includes a hidden element."
                        else -> "No tricks yet. Pull down to check for new videos."
                    },
                )
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = videoList) {
                    if (showRecent) item(key = "recent") { RecentRow(recent, onOpen, onOpenLoop) }
                    itemsIndexed(list.orEmpty(), key = { _, v -> v.id }) { i, v ->
                        VideoRow(
                            v,
                            // The tutorial points at the first video: tap it, and later long-press it.
                            modifier = if (i == 0) Modifier.tutorialTarget(TutorialStep.OpenVideo, whole = true).tutorialTarget(TutorialStep.LongPress, whole = true) else Modifier,
                            showTricksState = false,
                            onOpen = { onOpen(v.id) },
                            onFavorite = { scope.launch { repo.toggleFavorite(v.id) } },
                            onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(v.id, inTricks) } },
                            subtitle = idx?.trickOf(v.id)?.name,
                            onChangeTrick = { changingTrick = v },
                        )
                    }
                    if (extra.isNotEmpty()) {
                        item(key = "out-of-tricks") {
                            SectionHeader("Unclassified")
                            Text(
                                "Matches that weren't sorted into Tricks. Long-press one to add it.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = Dimens.screen).padding(bottom = 8.dp),
                            )
                        }
                        items(extra, key = { "other-${it.id}" }) { v ->
                            VideoRow(
                                v,
                                showTricksState = true,
                                onOpen = { onOpen(v.id) },
                                onFavorite = { scope.launch { repo.toggleFavorite(v.id) } },
                                onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(v.id, inTricks) } },
                                subtitle = channels.firstOrNull { it.id == v.channelId }?.title,
                                accentSubtitle = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A thin, non-blocking line under the top bar while syncing, or the last sync problem. */
@Composable
internal fun SyncStatusLine(status: SyncStatus) {
    if (!status.running && status.message == null) return
    Column(Modifier.fillMaxWidth()) {
        val progress = status.progress
        if (status.running) {
            if (progress != null) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        status.message?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = if (status.running) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Dimens.screen, vertical = 2.dp),
            )
        }
    }
}

/**
 * A video in a list. Tap to watch; long-press for its options (favorite, trick, Tricks).
 * The heart beside it adds or removes the favorite; the rest is behind a long-press.
 */
@Composable
internal fun VideoRow(
    v: VideoEntity,
    showTricksState: Boolean,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    onSetInTricks: (Boolean?) -> Unit,
    modifier: Modifier = Modifier,
    /** A second line: the trick in the library, the channel on a trick's page. */
    subtitle: String? = null,
    /** Colours the second line when it names the video's trick. */
    accentSubtitle: Boolean = true,
    onChangeTrick: (() -> Unit)? = null,
    /** The row's title; a contest freestyle shows its player instead of the video's title. */
    title: String = v.title,
) {
    var menu by remember { mutableStateOf(false) }
    val tutorial = LocalTutorial.current
    // The long-press step moves on once the menu closes (picked or dismissed), so the next step
    // doesn't appear under an open menu that would swallow the next tap.
    var menuWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(menu) {
        if (menu) menuWasOpen = true
        else if (menuWasOpen) { menuWasOpen = false; tutorial?.complete(TutorialStep.LongPress) }
    }
    // Videos outside Tricks are labelled, not dimmed, so they still look tappable: many are
    // tricks the classifier couldn't tell from the title (e.g. a contest entry).
    val unclassified = showTricksState && !v.inTricks
    Box(modifier) {
        MediaRow(
            thumbnailUrl = v.thumbnailUrl,
            title = title,
            subtitle = subtitle,
            accentSubtitle = accentSubtitle,
            note = if (unclassified) "Unclassified" else null,
            onClick = onOpen,
            onLongClick = { menu = true },
        ) {
            FavoriteButton(v.favorite, onFavorite)
        }
        DropdownMenu(menu, { menu = false }, offset = DpOffset(Dimens.screen, 0.dp)) {
            if (onChangeTrick != null && v.inTricks) {
                DropdownMenuItem(
                    text = { Text("Change trick…") },
                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                    onClick = { menu = false; onChangeTrick() },
                )
            }
            DropdownMenuItem(
                text = { Text(if (v.inTricks) "Remove from Tricks" else "Add to Tricks") },
                leadingIcon = { Icon(if (v.inTricks) Icons.Default.RemoveCircleOutline else Icons.Default.AddCircleOutline, null) },
                onClick = { menu = false; onSetInTricks(!v.inTricks) },
            )
            if (v.userKind != null) {
                val auto = if (v.kind == Classifier.TUTORIAL) "in Tricks" else "out of Tricks"
                DropdownMenuItem(
                    text = { Text("Reset (automatic: $auto)") },
                    leadingIcon = { Icon(Icons.Default.Restore, null) },
                    onClick = { menu = false; onSetInTricks(null) },
                )
            }
        }
    }
}

/** "Pick up where you left off": saved loops and partly watched videos that have loops. */
@Composable
private fun RecentRow(items: List<RecentItem>, onOpen: (String) -> Unit, onOpenLoop: (String, Long) -> Unit) {
    Column(Modifier.padding(bottom = 8.dp)) {
        SectionHeader("Pick up where you left off", Modifier.padding(top = 0.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = Dimens.screen), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = { it.key }) { item ->
                when (item) {
                    is RecentItem.Loop -> {
                        val l = item.row.loop
                        val rate = Speed.fromKey(l.lastRate)?.label
                        RecentCard(
                            thumbnailUrl = item.row.thumbnailUrl,
                            icon = Icons.Default.Loop,
                            headline = l.label,
                            detail = listOfNotNull("${fmt(l.startSec)}–${l.endSec?.let(::fmt) ?: "end"}", rate).joinToString("  ·  "),
                            videoTitle = item.row.videoTitle,
                            onClick = { onOpenLoop(l.videoId, l.id) },
                        )
                    }
                    is RecentItem.Continue -> {
                        val v = item.row
                        RecentCard(
                            thumbnailUrl = v.thumbnailUrl,
                            icon = Icons.Default.PlayArrow,
                            headline = "Continue at ${fmt(v.resumeSec)}",
                            detail = if (v.loopCount == 1) "1 saved loop" else "${v.loopCount} saved loops",
                            videoTitle = v.title,
                            onClick = { onOpen(v.id) },
                        )
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun RecentCard(
    thumbnailUrl: String?,
    icon: ImageVector,
    headline: String,
    detail: String,
    videoTitle: String,
    onClick: () -> Unit,
) {
    Card(onClick = onClick, modifier = Modifier.width(184.dp)) {
        AsyncImage(
            model = thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text(headline, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(videoTitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
