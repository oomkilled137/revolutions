package dev.revolutions.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.revolutions.core.Elements
import dev.revolutions.core.TrickNamer
import dev.revolutions.data.BrowseElement
import dev.revolutions.data.BrowseElementDetail
import dev.revolutions.data.BrowsePage
import dev.revolutions.data.BrowseTrick
import dev.revolutions.data.BrowseTrickDetail
import dev.revolutions.data.BrowseTutorial
import dev.revolutions.data.Repository
import dev.revolutions.data.Search
import dev.revolutions.data.ServerApi
import dev.revolutions.data.TrickIndex
import dev.revolutions.data.VideoEntity
import dev.revolutions.data.VideoWithChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

// Client build: the server groups the Tutorials tab by trick and element (with the user's
// renames and changes) and pages it (/browse/tutorials, /browse/tricks, /browse/elements…),
// instead of the app grouping every tutorial it holds.

/** A tutorial the server listed, as the library's row when the app has the video. */
private fun BrowseTutorial.entity(local: Map<String, VideoEntity>): VideoEntity = local[video.id] ?: VideoEntity(
    id = video.id, channelId = video.channelId, title = video.title, publishedAt = video.publishedAt.orEmpty(),
    thumbnailUrl = video.thumbnailUrl, kind = video.kind, durationSec = video.durationSec, wasLive = video.wasLive, aspect = video.aspect,
)

/** A listed tutorial with the library's row, kept up to date with it (a heart tapped shows at once). */
private class TutorialRow(val listed: BrowseTutorial, val video: VideoEntity) {
    /** Its trick: the user's change on this device first (before the server has it), else the server's. */
    val trickName: String? get() = when (val mine = video.userTrick) {
        null -> listed.trick?.name
        "" -> null
        else -> mine
    }
    val trickKey: String? get() = when (val mine = video.userTrick) {
        null -> listed.trick?.key
        "" -> null
        else -> TrickNamer.Trick(TrickNamer.styleOf(video.title), mine).key
    }
}

@Composable
private fun rememberTutorialRows(repo: Repository, rows: List<BrowseTutorial>): List<TutorialRow> {
    val listed = rows.toList()
    val ids = remember(listed) { listed.map { it.video.id } }
    val local by remember(ids) { repo.videosById(ids) }.collectAsState(initial = emptyMap())
    return remember(listed, local) { listed.map { TutorialRow(it, it.entity(local)) } }
}

/** Read [list] again in place once the server has a trick or Tutorials edit. */
@Composable
private fun RefreshOnEdits(repo: Repository, list: PagedList<*>) {
    val edits by repo.tutorialEdits.collectAsState()
    // Kept on the list, so one shown again from the session's cache catches up on edits made meanwhile.
    LaunchedEffect(edits, list) {
        if (list.editsSeen == -1) list.editsSeen = edits
        else if (edits != list.editsSeen) { list.editsSeen = edits; list.refresh() }
    }
}

@Composable
private fun BrowseTrickRow(t: BrowseTrick, onClick: () -> Unit) {
    val videos = count(t.videoCount, "video")
    val channels = if (t.channelCount > 1) "${t.channelCount} channels" else t.channelTitle.orEmpty()
    MediaRow(
        thumbnailUrl = t.thumbnailUrl,
        title = t.name,
        subtitle = listOf(videos, channels).filter { it.isNotEmpty() }.joinToString("  ·  "),
        onClick = onClick,
    ) {
        if (t.style != TrickNamer.DEFAULT_STYLE) StyleBadge(t.style, Modifier.padding(end = 12.dp))
    }
}

/** How long a rename waits for the server before showing the trick's new page anyway. */
private const val EDIT_WAIT_MS = 8_000L

