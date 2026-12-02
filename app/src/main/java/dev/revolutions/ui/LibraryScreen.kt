package dev.revolutions.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.revolutions.data.Classifier
import dev.revolutions.data.RecentItem
import dev.revolutions.data.Repository
import dev.revolutions.data.SyncStatus
import dev.revolutions.data.TrickIndex
import dev.revolutions.data.VideoWithChannel
import dev.revolutions.data.VideoEntity
import kotlinx.coroutines.launch

/**
 * Two views share this screen: Tricks (no channel selected, tutorials from every channel) and a
 * channel view (every video from one channel, including ones kept out of Tricks).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    repo: Repository,
    onOpen: (String) -> Unit,
    onOpenLoop: (videoId: String, loopId: Long) -> Unit,
    onOpenTrick: (key: String) -> Unit,
    onSources: () -> Unit,
) {
    val trickIndex by repo.trickIndex.collectAsState(initial = null)
    var byTrick by rememberSaveable { mutableStateOf(false) }
    var changingTrick by remember { mutableStateOf<VideoEntity?>(null) }
    val recent by repo.recent.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var channelFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyFav by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val status by repo.status.collectAsState()
    var refreshing by remember { mutableStateOf(false) }

    fun refresh() = scope.launch {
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
    val loadedChannels by repo.channels.collectAsState(initial = null)
    val channels = loadedChannels.orEmpty()
    // First launch: nothing is imported until sources are chosen, so go straight there once.
    var offeredSources by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(loadedChannels) {
        if (loadedChannels?.isEmpty() == true && !offeredSources) { offeredSources = true; onSources() }
    }
    val videos by remember(channelFilter, query, onlyFav) {
        repo.videos(channelFilter, query, onlyFav)
    }.collectAsState(initial = null)
    val channelTitle = channels.firstOrNull { it.id == channelFilter }?.title
    // A removed channel can't stay selected.
    LaunchedEffect(loadedChannels) {
        if (loadedChannels != null && channelFilter != null && channels.none { it.id == channelFilter }) channelFilter = null
    }

    changingTrick?.let { v ->
        val channelTitle = channels.firstOrNull { it.id == v.channelId }?.title.orEmpty()
        ChangeTrickDialog(repo, VideoWithChannel(v, channelTitle), trickIndex, onDone = { changingTrick = null })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(channelTitle ?: "Revolutions", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    IconButton(onClick = onSources) { Icon(Icons.Default.Subscriptions, "Sources") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            SyncStatusLine(status)
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text(if (channelTitle != null) "Search $channelTitle" else "Search tricks") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(onlyFav, { onlyFav = !onlyFav }, label = { Text("★") }) }
                item { FilterChip(channelFilter == null, { channelFilter = null }, label = { Text("Tricks") }) }
                items(channels, key = { it.id }) { ch ->
                    FilterChip(channelFilter == ch.id, { channelFilter = ch.id }, label = { Text(ch.title) })
                }
            }
            if (channelFilter == null && loadedChannels?.isEmpty() == false) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    SegmentedButton(!byTrick, { byTrick = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Videos") }
                    SegmentedButton(byTrick, { byTrick = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("By trick") }
                }
            }
            val list = videos
            val index = trickIndex
            if (loadedChannels?.isEmpty() == true) {
                Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Pick the channels you want to learn from.", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onSources) { Text("Choose sources") }
                }
            } else {
                PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refresh() }, modifier = Modifier.fillMaxSize()) {
                    if (channelFilter == null && byTrick) {
                        val tricks = index?.filter(query, onlyFav)
                        if (tricks != null && tricks.isEmpty() && query.isNotBlank()) EmptyState("No trick matches \"$query\".")
                        else LazyColumn(Modifier.fillMaxSize()) {
                            if (query.isBlank() && !onlyFav && recent.isNotEmpty()) {
                                item(key = "recent") { RecentRow(recent, onOpen, onOpenLoop) }
                            }
                            items(tricks.orEmpty(), key = { it.key }) { g -> TrickRow(g) { onOpenTrick(g.key) } }
                            if (index != null && index.unmatched.isNotEmpty() && query.isBlank() && !onlyFav) item(key = "unmatched") {
                                ListItem(
                                    headlineContent = { Text("Not matched to a trick") },
                                    supportingContent = { Text("${index.unmatched.size} videos") },
                                    modifier = Modifier.clickable { onOpenTrick(TrickIndex.UNMATCHED_KEY) },
                                )
                            }
                        }
                    } else if (list != null && list.isEmpty()) {
                        EmptyState(
                            when {
                                status.running -> "Importing videos. They'll appear here as they arrive."
                                query.isNotBlank() -> "Nothing matches \"$query\"."
                                onlyFav -> "No favorites here yet."
                                channelFilter != null -> "No videos from this channel yet."
                                else -> "No tricks yet. Pull down to check for new videos, or add sources."
                            },
                        )
                    } else {
                        LazyColumn(Modifier.fillMaxSize()) {
                            // Only on the plain Tricks view, so it doesn't get in the way of a search.
                            if (channelFilter == null && query.isBlank() && !onlyFav && recent.isNotEmpty()) {
                                item(key = "recent") { RecentRow(recent, onOpen, onOpenLoop) }
                            }
                            items(list.orEmpty(), key = { it.id }) { v ->
                                VideoRow(
                                    v,
                                    showTricksState = channelFilter != null,
                                    onOpen = { onOpen(v.id) },
                                    onFavorite = { scope.launch { repo.toggleFavorite(v.id) } },
                                    onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(v.id, inTricks) } },
                                    subtitle = index?.trickOf(v.id)?.name,
                                    onChangeTrick = if (v.inTricks) ({ changingTrick = v }) else null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A thin, non-blocking line under the top bar while syncing, or the last sync problem. */
