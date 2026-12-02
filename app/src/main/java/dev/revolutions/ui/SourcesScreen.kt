package dev.revolutions.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.revolutions.data.BUILT_IN_CHANNELS
import dev.revolutions.data.BuiltInChannel
import dev.revolutions.data.ChannelItem
import dev.revolutions.data.ChannelSummary
import dev.revolutions.data.Repository
import kotlinx.coroutines.launch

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
    var searching by remember { mutableStateOf(false) }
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Channels") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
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
                item { SectionHeader(if (found.isEmpty()) "No channels found" else "Search results") }
                items(found, key = { "r" + it.id }) { item ->
                    ChannelRow(
                        title = item.snippet.title,
                        subtitle = item.snippet.customUrl,
                        thumbnail = item.snippet.thumbnails.listSize(),
                        added = item.id in storedIds,
                        busy = item.id in adding,
                        onAdd = { run(item.id) { repo.addFound(item) } },
                    )
                }
            }

            item { SectionHeader("Built-in") }
            items(BUILT_IN_CHANNELS, key = { "b" + it.handle }) { b: BuiltInChannel ->
                val s = byHandle[b.handle.lowercase()]
                ChannelRow(
                    title = s?.channel?.title ?: b.name,
                    subtitle = s?.let(::counts) ?: b.handle,
                    thumbnail = s?.channel?.thumbnailUrl,
                    added = s != null,
                    busy = b.handle in adding,
                    onAdd = { run(b.handle) { repo.addBuiltIn(b) } },
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

private fun counts(s: ChannelSummary) = "${"%,d".format(s.videoCount)} videos · ${"%,d".format(s.trickCount)} in Tricks"

/** A channel that can be added: an Add button, or "Added" once it's in the library. */
@Composable
private fun ChannelRow(
    title: String,
    subtitle: String?,
    thumbnail: String?,
    added: Boolean,
    busy: Boolean,
    onAdd: () -> Unit,
) {
    ListItem(
        leadingContent = { ChannelAvatar(thumbnail, title, 40.dp) },
        supportingContent = subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = {
            when {
                busy -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                added -> Text("Added", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> FilledTonalButton(onClick = onAdd) { Text("Add") }
            }
        },
    ) { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
