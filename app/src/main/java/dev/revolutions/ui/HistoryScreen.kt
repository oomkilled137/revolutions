package dev.revolutions.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.revolutions.data.Repository
import dev.revolutions.data.VideoWithChannel
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The History tab: every video the user has watched, most recent first, under a heading per day.
 * Kept on the device only. Long-press a video to take it out; Clear history at the top clears it
 * all (in the list rather than a top bar, which landscape doesn't have).
 */
@Composable
fun HistoryTab(repo: Repository, onOpen: (String) -> Unit) {
    val history by repo.history.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var confirmClear by remember { mutableStateOf(false) }

    fun offerUndo(msg: String, undo: suspend () -> Unit) = scope.launch {
        snack.currentSnackbarData?.dismiss()
        if (snack.showSnackbar(msg, actionLabel = "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) undo()
    }

    Box(Modifier.fillMaxSize()) {
        val list = history
        when {
            list == null -> LoadingState()
            list.isEmpty() -> EmptyState("Videos you watch will appear here, most recent first.")
            else -> {
                val days = remember(list) { list.groupBy { day(it.video.lastPlayedAt!!) } }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
                    item(key = "clear") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { confirmClear = true }) {
                                Icon(Icons.Default.DeleteSweep, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Clear history")
                            }
                        }
                    }
                    days.forEach { (day, videos) ->
                        item(key = "day-$day") { SectionHeader(dayLabel(day)) }
                        items(videos, key = { it.video.id }) { vc ->
                            HistoryRow(
                                vc,
                                onOpen = { onOpen(vc.video.id) },
                                onFavorite = { scope.launch { repo.toggleFavorite(vc.video.id) } },
                                onRemove = {
                                    scope.launch { offerUndo("Removed from history", repo.removeFromHistory(vc.video.id)) }
                                },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = chromePadding().calculateBottomPadding()))
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history?") },
            text = { Text("Every video comes off this list. Videos still pick up where you left off, and saved loops stay.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch { offerUndo("History cleared", repo.clearHistory()) }
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

/** A watched video: its channel, when it was watched and where it stopped; long-press for its options. */
@Composable
private fun HistoryRow(
    vc: VideoWithChannel,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val v = vc.video
    var menu by remember { mutableStateOf(false) }
    val time = DateFormat.getTimeFormat(LocalContext.current).format(v.lastPlayedAt!!)
    Box(modifier) {
        MediaRow(
            thumbnailUrl = v.thumbnailUrl,
            title = v.title,
            subtitle = vc.channelTitle,
            // On its own line: long channel names would push the time off the row.
            note = listOfNotNull(time, v.resumeSec?.let { "stopped at ${fmt(it)}" }).joinToString("  ·  "),
            onClick = onOpen,
            onLongClick = { menu = true },
        ) {
            FavoriteButton(v.favorite, onFavorite)
        }
        DropdownMenu(menu, { menu = false }, offset = DpOffset(Dimens.screen, 0.dp)) {
            DropdownMenuItem(
                text = { Text("Remove from history") },
                leadingIcon = { Icon(Icons.Default.RemoveCircleOutline, null) },
                onClick = { menu = false; onRemove() },
            )
        }
    }
}

private fun day(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()

/** "Today", "Yesterday", the weekday within the last week, then the date. */
private fun dayLabel(day: LocalDate): String {
    val today = LocalDate.now()
    return when {
        day == today -> "Today"
        day == today.minusDays(1) -> "Yesterday"
        day.isAfter(today.minusDays(7)) -> day.format(DateTimeFormatter.ofPattern("EEEE"))
        else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    }
}
