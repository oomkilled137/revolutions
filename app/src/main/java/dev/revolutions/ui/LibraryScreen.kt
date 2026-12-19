package dev.revolutions.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.res.painterResource
import dev.revolutions.R
import kotlin.math.roundToInt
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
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

private enum class HomeTab(val label: String, val icon: ImageVector, val inMenu: Boolean = false) {
    Tricks("Tutorials", Icons.Default.School),
    Contests("Contests", Icons.Default.EmojiEvents),
    Channels("Channels", Icons.Default.Subscriptions),
    Favorites("Favorites", Icons.Default.Favorite),
    History("History", Icons.Default.History),
    // Not a tab: a gear by the title (at the foot of the rail, landscape).
    Settings("Settings", Icons.Default.Settings, inMenu = true),
}

private val barTabs = HomeTab.entries.filterNot { it.inMenu }

/**
 * The app's main screen. Its tabs are Tutorials (from every channel), Contests (contest
 * freestyles by contest, division and player), Channels (a grid of the library's channels; each
 * opens a page with just that channel's videos), Favorites and History. Settings is a gear by
 * the title.
 *
 * Portrait: a top bar with the app's icon and name and the gear, and a bottom bar of tabs. Landscape: no
 * top bar; the tabs spread down a rail, the gear at its foot. (Admin is in Settings.)
 *
 * Hide on scroll: the bars, and the tab's search and filters, sit over the list rather than
 * above it, and slide away while it scrolls down and back as soon as it scrolls up. The list is
 * padded by their height ([chromePadding]) and never resized, so it doesn't jump as they go.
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
    // Back from a menu page goes to the tab it was opened from.
    var lastBarTab by rememberSaveable { mutableStateOf(HomeTab.Tricks) }
    fun select(t: HomeTab) { if (!t.inMenu) lastBarTab = t; tab = t }
    BackHandler(enabled = tab.inMenu) { tab = lastBarTab }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val status by repo.status.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    val channels by repo.channelSummaries.collectAsState(initial = null)
    // Lists kept for the session start again when the channels change (or on signing out).
    val channelIds = channels?.map { it.channel.id }?.toSet()
    LaunchedEffect(channelIds) { channelIds?.let(BrowseCache::libraryIs) }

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
    LaunchedEffect(tutorial?.step) { if (tutorial?.step == TutorialStep.OpenVideo) select(HomeTab.Tricks) }

    // First launch: nothing is imported until channels are chosen, so go straight there once.
    var offeredSources by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(channels) {
        if (channels?.isEmpty() == true && !offeredSources) { offeredSources = true; onSources() }
    }

    val landscape = isLandscape()
    // Hide on scroll: a list that scrolls down by more than a few pixels slides the bars away;
    // any scroll up, or a pull down at the top, brings them back. Only what the list really
    // scrolled counts, so a drag on a list too short to scroll leaves the bars alone. Never
    // during the tour, which points at them.
    var barsHidden by remember { mutableStateOf(false) }
    val hideOnScroll = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y < -HIDE_SCROLL_PX) barsHidden = true
                else if (consumed.y > HIDE_SCROLL_PX || available.y > HIDE_SCROLL_PX) barsHidden = false
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(tab, landscape) { barsHidden = false }
    val showBars = !barsHidden || tutorial?.step != null
    val chrome = remember { HomeChrome() }
    LaunchedEffect(showBars) {
        animate(chrome.shown, if (showBars) 1f else 0f, animationSpec = tween(200)) { v, _ -> chrome.shown = v }
    }

    fun tabModifier(t: HomeTab) = when (t) {
        HomeTab.Channels -> Modifier.tutorialTarget(TutorialStep.ChannelsTab)
        else -> Modifier
    }

    @Composable
    fun SettingsButton() {
        val pick = { select(HomeTab.Settings) }
        val m = Modifier.tutorialTarget(TutorialStep.Settings)
        if (tab == HomeTab.Settings) FilledTonalIconButton(onClick = pick, modifier = m) { Icon(Icons.Default.Settings, "Settings") }
        else IconButton(onClick = pick, modifier = m) { Icon(Icons.Default.Settings, "Settings") }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack, Modifier.padding(bottom = with(LocalDensity.current) { chrome.bottomPx.toDp() })) },
        // The bars are drawn here over the content, so the content takes no insets from the
        // Scaffold. Landscape: the rail takes the start side's insets itself, the content the rest.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { _ ->
     Box(Modifier.fillMaxSize()) {
      Row(Modifier.fillMaxSize()) {
        if (landscape) NavigationRail(windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
            // The tabs spread evenly down the rail, the gear at its foot.
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                barTabs.forEach { t ->
                    NavigationRailItem(
                        modifier = tabModifier(t),
                        selected = tab == t,
                        onClick = { select(t) },
                        icon = { Icon(t.icon, null) },
                        label = { Text(t.label) },
                    )
                }
            }
            SettingsButton()
        }
        Box(
            Modifier.weight(1f).fillMaxHeight()
                .then(if (landscape) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)) else Modifier)
                .nestedScroll(hideOnScroll),
        ) {
            CompositionLocalProvider(LocalHomeChrome provides chrome) {
                val list = channels
                when {
                    tab == HomeTab.Favorites -> FavoritesTab(repo, onOpen)
                    tab == HomeTab.History -> HistoryTab(repo, onOpen)
                    tab == HomeTab.Settings -> SettingsTab(
                        settings,
                        // The tour runs on the Tricks tab.
                        onShowTutorial = {
                            select(HomeTab.Tricks)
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
            // The top bar (portrait) and the sync line, over the list; the tab's search and
            // filters (HideOnScroll) sit just below them and slide away together.
            Column(
                Modifier.zIndex(2f).fillMaxWidth()
                    .onSizeChanged { chrome.topPx = it.height }
                    .offset { IntOffset(0, -((chrome.topPx + chrome.headerPx) * (1 - chrome.shown)).roundToInt()) }
                    .background(MaterialTheme.colorScheme.surface),
            ) {
                if (!landscape) TopAppBar(
                    // The app's name rather than the tab's: the highlighted tab already says which.
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.ic_launcher_monochrome), null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                            Text("Revolutions")
                        }
                    },
                    actions = { SettingsButton() },
                )
                SyncStatusLine(status)
            }
        }
      }
      if (!landscape) {
          NavigationBar(
              Modifier.align(Alignment.BottomCenter)
                  .onSizeChanged { chrome.bottomPx = it.height }
                  .offset { IntOffset(0, (chrome.bottomPx * (1 - chrome.shown)).roundToInt()) },
          ) {
              barTabs.forEach { t ->
                  NavigationBarItem(
                      modifier = tabModifier(t),
                      selected = tab == t,
                      onClick = { select(t) },
                      icon = { Icon(t.icon, null) },
                      label = { Text(t.label, maxLines = 1, softWrap = false) },
                  )
              }
          }
          // The list scrolls under the status bar once the top bar is away: keep it clear.
          Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(MaterialTheme.colorScheme.surface))
      }
     }
    }
}

/**
 * Where the home screen's bars are, for hide on scroll: their heights in pixels, and how far
 * shown they are (1 shown, 0 away). Read in the layout phase, so sliding doesn't recompose.
 */