@Composable
private fun SyncStatusLine(status: SyncStatus) {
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
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
internal fun VideoRow(
    v: VideoEntity,
    showTricksState: Boolean,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    onSetInTricks: (Boolean?) -> Unit,
    /** A second line: the trick in the library, the channel on a trick's page. */
    subtitle: String? = null,
    onChangeTrick: (() -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // In a channel view, videos kept out of Tricks are dimmed but still openable.
        val dim = if (showTricksState && !v.inTricks) 0.55f else 1f
        AsyncImage(
            model = v.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.width(128.dp).aspectRatio(16f / 9f).alpha(dim),
        )
        Column(Modifier.weight(1f).padding(horizontal = 10.dp).alpha(dim)) {
            Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            if (showTricksState && !v.inTricks) {
                Text("Not in Tricks", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onFavorite) {
            Icon(if (v.favorite) Icons.Default.Star else Icons.Outlined.StarBorder, "Favorite")
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
            DropdownMenu(menu, { menu = false }) {
                if (onChangeTrick != null) {
                    DropdownMenuItem(text = { Text("Change trick…") }, onClick = { menu = false; onChangeTrick() })
                }
                DropdownMenuItem(
                    text = { Text(if (v.inTricks) "Remove from Tricks" else "Add to Tricks") },
                    onClick = { menu = false; onSetInTricks(!v.inTricks) },
                )
                if (v.userKind != null) {
                    val auto = if (v.kind == Classifier.TUTORIAL) "in Tricks" else "out of Tricks"
                    DropdownMenuItem(
                        text = { Text("Reset (automatic: $auto)") },
                        onClick = { menu = false; onSetInTricks(null) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState(text: String) {
    // Scrollable so pull-to-refresh still works when the list is empty.
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "Pick up where you left off": saved loops and partly watched videos that have loops. */
@Composable
private fun RecentRow(items: List<RecentItem>, onOpen: (String) -> Unit, onOpenLoop: (String, Long) -> Unit) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(
            "Pick up where you left off",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.key }) { item ->
                when (item) {
                    is RecentItem.Loop -> {
                        val l = item.row.loop
                        val rate = LOOP_RATES.firstOrNull { it.first.name == l.lastRate }?.second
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
        HorizontalDivider(Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun RecentCard(
    thumbnailUrl: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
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
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text(headline, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(videoTitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
