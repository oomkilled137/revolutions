package dev.revolutions.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.revolutions.data.Repository
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(repo: Repository, onOpen: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var busy by remember { mutableStateOf(false) }
    var channelFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyFav by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }

    val channels by repo.channels.collectAsState(initial = emptyList())
    val videos by remember(channelFilter, query, onlyFav) {
        repo.videos(channelFilter, query, onlyFav)
    }.collectAsState(initial = emptyList())

    fun task(block: suspend () -> String) = scope.launch {
        busy = true
        val msg = runCatching { block() }.getOrElse { it.message ?: "Error" }
        busy = false
        snack.showSnackbar(msg)
    }

    LaunchedEffect(Unit) { task { repo.seedIfEmpty(); "Library ready" } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Revolutions") },
                actions = {
                    IconButton(onClick = { task { "${repo.syncAll()} new videos" } }, enabled = !busy) {
                        Icon(Icons.Default.Refresh, "Refresh")
                    }
                    IconButton(onClick = { showAdd = true }) { Icon(Icons.Default.Add, "Add channel") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Search tricks") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(onlyFav, { onlyFav = !onlyFav }, label = { Text("★") }) }
                item { FilterChip(channelFilter == null, { channelFilter = null }, label = { Text("All") }) }
                items(channels, key = { it.id }) { ch ->
                    FilterChip(channelFilter == ch.id, { channelFilter = ch.id }, label = { Text(ch.title) })
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(videos, key = { it.id }) { v ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(v.id) }.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            model = v.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.width(128.dp).aspectRatio(16f / 9f),
                        )
                        Text(
                            v.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                        )
                        IconButton(onClick = { scope.launch { repo.toggleFavorite(v.id) } }) {
                            Icon(if (v.favorite) Icons.Default.Star else Icons.Outlined.StarBorder, "Favorite")
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        var input by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add channel") },
            text = {
                OutlinedTextField(input, { input = it }, singleLine = true,
                    placeholder = { Text("@handle, channel URL, or name") })
            },
            confirmButton = {
                TextButton(onClick = { showAdd = false; task { "Added ${repo.addChannel(input)}" } }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } },
        )
    }
}