private fun count(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"

/** Trick names from the server for a rename or "Change trick…" box, in [style]. */
internal fun trickSuggester(api: ServerApi, style: String): suspend (String) -> List<String> =
    { q -> api.tricks(q, style, 0, 8).items.map { it.name } }

@Composable
internal fun ServerTricksTab(
    repo: Repository,
    api: ServerApi,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpen: (String) -> Unit,
    onOpenLoop: (String, Long) -> Unit,
    onOpenTrick: (String) -> Unit,
    onOpenElement: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val recent by repo.recent.collectAsState(initial = emptyList())
    val status by repo.status.collectAsState()
    var view by rememberSaveable { mutableStateOf(TricksView.Videos) }
    val tour = LocalTutorial.current
    LaunchedEffect(view, tour?.step) { if (view == TricksView.Elements) tour?.complete(TutorialStep.ElementsView) }
    var query by rememberSaveable { mutableStateOf("") }
    // The search the lists show: the box once typing pauses (cleared at once).
    var searched by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(query) {
        if (query.isNotBlank()) delay(SEARCH_DELAY_MS)
        searched = query.trim()
    }
    // The tour's video steps point at the first video, so it has to be there.
    LaunchedEffect(tour?.step) {
        if (tour?.step == TutorialStep.OpenVideo) { view = TricksView.Videos; query = "" }
    }
    var changingTrick by remember { mutableStateOf<TutorialRow?>(null) }
    changingTrick?.let { r ->
        ChangeTrickDialog(repo, VideoWithChannel(r.video, r.listed.channelTitle), null, onDone = { changingTrick = null }, current = r.trickName)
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
        Spacer(Modifier.height(8.dp))
    }

    val q = searched.ifEmpty { null }
    val showRecent = searched.isEmpty() && recent.isNotEmpty()
    // The view the list was made for; the LazyColumn reads this, not [view] (see Contests).
    val shownView = view
    when (shownView) {
        TricksView.Videos -> {
            val entry = rememberCachedPaged("tutorials|$searched") { o, l -> api.tutorials(q, o, l) }
            val tutorials = entry.list
            val listState = entry.state
            // A search also looks outside Tutorials, after the tutorials that match.
            val others = rememberCachedPaged("others|$searched") { o, l -> if (q == null) BrowsePage() else api.otherVideos(q, o, l) }.list
            RefreshOnEdits(repo, tutorials)
            RefreshOnEdits(repo, others)
            LaunchedEffect(tour?.step, listState) {
                if (tour?.step == TutorialStep.OpenVideo || tour?.step == TutorialStep.LongPress) listState.scrollToItem(0)
            }
            LoadMoreNearEnd(listState, if (tutorials.hasMore) tutorials else others)
            // One just taken out of Tutorials leaves at once.
            val rows = rememberTutorialRows(repo, tutorials.items).filter { it.video.inTricks }
            val extra = rememberTutorialRows(repo, if (tutorials.hasMore) emptyList() else others.items)
            HomeRefreshBox(refreshing, { onRefresh(); tutorials.reset(); others.reset() }) {
                if (rows.isEmpty() && extra.isEmpty()) {
                    when {
                        tutorials.first || tutorials.error != null -> LoadErrorState(tutorials.error, "list") { tutorials.more() }
                        others.loading -> LoadingState()
                        q != null -> EmptyState("Nothing matches \"$searched\".")
                        status.running -> EmptyState("Importing videos. They'll appear here as they arrive.")
                        else -> EmptyState("No tricks yet. Pull down to check for new videos.")
                    }
                    return@HomeRefreshBox
                }
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = chromePadding()) {
                    if (showRecent) item(key = "recent") { RecentRow(recent, onOpen, onOpenLoop) }
                    itemsIndexed(rows, key = { _, r -> r.video.id }) { i, r ->
                        VideoRow(
                            r.video,
                            modifier = if (i == 0) Modifier.tutorialTarget(TutorialStep.OpenVideo, whole = true).tutorialTarget(TutorialStep.LongPress, whole = true) else Modifier,
                            showTricksState = false,
                            onOpen = { onOpen(r.video.id) },
                            onFavorite = { scope.launch { repo.toggleFavorite(r.video.id) } },
                            onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(r.video.id, inTricks) } },
                            subtitle = r.trickName,
                            onChangeTrick = { changingTrick = r },
                        )
                    }
                    if (tutorials.hasMore) pageFooter(tutorials)
                    else {
                        if (extra.isNotEmpty()) {
                            item(key = "out-of-tricks") {
                                SectionHeader("Unclassified")
                                Text(
                                    "Matches that weren't sorted into Tricks. Long-press one to add it.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = Dimens.screen).padding(bottom = 8.dp),
                                )
                            }
                            items(extra, key = { "other-${it.video.id}" }) { r ->
                                VideoRow(
                                    r.video,
                                    showTricksState = true,
                                    onOpen = { onOpen(r.video.id) },
                                    onFavorite = { scope.launch { repo.toggleFavorite(r.video.id) } },
                                    onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(r.video.id, inTricks) } },
                                    subtitle = r.listed.channelTitle,
                                    accentSubtitle = false,
                                )
                            }
                        }
                        pageFooter(others)
                    }
                }
            }
        }
        TricksView.ByTrick -> {
            val unmatchedState = remember(searched) { BrowseCache.keep("tricks-unmatched|$searched") { mutableStateOf(0 to (null as String?)) } }
            val unmatched = unmatchedState.value
            val entry = rememberCachedPaged("tricks|$searched") { o, l ->
                api.tricks(q, null, o, l).let { page ->
                    if (o == 0) unmatchedState.value = page.unmatchedCount to page.unmatchedThumbnailUrl
                    BrowsePage(page.items, page.more)
                }
            }
            val tricks = entry.list
            val listState = entry.state
            RefreshOnEdits(repo, tricks)
            LoadMoreNearEnd(listState, tricks)
            HomeRefreshBox(refreshing, { onRefresh(); tricks.reset() }) {
                if (tricks.items.isEmpty()) {
                    when {
                        tricks.first || tricks.error != null -> LoadErrorState(tricks.error, "list") { tricks.more() }
                        q != null -> EmptyState("No trick matches \"$searched\".")
                        else -> EmptyState("No tricks yet. Pull down to check for new videos.")
                    }
                    return@HomeRefreshBox
                }
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = chromePadding()) {
                    if (showRecent) item(key = "recent") { RecentRow(recent, onOpen, onOpenLoop) }
                    items(tricks.items.toList(), key = { it.key }) { t -> BrowseTrickRow(t) { onOpenTrick(t.key) } }
                    if (tricks.hasMore) pageFooter(tricks)
                    else if (unmatched.first > 0 && q == null) item(key = "unmatched") {
                        MediaRow(
                            thumbnailUrl = unmatched.second,
                            title = "Not matched to a trick",
                            subtitle = count(unmatched.first, "video"),
                            onClick = { onOpenTrick(TrickIndex.UNMATCHED_KEY) },
                        )
                    }
                }
            }
        }
        TricksView.Elements -> {
            val edits by repo.tutorialEdits.collectAsState()
            val loaded = rememberCachedLoaded("elements|$edits") { api.elements(false) }
            val search = Search(searched)
            val rows = loaded.value?.mapNotNull { s -> Elements.get(s.key)?.let { it to s } }?.filter { (e, _) ->
                // Types and untyped elements; a search for "beefhook" finds Hook.
                e.type == null && (search.isEmpty || (listOf(e) + Elements.descendants(e.key)).any { search.matches(it.name) })
            }
            HomeRefreshBox(refreshing, { onRefresh(); loaded.retry() }) {
                when {
                    rows == null -> LoadErrorState(loaded.error, "list") { loaded.retry() }
                    rows.isEmpty() -> EmptyState(
                        if (!search.isEmpty) "No element matches \"$searched\"."
                        else "No elements found yet. They're picked out of titles and descriptions as channels import.",
                    )
                    else -> ServerElementList(rows, onOpenElement)
                }
            }
        }
    }
}

