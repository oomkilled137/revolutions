package dev.revolutions.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.revolutions.data.BUILT_IN_CHANNELS
import dev.revolutions.data.BuiltInChannel
import dev.revolutions.data.ChannelItem
import dev.revolutions.data.ChannelSummary
import dev.revolutions.data.Repository
import kotlinx.coroutines.launch

/**
 * Chooses which channels are in the library. Ticking a channel imports it in the background;
 * unticking deletes it with its videos, favorites and saved loops (after confirming).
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
    /** Handles or channel IDs being added right now, so their checkboxes respond immediately. */
    var adding by remember { mutableStateOf(setOf<String>()) }
    var confirmRemove by remember { mutableStateOf<Pair<ChannelSummary, Int>?>(null) }

    val byHandle = stored.filter { it.channel.handle != null }.associateBy { it.channel.handle!!.lowercase() }
    val storedIds = stored.map { it.channel.id }.toSet()
    val builtInHandles = BUILT_IN_CHANNELS.map { it.handle.lowercase() }.toSet()
    val userChannels = stored.filter { it.channel.handle?.lowercase() !in builtInHandles }

    fun run(key: String, block: suspend () -> Unit) = scope.launch {
        adding = adding + key
        runCatching { block() }.onFailure { snack.showSnackbar(it.message ?: "Something went wrong") }
        adding = adding - key
    }

    fun askRemove(s: ChannelSummary) = scope.launch { confirmRemove = s to repo.loopCount(s.channel.id) }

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
                title = { Text("Sources") },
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
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text("Search YouTube channels, or paste a link") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    trailingIcon = {
                        if (searching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else IconButton(onClick = ::search, enabled = query.isNotBlank()) { Icon(Icons.Default.Search, "Search") }
                    },
                    supportingText = { Text("Name searches use 100 of the 10,000 daily API units; links and @handles use 1.") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            results?.let { found ->
                item { SectionHeader(if (found.isEmpty()) "No channels found" else "Search results") }
                items(found, key = { "r" + it.id }) { item ->
                    val added = item.id in storedIds
                    ChannelRow(
                        title = item.snippet.title,
                        subtitle = item.snippet.customUrl,
                        thumbnail = item.snippet.thumbnails.listSize(),
                        checked = added || item.id in adding,
                        busy = item.id in adding,
                        onCheckedChange = { on ->
                            if (on) run(item.id) { repo.addFound(item) }
                            else stored.firstOrNull { it.channel.id == item.id }?.let(::askRemove)
                        },
                    )
                }
            }

            if (userChannels.isNotEmpty()) {
                item { SectionHeader("Added by you") }
                items(userChannels, key = { "u" + it.channel.id }) { s ->
                    ChannelRow(
                        title = s.channel.title,
                        subtitle = counts(s),
                        thumbnail = s.channel.thumbnailUrl,
                        checked = true,
                        busy = false,
                        onCheckedChange = { askRemove(s) },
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
                    checked = s != null || b.handle in adding,
                    busy = b.handle in adding,
                    onCheckedChange = { on ->
                        if (on) run(b.handle) { repo.addBuiltIn(b) } else s?.let(::askRemove)
                    },
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    confirmRemove?.let { (s, loops) ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${s.channel.title}?") },
            text = {
                val loopText = if (loops > 0) ", and $loops saved loop${if (loops == 1) "" else "s"}" else ""
                Text("This deletes its ${s.videoCount} videos from the phone, with their favorites and sections$loopText. Adding it again re-imports the videos, but saved loops are gone for good.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = null
                    scope.launch { repo.deleteChannel(s.channel.id) }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

private fun counts(s: ChannelSummary) = "${s.videoCount} videos · ${s.trickCount} in Tricks"

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun ChannelRow(
    title: String,
    subtitle: String?,
    thumbnail: String?,
    checked: Boolean,
    busy: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        leadingContent = {
            if (thumbnail != null) {
                AsyncImage(thumbnail, contentDescription = null, modifier = Modifier.size(40.dp).clip(CircleShape))
            } else {
                Surface(Modifier.size(40.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
                    Box(contentAlignment = Alignment.Center) { Text(title.take(1)) }
                }
            }
        },
        supportingContent = subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else Checkbox(checked, onCheckedChange)
        },
    ) { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
