package dev.revolutions.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.revolutions.data.CONTEST_CHANNELS
import dev.revolutions.data.BuiltInChannel
import dev.revolutions.data.STARTER_CHANNEL
import dev.revolutions.data.TUTORIAL_CHANNELS
import androidx.compose.foundation.lazy.rememberLazyListState
import dev.revolutions.data.ChannelItem
import dev.revolutions.data.ChannelSummary
import dev.revolutions.data.Repository
import kotlinx.coroutines.launch
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import dev.revolutions.data.PlaylistItem
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Adds channels to the library: built-ins, a YouTube search, or a pasted link. Adding imports
 * in the background. Channels are removed from the Channels tab (long-press a card).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(repo: Repository, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val stored by repo.channelSummaries.collectAsState(initial = emptyList())
    val status by repo.status.collectAsState()

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ChannelItem>?>(null) }
    /** The search result opened to check it's the right channel. */
    var expanded by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    val tutorial = LocalTutorial.current
    val listState = rememberLazyListState()
    // The tutorial's starter channel may be below the fold; bring its row into view.
    LaunchedEffect(tutorial?.step) {
        if (tutorial?.step == TutorialStep.AddChannel) {
            // Before the built-in rows: the search box, any search results with their header,
            // and the "Tutorials" header.
            val before = 2 + (results?.let { 1 + it.size } ?: 0)
            listState.animateScrollToItem(before + TUTORIAL_CHANNELS.indexOf(STARTER_CHANNEL))
        }
    }
    /** Handles or channel IDs being added right now, so their rows respond immediately. */
    var adding by remember { mutableStateOf(setOf<String>()) }

    val byHandle = stored.filter { it.channel.handle != null }.associateBy { it.channel.handle!!.lowercase() }
    val storedIds = stored.map { it.channel.id }.toSet()

    fun run(key: String, block: suspend () -> Unit) = scope.launch {
        adding = adding + key
        runCatching { block() }.onFailure { snack.showSnackbar(it.message ?: "Something went wrong") }
        adding = adding - key
    }

    fun search() {
        if (query.isBlank() || searching) return
        searching = true
        scope.launch {
            results = runCatching { repo.findChannels(query) }
                .onFailure { snack.showSnackbar(it.message ?: "Search failed") }
                .getOrNull()
            searching = false
        }
    }

    val builtInRow = @Composable { b: BuiltInChannel ->
        val s = byHandle[b.handle.lowercase()]
        ChannelRow(
            title = s?.channel?.title ?: b.name,
            subtitle = s?.let(::counts) ?: b.handle,
            thumbnail = s?.channel?.thumbnailUrl,
            added = s != null,
            busy = b.handle in adding,
            onAdd = {
                if (b == STARTER_CHANNEL) tutorial?.complete(TutorialStep.AddChannel)
                run(b.handle) { repo.addBuiltIn(b) }
            },
            tutorialStep = if (b == STARTER_CHANNEL) TutorialStep.AddChannel else null,
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Channels") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.tutorialTarget(TutorialStep.GoBack)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = listState) {
            item {
                if (status.running) {
                    Text(
                        status.message ?: "Importing…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = Dimens.screen),
                    )
                }
                SearchField(
                    query, { query = it },
                    placeholder = "Search YouTube, or paste a link",
                    onSearch = ::search,
                    trailing = {
                        if (searching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else if (query.isNotBlank()) IconButton(onClick = ::search) { Icon(Icons.Default.Search, "Search") }
                    },
                    modifier = Modifier.padding(start = Dimens.screen, end = Dimens.screen, top = 8.dp),
                )
                Text(
                    "Name searches use 100 of the 10,000 daily API units; links and @handles use 1.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.screen + 16.dp, vertical = 4.dp),
                )
            }

            results?.let { found ->
                item {
                    SectionHeader(if (found.isEmpty()) "No channels found" else "Search results")
                    if (found.isNotEmpty()) Text(
                        "Not sure it's the right one? Tap a channel to see its newest videos or open it in YouTube.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = Dimens.screen).padding(bottom = 4.dp),
                    )
                }
                items(found, key = { "r" + it.id }) { item ->
                    ChannelRow(
                        title = item.snippet.title,
                        subtitle = item.snippet.customUrl,
                        thumbnail = item.snippet.thumbnails.listSize(),
                        added = item.id in storedIds,
                        busy = item.id in adding,
                        onAdd = { run(item.id) { repo.addFound(item) } },
                        onClick = { expanded = if (expanded == item.id) null else item.id },
                        expanded = expanded == item.id,
                    )
                    if (expanded == item.id) ChannelCheck(repo, item)
                }
            }

            item { SectionHeader("Tutorials") }
            items(TUTORIAL_CHANNELS, key = { "b" + it.handle }) { b -> builtInRow(b) }
            item {
                SectionHeader("Contests")
                Text(
                    "Contest and showdown freestyles to slow down and loop. They go in the Contests tab.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.screen).padding(bottom = 4.dp),
                )
            }
            items(CONTEST_CHANNELS, key = { "b" + it.handle }) { b -> builtInRow(b) }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

private fun counts(s: ChannelSummary) = buildList {
    add("${"%,d".format(s.videoCount)} videos")
    if (s.trickCount > 0 || s.contestCount == 0) add("${"%,d".format(s.trickCount)} in Tricks")
    if (s.contestCount > 0) add("${"%,d".format(s.contestCount)} in Contests")
}.joinToString(" · ")

/** A channel that can be added: an Add button, or "Added" once it's in the library. */
@Composable
private fun ChannelRow(
    title: String,
    subtitle: String?,
    thumbnail: String?,
    added: Boolean,
    busy: Boolean,
    onAdd: () -> Unit,
    /** The tutorial step that points at this row's Add button, if any. */
    tutorialStep: TutorialStep? = null,
    /** Tapping the row (not its button): search results open a check of the channel. */
    onClick: (() -> Unit)? = null,
    /** With [onClick]: whether the check is open, shown by the arrow beside the title. */
    expanded: Boolean = false,
) {
    ListItem(
        modifier = onClick?.let { Modifier.clickable(onClick = it) } ?: Modifier,
        leadingContent = { ChannelAvatar(thumbnail, title, 40.dp) },
        supportingContent = subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = {
            when {
                busy -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                added -> Text("Added", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> FilledTonalButton(onClick = onAdd, modifier = tutorialStep?.let { Modifier.tutorialTarget(it) } ?: Modifier) { Text("Add") }
            }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (onClick != null) Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                if (expanded) "Hide check" else "Check this channel",
                Modifier.padding(start = 4.dp).size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Under a tapped search result: ways to check it's the channel you mean before adding it, when
 * the picture and name aren't enough. Its newest uploads (1 unit, only when asked), or the
 * channel in the YouTube app (no units).
 */
@Composable
private fun ChannelCheck(repo: Repository, item: ChannelItem) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var videos by remember(item.id) { mutableStateOf<List<PlaylistItem>?>(null) }
    var loading by remember(item.id) { mutableStateOf(false) }
    var error by remember(item.id) { mutableStateOf<String?>(null) }
    val channelUrl = item.snippet.customUrl?.let { "https://www.youtube.com/$it" } ?: "https://www.youtube.com/channel/${item.id}"
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }

    Column(Modifier.fillMaxWidth().padding(start = Dimens.screen, end = Dimens.screen, bottom = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (videos == null) OutlinedButton(
                modifier = Modifier.weight(1f),
                enabled = !loading,
                onClick = {
                    loading = true
                    scope.launch {
                        runCatching { repo.newestUploads(item) }
                            .onSuccess { videos = it; error = null }
                            .onFailure { error = it.message ?: "Couldn't load videos" }
                        loading = false
                    }
                },
            ) { Text("Newest videos", maxLines = 1) }
            OutlinedButton(onClick = { open(channelUrl) }, modifier = Modifier.weight(1f)) { Text("Open in YouTube", maxLines = 1) }
        }
        when {
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            error != null -> Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp))
            videos?.isEmpty() == true -> Text("No uploads.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
        videos?.forEach { v ->
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).clickable { open("https://www.youtube.com/watch?v=${v.contentDetails.videoId}") },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Thumbnail(v.snippet.thumbnails.listSize(), width = 120.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(v.snippet.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    uploadDate(v.contentDetails.videoPublishedAt ?: v.snippet.publishedAt)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** "4 Dec 2026" from YouTube's ISO time, or null if it doesn't parse. */
private fun uploadDate(iso: String): String? = runCatching {
    LocalDate.parse(iso.take(10)).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
}.getOrNull()