@Composable
private fun ServerElementList(rows: List<Pair<Elements.Element, BrowseElement>>, onOpen: (String) -> Unit) {
    // The tour points at the first type (Triangle), to open it.
    val firstType = rows.firstOrNull { Elements.members(it.first.key).isNotEmpty() }?.first?.key
    val tour = LocalTutorial.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
        Elements.Kind.entries.forEach { kind ->
            val ofKind = rows.filter { it.first.kind == kind }
            if (ofKind.isEmpty()) return@forEach
            item(key = "kind-${kind.name}") { SectionHeader(kind.plural) }
            items(ofKind, key = { it.first.key }) { (e, s) ->
                MediaRow(
                    thumbnailUrl = s.thumbnailUrl,
                    title = e.name,
                    subtitle = s.counts,
                    onClick = {
                        if (Elements.members(e.key).isNotEmpty()) tour?.complete(TutorialStep.OpenElementType)
                        onOpen(e.key)
                    },
                    modifier = if (e.key == firstType) Modifier.tutorialTarget(TutorialStep.OpenElementType, whole = true) else Modifier,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServerTrickScreen(repo: Repository, api: ServerApi, trickKey: String, onOpen: (String) -> Unit, onOpenElement: (String) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    // A rename changes the key; follow the trick to its new one.
    var key by rememberSaveable { mutableStateOf(trickKey) }
    val unmatched = key == TrickIndex.UNMATCHED_KEY
    var detail by remember(key) { mutableStateOf<BrowseTrickDetail?>(null) }
    val videos = rememberPaged(key) { o, l -> api.trick(key, o, l).also { if (o == 0) detail = it }.videos }
    RefreshOnEdits(repo, videos)
    val group = detail?.trick
    var renaming by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf<TutorialRow?>(null) }
    val snack = remember { SnackbarHostState() }
    val pageList = rememberLazyListState()
    // Waits (a few seconds at most) for the server to have the edits made before or in [edit].
    var pushedAt by remember { mutableIntStateOf(repo.tutorialEdits.value) }
    suspend fun serverHas(edit: suspend () -> Unit) {
        edit()
        withTimeoutOrNull(EDIT_WAIT_MS) { repo.tutorialEdits.first { it > pushedAt } }
        pushedAt = repo.tutorialEdits.value
    }
    LoadMoreNearEnd(pageList, videos)
    // One just moved to another trick, or out of Tutorials, leaves at once.
    val rows = rememberTutorialRows(repo, videos.items).filter { it.video.inTricks && (if (unmatched) it.trickKey == null else it.trickKey == key) }

    val scrollBehavior = listScrollBehavior(pageList)
    Scaffold(modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection), snackbarHost = { SnackbarHost(snack) }, topBar = {
        TopAppBar(
            scrollBehavior = scrollBehavior,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (unmatched) "Not matched to a trick" else group?.name ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    group?.style?.takeIf { it != TrickNamer.DEFAULT_STYLE }?.let { Spacer(Modifier.width(8.dp)); StyleBadge(it) }
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                if (group != null) IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, "Rename or merge") }
            },
        )
    }) { pad ->
        if (videos.items.isEmpty()) {
            Box(Modifier.padding(pad)) {
                if (videos.first || videos.error != null) LoadErrorState(videos.error, "trick") { videos.more() }
                else EmptyState("No videos left in this trick.")
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            // The elements its videos name, most named first; each opens the tricks that use it.
            val els = detail?.elements.orEmpty()
            if (els.isNotEmpty()) item(key = "elements") {
                ElementChips(els, onOpenElement, Modifier.padding(horizontal = Dimens.screen).padding(bottom = 4.dp))
            }
            if (unmatched) item(key = "about") {
                Text(
                    "Titles that don't clearly name one trick. Use “Change trick…” to file a video under one.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.screen, vertical = 8.dp),
                )
            }
            items(rows, key = { it.video.id }) { r ->
                VideoRow(
                    r.video,
                    showTricksState = false,
                    subtitle = r.listed.channelTitle,
                    accentSubtitle = false,
                    onOpen = { onOpen(r.video.id) },
                    onFavorite = { scope.launch { repo.toggleFavorite(r.video.id) } },
                    onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(r.video.id, inTricks) } },
                    onChangeTrick = { changing = r },
                )
            }
            pageFooter(videos)
        }
    }

    val d = detail
    if (renaming && group != null && d != null) {
        TrickNameDialog(
            title = "Rename or merge “${group.name}”",
            hint = "Pick an existing trick to merge into it.",
            initial = group.name,
            suggestions = emptyList(),
            suggest = { text -> trickSuggester(api, group.style)(text).filter { !it.equals(group.name, ignoreCase = true) } },
            onDismiss = { renaming = false },
            onSave = { name ->
                renaming = false
                scope.launch {
                    val oldKey = group.key
                    val newKey = TrickNamer.Trick(group.style, name).key
                    val merging = newKey != oldKey && runCatching { api.trick(newKey, 0, 1) }.isSuccess
                    val undo = repo.renameTrick(repo.trickGroupOf(group.key, group.name, group.style, d.videoIds), name).let { u -> suspend { serverHas { u() } } }
                    // The new key's page is there once the server has the rename.
                    serverHas { }
                    key = newKey
                    val msg = if (merging) "Merged into ${name.trim()}" else "Renamed"
                    if (snack.showSnackbar(msg, actionLabel = "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                        undo()
                        key = oldKey
                    }
                }
            },
        )
    }
    changing?.let { r ->
        ChangeTrickDialog(repo, VideoWithChannel(r.video, r.listed.channelTitle), null, onDone = { changing = null }, current = r.trickName)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServerElementScreen(
    repo: Repository, api: ServerApi, key: String, page: ElementPage,
    onOpenElement: (String, ElementPage) -> Unit, onOpenTrick: (String) -> Unit, onOpen: (String) -> Unit, onBack: () -> Unit,
) {
    val element = Elements.get(key)
    val name = element?.name ?: key
    val lower = name.lowercase()
    val edits by repo.tutorialEdits.collectAsState()
    val overviewWanted = page == ElementPage.Default && Elements.members(key).isNotEmpty()
    // A type's overview: its elements' counts, and "All" and "Other" above and below them.
    val all = rememberLoaded(edits, overviewWanted) { if (overviewWanted) api.elements(false).associateBy { it.key } else emptyMap() }
    val exact = rememberLoaded(edits, overviewWanted) { if (overviewWanted) api.elements(true).associateBy { it.key } else emptyMap() }
    var detail by remember(key, page) { mutableStateOf<BrowseElementDetail?>(null) }
    val tricks = rememberPaged(key, page, overviewWanted) { o, l ->
        if (overviewWanted) BrowsePage() else api.element(key, page == ElementPage.Other, o, l).also { if (o == 0) detail = it }.tricks
    }
    RefreshOnEdits(repo, tricks)
    val tour = LocalTutorial.current
    LaunchedEffect(overviewWanted) { if (overviewWanted) tour?.complete(TutorialStep.OpenElementType) }
    val pageList = rememberLazyListState()
    LoadMoreNearEnd(pageList, tricks)
    val scrollBehavior = listScrollBehavior(pageList)
    Scaffold(modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection), topBar = {
        TopAppBar(
            scrollBehavior = scrollBehavior,
            title = {
                Text(when (page) {
                    ElementPage.All -> "All $lower tricks"
                    ElementPage.Other -> "Other $lower tricks"
                    ElementPage.Default -> name
                })
            },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.tutorialTarget(TutorialStep.ElementBack)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                }
            },
        )
    }) { pad ->
        if (overviewWanted) {
            val counts = all.value
            if (counts == null) { Box(Modifier.padding(pad)) { LoadErrorState(all.error, "element") { all.retry() } }; return@Scaffold }
            // A member that's a type itself (Tower in Picture) counts everything under it.
            val members = Elements.members(key).mapNotNull { m -> counts[m.key]?.let { m to it } }
                .sortedByDescending { it.second.trickCount + it.second.otherVideoCount }
            LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
                counts[key]?.let { s ->
                    item(key = "all") {
                        ListItem(
                            headlineContent = { Text("All $lower tricks") },
                            supportingContent = { Text(s.counts) },
                            modifier = Modifier.tutorialTarget(TutorialStep.ElementType).clickable { onOpenElement(key, ElementPage.All) },
                        )
                        HorizontalDivider()
                    }
                }
                items(members, key = { it.first.key }) { (m, s) ->
                    MediaRow(thumbnailUrl = s.thumbnailUrl, title = m.name, subtitle = s.counts, onClick = { onOpenElement(m.key, ElementPage.Default) })
                }
                exact.value?.get(key)?.let { s ->
                    item(key = "other") {
                        HorizontalDivider()
                        ListItem(
                            headlineContent = { Text("Other $lower tricks") },
                            supportingContent = { Text("Named only as $name  ·  ${s.counts}") },
                            modifier = Modifier.clickable { onOpenElement(key, ElementPage.Other) },
                        )
                    }
                }
            }
            return@Scaffold
        }
        val d = detail
        if (tricks.items.isEmpty() && d?.videos.isNullOrEmpty()) {
            Box(Modifier.padding(pad)) {
                when {
                    tricks.error == LoadError.Missing -> EmptyState("No tutorials name $name yet.")
                    tricks.first || tricks.error != null -> LoadErrorState(tricks.error, "element") { tricks.more() }
                    else -> EmptyState("No tutorials name $name yet.")
                }
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            items(tricks.items.toList(), key = { it.key }) { t -> BrowseTrickRow(t) { onOpenTrick(t.key) } }
            if (tricks.hasMore) pageFooter(tricks)
            else looseVideos(d?.videos.orEmpty(), onOpen)
        }
    }
}

