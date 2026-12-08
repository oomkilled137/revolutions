package dev.revolutions.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.revolutions.data.ChannelSummary
import dev.revolutions.data.Repository
import dev.revolutions.data.VideoEntity
import dev.revolutions.data.VideoWithChannel
import kotlinx.coroutines.launch

private val AVATAR_IN_CARD = 72.dp

/** The library's channels as a grid of cards; a card opens that channel's page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelsTab(
    repo: Repository,
    channels: List<ChannelSummary>,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenChannel: (String) -> Unit,
    onSources: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var confirmRemove by remember { mutableStateOf<Pair<ChannelSummary, Int>?>(null) }
    confirmRemove?.let { (s, loops) ->
        RemoveChannelDialog(s, loops, onDismiss = { confirmRemove = null }) {
            confirmRemove = null
            scope.launch { repo.deleteChannel(s.channel.id) }
        }
    }
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(Dimens.screen),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(channels.sortedBy { it.channel.title.lowercase() }, key = { it.channel.id }) { s ->
                ChannelCard(
                    s,
                    onClick = { onOpenChannel(s.channel.id) },
                    onRemove = { scope.launch { confirmRemove = s to repo.loopCount(s.channel.id) } },
                )
            }
            item(key = "add") { AddChannelCard(onSources) }
        }
    }
}

/** Tap opens the channel; long-press shows its options (for now just Remove). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelCard(s: ChannelSummary, onClick: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    Box {
        Card(
            Modifier.fillMaxWidth().clip(CardDefaults.shape).combinedClickable(
                onClick = onClick,
                onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menu = true },
            ),
        ) {
            CardBody(
                picture = { ChannelAvatar(s.channel.thumbnailUrl, s.channel.title, AVATAR_IN_CARD) },
                title = s.channel.title,
                // A contest channel's card counts its contest videos instead.
                line1 = if (s.contestCount > s.trickCount) {
                    if (s.contestCount == 1) "1 contest video" else "${"%,d".format(s.contestCount)} contest videos"
                } else if (s.trickCount == 1) "1 tutorial" else "${"%,d".format(s.trickCount)} tutorials",
                line2 = if (s.channel.backfillDone) "${"%,d".format(s.videoCount)} videos" else "Importing… ${"%,d".format(s.videoCount)} so far",
            )
        }
        DropdownMenu(menu, { menu = false }) {
            val red = MaterialTheme.colorScheme.error
            DropdownMenuItem(
                text = { Text("Remove channel", color = red) },
                leadingIcon = { Icon(Icons.Default.Delete, null, tint = red) },
                onClick = { menu = false; onRemove() },
            )
        }
    }
}

/** Confirms removing a channel: its videos, favorites and saved loops go with it. */
@Composable
private fun RemoveChannelDialog(s: ChannelSummary, loops: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove ${s.channel.title}?") },
        text = {
            val loopText = if (loops > 0) ", and $loops saved loop${if (loops == 1) "" else "s"}" else ""
            Text("This deletes its ${"%,d".format(s.videoCount)} videos from the phone, with their favorites and sections$loopText. Adding it again re-imports the videos, but saved loops are gone for good.")
        },
        confirmButton = {
            TextButton(onClick = onConfirm, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text("Remove")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AddChannelCard(onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        CardBody(
            picture = {
                Surface(Modifier.size(AVATAR_IN_CARD), shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Add, null, Modifier.size(32.dp)) }
                }
            },
            title = "Add channels",
            line1 = "Built-ins, search,",
            line2 = "or paste a link",
        )
    }
}

/** Same layout for every card, so cards in a row are the same height. */
@Composable
private fun CardBody(picture: @Composable () -> Unit, title: String, line1: String, line2: String) {
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        picture()
        Spacer(Modifier.height(12.dp))
        Text(
            title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center,
            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(line1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(line2, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** Every video from one channel, including ones kept out of Tricks (labelled). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelScreen(repo: Repository, channelId: String, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val channels by repo.channels.collectAsState(initial = null)
    val channel = channels?.firstOrNull { it.id == channelId }
    // The channel was removed (from Sources): nothing left to show.
    LaunchedEffect(channels) { if (channels != null && channel == null) onBack() }
    val index by repo.trickIndex.collectAsState(initial = null)
    var query by rememberSaveable { mutableStateOf("") }
    // A new search starts at the top, so the best match isn't left above the first visible row.
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    var onlyFav by rememberSaveable { mutableStateOf(false) }
    var onlyTutorials by rememberSaveable { mutableStateOf(false) }
    var onlyContests by rememberSaveable { mutableStateOf(false) }
    var changing by remember { mutableStateOf<VideoEntity?>(null) }
    val videos by remember(query, onlyFav) { repo.videos(channelId, query, onlyFav) }.collectAsState(initial = null)
    val elements by repo.elementIndex.collectAsState(initial = null)
    val hidden = LocalSettings.current?.hiddenElements.orEmpty()
    val shown = videos?.let { list ->
        when {
            onlyTutorials -> list.filter { it.inTricks }
            onlyContests -> list.filter { it.inContests }
            else -> list
        }
    }
        ?.filterNot { elements?.hides(it.id, hidden) == true }
    val title = channel?.title.orEmpty()

    changing?.let { v -> ChangeTrickDialog(repo, VideoWithChannel(v, title), index, onDone = { changing = null }) }

    Scaffold(
        topBar = {
            TopAppBar(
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
                // One or the other: a video is in Tricks or Contests, never both.
                FilterChip(onlyTutorials, { onlyTutorials = !onlyTutorials; onlyContests = false }, label = { Text("Tutorials only") })
                FilterChip(onlyContests, { onlyContests = !onlyContests; onlyTutorials = false }, label = { Text("Contests only") })
                HideElementsChip()
            }
            Spacer(Modifier.height(8.dp))
            if (shown != null && shown.isEmpty()) {
                EmptyState(
                    when {
                        query.isNotBlank() -> "Nothing matches \"$query\"."
                        onlyFav -> "No favorites from this channel yet."
                        onlyTutorials -> "No tutorials from this channel yet."
                        onlyContests -> "No contest videos from this channel yet."
                        hidden.isNotEmpty() && videos?.isNotEmpty() == true -> "Every video here includes a hidden element."
                        else -> "No videos from this channel yet."
                    },
                )
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = list) {
                    items(shown.orEmpty(), key = { it.id }) { v ->
                        VideoRow(
                            v,
                            showTricksState = true,
                            onOpen = { onOpen(v.id) },
                            onFavorite = { scope.launch { repo.toggleFavorite(v.id) } },
                            onSetKind = { kind -> scope.launch { repo.setKind(v.id, kind) } },
                            subtitle = if (v.inTricks) index?.trickOf(v.id)?.name else null,
                            onChangeTrick = { changing = v },
                        )
                    }
                }
            }
        }
    }
}
