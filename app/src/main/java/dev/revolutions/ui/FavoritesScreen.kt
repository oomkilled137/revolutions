package dev.revolutions.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import dev.revolutions.data.Repository
import kotlinx.coroutines.launch

/**
 * The Favorites tab: every video with its heart filled, from Tricks, Contests or any channel,
 * newest first (as on the web). Tapping a heart here takes the video off the list.
 */
@Composable
fun FavoritesTab(repo: Repository, onOpen: (String) -> Unit) {
    val favorites by repo.favorites.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val list = favorites
    when {
        list == null -> LoadingState()
        list.isEmpty() -> EmptyState("Tap the heart on a video to keep it here.")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            items(list, key = { it.video.id }) { vc ->
                VideoRow(
                    vc.video,
                    showTricksState = false,
                    onOpen = { onOpen(vc.video.id) },
                    onFavorite = { scope.launch { repo.toggleFavorite(vc.video.id) } },
                    onSetInTricks = { inTricks -> scope.launch { repo.setInTricks(vc.video.id, inTricks) } },
                    subtitle = vc.channelTitle,
                    accentSubtitle = false,
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}