private fun LazyListScope.looseVideos(videos: List<BrowseTutorial>, onOpen: (String) -> Unit) {
    if (videos.isEmpty()) return
    item(key = "loose") { SectionHeader("Not matched to a trick") }
    items(videos, key = { it.video.id }) { v ->
        MediaRow(v.video.thumbnailUrl, v.video.title, v.channelTitle, onClick = { onOpen(v.video.id) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServerChannelScreen(repo: Repository, api: ServerApi, channelId: String, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val channels by repo.channels.collectAsState(initial = null)
    val channel = channels?.firstOrNull { it.id == channelId }
    // The channel was removed (from Sources): nothing left to show.
    LaunchedEffect(channels) { if (channels != null && channel == null) onBack() }
    var query by rememberSaveable { mutableStateOf("") }
    var searched by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(query) {
        if (query.isNotBlank()) delay(SEARCH_DELAY_MS)
        searched = query.trim()
    }
    var onlyFav by rememberSaveable { mutableStateOf(false) }
    var onlyTutorials by rememberSaveable { mutableStateOf(false) }
    var changing by remember { mutableStateOf<TutorialRow?>(null) }
    val q = searched.ifEmpty { null }
    // The server pages the channel newest first, each tutorial with its trick as the user has it.
    val entry = rememberCachedPaged("channel|$channelId|$searched|$onlyFav|$onlyTutorials") { o, l -> api.channel(channelId, q, onlyTutorials, onlyFav, o, l) }
    val videos = entry.list
    val list = entry.state
    RefreshOnEdits(repo, videos)
    LoadMoreNearEnd(list, videos)
    // A heart or a Tutorials change made here shows at once.
    val rows = rememberTutorialRows(repo, videos.items).filter { (!onlyTutorials || it.video.inTricks) && (!onlyFav || it.video.favorite) }
    val title = channel?.title.orEmpty()

    changing?.let { r -> ChangeTrickDialog(repo, VideoWithChannel(r.video, title), null, onDone = { changing = null }, current = r.trickName) }

    val scrollBehavior = listScrollBehavior(list)
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (channel != null) {
                            ChannelAvatar(channel.thumbnailUrl, title, 32.dp)
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            SearchField(query, { query = it }, "Search $title", Modifier.padding(horizontal = Dimens.screen, vertical = 8.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Dimens.screen),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FavoritesChip(onlyFav) { onlyFav = !onlyFav }
                FilterChip(onlyTutorials, { onlyTutorials = !onlyTutorials }, label = { Text("Tutorials only") })
            }
            Spacer(Modifier.height(8.dp))
            if (rows.isEmpty()) {
                when {
                    videos.first || videos.error != null -> LoadErrorState(videos.error, "channel") { videos.more() }
                    q != null -> EmptyState("Nothing matches \"$searched\".")
                    onlyFav -> EmptyState("No favorites from this channel yet.")
                    onlyTutorials -> EmptyState("No tutorials from this channel yet.")
                    else -> EmptyState("No videos from this channel yet.")
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = list) {
                    items(rows, key = { it.video.id }) { r ->
                        VideoRow(
                            r.video,
                            showTricksState = true,
                            onOpen = { onOpen(r.video.id) },
                            onFavorite = { scope.launch { repo.toggleFavorite(r.video.id) } },
                            onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(r.video.id, inTricks) } },
                            subtitle = if (r.video.inTricks) r.trickName else null,
                            onChangeTrick = { changing = r },
                        )
                    }
                    pageFooter(videos)
                }
            }
        }
    }
}