@Stable
class HomeChrome {
    /** The top bar and the sync line (0 in landscape, without a top bar, while not syncing). */
    var topPx by mutableIntStateOf(0)
    /** The tab's search and filters (HideOnScroll), 0 for a tab without. */
    var headerPx by mutableIntStateOf(0)
    var bottomPx by mutableIntStateOf(0)
    var shown by mutableFloatStateOf(1f)
    /** Which HideOnScroll owns [headerPx], so the one leaving doesn't zero the one arriving. */
    internal var headerOwner: Any? = null
}

val LocalHomeChrome = staticCompositionLocalOf<HomeChrome?> { null }

/** Room for the home screen's bars, search and filters over a list (none on other screens). */
@Composable
fun chromePadding(): PaddingValues {
    val c = LocalHomeChrome.current ?: return PaddingValues(0.dp)
    return with(LocalDensity.current) { PaddingValues(top = (c.topPx + c.headerPx).toDp(), bottom = c.bottomPx.toDp()) }
}

/** [chromePadding] plus [extra] all round (e.g. a grid's own padding). */
@Composable
fun chromePadding(extra: androidx.compose.ui.unit.Dp): PaddingValues {
    val c = chromePadding()
    return PaddingValues(start = extra, end = extra, top = c.calculateTopPadding() + extra, bottom = c.calculateBottomPadding() + extra)
}

