package dev.revolutions.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.revolutions.core.TrickNamer
import dev.revolutions.data.Repository
import dev.revolutions.data.Search
import dev.revolutions.data.TrickGroup
import dev.revolutions.data.TrickIndex
import dev.revolutions.data.VideoWithChannel
import kotlinx.coroutines.launch

/** One trick in the Tricks view. */
@Composable
fun TrickRow(g: TrickGroup, onClick: () -> Unit) {
    val videos = if (g.videos.size == 1) "1 video" else "${g.videos.size} videos"
    val channels = if (g.channelCount > 1) "${g.channelCount} channels" else g.videos.first().channelTitle
    MediaRow(
        thumbnailUrl = g.videos.first().video.thumbnailUrl,
        title = g.name,
        subtitle = "$videos  ·  $channels",
        onClick = onClick,
    ) {
        if (g.style != TrickNamer.DEFAULT_STYLE) StyleBadge(g.style, Modifier.padding(end = 12.dp))
    }
}

@Composable
fun StyleBadge(style: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(style, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

/**
 * The tricks matching a search ([Search]): by trick name or by any of its videos' titles.
 * Tricks whose name has the words come first, then those found through a title.
 */
fun TrickIndex.filter(query: String, onlyFav: Boolean): List<TrickGroup> {
    val search = Search(query)
    val shown = groups.filter { g -> !onlyFav || g.videos.any { it.video.favorite } }
    if (search.isEmpty) return shown
    return shown.mapNotNull { g ->
        val rank = when {
            search.matches(g.name) -> search.rank(g.name)
            else -> g.videos.filter { search.matches(it.video.title) }.minOfOrNull { 3 + search.rank(it.video.title) }
        }
        rank?.let { g to it }
    }.sortedBy { it.second }.map { it.first }
}

/** Every video for one trick, across channels; or the videos not matched to any trick. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrickScreen(repo: Repository, trickKey: String, onOpen: (String) -> Unit, onOpenElement: (String) -> Unit, onBack: () -> Unit) {
    repo.server?.let { return ServerTrickScreen(repo, it.browse, trickKey, onOpen, onOpenElement, onBack) }
    val index by repo.trickIndex.collectAsState()
    val elements by repo.elementIndex.collectAsState()
    val scope = rememberCoroutineScope()
    // A rename changes the key; follow the trick to its new one.
    var key by rememberSaveable { mutableStateOf(trickKey) }
    val unmatched = key == TrickIndex.UNMATCHED_KEY
    val group = index?.group(key)
    var renaming by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf<VideoWithChannel?>(null) }
    val snack = remember { SnackbarHostState() }

    // The top bar slides away as the list scrolls down and comes back on any scroll up.
    val pageList = androidx.compose.foundation.lazy.rememberLazyListState()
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
        if (index == null) { Box(Modifier.padding(pad)) { LoadingState() }; return@Scaffold }
        val videos = if (unmatched) index?.unmatched.orEmpty() else group?.videos.orEmpty()
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            // The elements its videos name, most named first; each opens the tricks that use it.
            val els = group?.let { g -> elements?.of(g)?.map { it.first } }.orEmpty()
            if (els.isNotEmpty()) item(key = "elements") {
                ElementChips(els, onOpenElement, Modifier.padding(horizontal = Dimens.screen).padding(bottom = 4.dp))
            }
            if (unmatched) item {
                Text(
                    "Titles that don't clearly name one trick. Use “Change trick…” to file a video under one.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.screen, vertical = 8.dp),
                )
            }
            items(videos, key = { it.video.id }) { vc ->
                VideoRow(
                    vc.video,
                    showTricksState = false,
                    subtitle = vc.channelTitle,
                    accentSubtitle = false,
                    onOpen = { onOpen(vc.video.id) },
                    onFavorite = { scope.launch { repo.toggleFavorite(vc.video.id) } },
                    onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(vc.video.id, inTricks) } },
                    onChangeTrick = { changing = vc },
                )
            }
        }
    }

    val idx = index
    if (renaming && group != null && idx != null) {
        TrickNameDialog(
            title = "Rename or merge “${group.name}”",
            hint = "Pick an existing trick to merge into it.",
            initial = group.name,
            suggestions = idx.groups.filter { it.key != group.key && it.style == group.style }.map { it.name },
            onDismiss = { renaming = false },
            onSave = { name ->
                renaming = false
                scope.launch {
                    val oldKey = group.key
                    val merging = idx.groups.any { it.key == TrickNamer.Trick(group.style, name).key && it.key != oldKey }
                    val undo = repo.renameTrick(group, name)
                    key = TrickNamer.Trick(group.style, name).key
                    val msg = if (merging) "Merged into ${name.trim()}" else "Renamed"
                    if (snack.showSnackbar(msg, actionLabel = "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                        undo()
                        key = oldKey
                    }
                }
            },
        )
    }
    changing?.let { vc ->
        ChangeTrickDialog(repo, vc, idx, onDone = { changing = null })
    }
}

/** "Change trick…" for one video: pick or type a trick, or say it isn't one. */
@Composable
fun ChangeTrickDialog(
    repo: Repository, vc: VideoWithChannel, index: TrickIndex?, onDone: () -> Unit,
    /** Client build: its trick as the server lists it (there's no [index]). */
    current: String? = null,
) {
    val scope = rememberCoroutineScope()
    val style = TrickNamer.styleOf(vc.video.title)
    val api = repo.server?.browse
    TrickNameDialog(
        title = "Trick for this video",
        hint = vc.video.title,
        initial = current ?: index?.trickOf(vc.video.id)?.name.orEmpty(),
        suggestions = index?.groups?.filter { it.style == style }?.map { it.name }.orEmpty(),
        suggest = api?.let { trickSuggester(it, style) },
        onDismiss = onDone,
        onSave = { name -> onDone(); scope.launch { repo.setVideoTrick(vc.video.id, name) } },
        extraActions = {
            TextButton(onClick = { onDone(); scope.launch { repo.setVideoTrick(vc.video.id, "") } }) { Text("Not one trick") }
            if (vc.video.userTrick != null) {
                TextButton(onClick = { onDone(); scope.launch { repo.setVideoTrick(vc.video.id, null) } }) { Text("Automatic") }
            }
        },
    )
}

@Composable
internal fun TrickNameDialog(
    title: String,
    hint: String,
    initial: String,
    suggestions: List<String>,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    extraActions: @Composable RowScope.() -> Unit = {},
    /** Client build: asks the server for names matching what's typed, instead of [suggestions]. */
    suggest: (suspend (String) -> List<String>)? = null,
) {
    var text by remember { mutableStateOf(initial) }
    var found by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(text) {
        val q = text.trim()
        if (suggest == null || q.length < 2) { found = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(SEARCH_DELAY_MS)
        found = runCatching { suggest(q) }.getOrDefault(emptyList())
    }
    val matches = remember(text, suggestions, found) {
        val q = text.trim()
        if (q.length < 2) emptyList()
        else (if (suggest != null) found else suggestions.filter { it.contains(q, ignoreCase = true) })
            .filter { !it.equals(q, ignoreCase = true) }.distinct().take(5)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Trick") })
                matches.forEach { m ->
                    Text(m, modifier = Modifier.fillMaxWidth().clickable { text = m }.padding(vertical = 10.dp, horizontal = 4.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = extraActions)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