/**
 * A home tab's search and filters: over the top of its list, just below the top bar, sliding
 * away with the bars. Elsewhere (no [LocalHomeChrome]) just a column.
 */
@Composable
fun HideOnScroll(content: @Composable ColumnScope.() -> Unit) {
    val c = LocalHomeChrome.current ?: return Column(content = content)
    val owner = remember { Any() }
    DisposableEffect(c) { onDispose { if (c.headerOwner === owner) { c.headerOwner = null; c.headerPx = 0 } } }
    Column(
        Modifier.zIndex(1f).fillMaxWidth()
            .onSizeChanged { c.headerOwner = owner; c.headerPx = it.height }
            .offset { IntOffset(0, (c.topPx - (c.topPx + c.headerPx) * (1 - c.shown)).roundToInt()) }
            .background(MaterialTheme.colorScheme.surface),
        content = content,
    )
}

/** Pull to refresh for a home tab, its spinner below the bars and search rather than under them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeRefreshBox(refreshing: Boolean, onRefresh: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val state = rememberPullToRefreshState()
    val top = chromePadding().calculateTopPadding()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(state = state, isRefreshing = refreshing, modifier = Modifier.align(Alignment.TopCenter).padding(top = top))
        },
        content = content,
    )
}

/** How far one scroll step must move before the bars hide or come back, so a jitter doesn't. */
private const val HIDE_SCROLL_PX = 4f

internal enum class TricksView(val label: String) { Videos("Videos"), ByTrick("Tricks"), Elements("Elements") }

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
    repo.server?.let { return ServerTricksTab(repo, it.browse, refreshing, onRefresh, onOpen, onOpenLoop, onOpenTrick, onOpenElement) }
    val scope = rememberCoroutineScope()
    val index by repo.trickIndex.collectAsState()
    val elements by repo.elementIndex.collectAsState()
    val hidden = LocalSettings.current?.appliedHidden.orEmpty()
    val recent by repo.recent.collectAsState(initial = emptyList())
    val status by repo.status.collectAsState()
    val channels by repo.channels.collectAsState(initial = emptyList())
    var view by rememberSaveable { mutableStateOf(TricksView.Videos) }
    // The tour's Elements step moves on once the view is showing, however it got there.
    val tour = LocalTutorial.current
    LaunchedEffect(view, tour?.step) { if (view == TricksView.Elements) tour?.complete(TutorialStep.ElementsView) }
    // Favorites has its own tab, so the list has no Favorites filter.
    val onlyFav = false
    var query by rememberSaveable { mutableStateOf("") }
    val videoList = rememberLazyListState()
    val trickList = rememberLazyListState()
    // The tour's video steps point at the first video, so it has to be there: a tour started
    // from Settings can find the library on Elements, filtered, or scrolled down.
    LaunchedEffect(tour?.step) {
        val step = tour?.step
        if (step == TutorialStep.OpenVideo) { view = TricksView.Videos; query = "" }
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

    HideOnScroll {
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
    if (HIDE_ELEMENTS_ENABLED) Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.screen),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HideElementsChip(Modifier.tutorialTarget(TutorialStep.HideElements))
    } else Spacer(Modifier.height(8.dp))
    }

    // Only on the plain view, so it doesn't get in the way of a search.
    val showRecent = query.isBlank() && !onlyFav && recent.isNotEmpty()
    val idx = index
    HomeRefreshBox(refreshing, onRefresh) {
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
                else -> LazyColumn(Modifier.fillMaxSize(), state = trickList, contentPadding = chromePadding()) {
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
                LazyColumn(Modifier.fillMaxSize(), state = videoList, contentPadding = chromePadding()) {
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
internal fun RecentRow(items: List<RecentItem>, onOpen: (String) -> Unit, onOpenLoop: (String, Long) -> Unit) {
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
