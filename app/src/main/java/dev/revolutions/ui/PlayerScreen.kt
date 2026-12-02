package dev.revolutions.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.options.IFramePlayerOptions
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView
import android.util.Log
import dev.revolutions.BuildConfig
import dev.revolutions.data.Repository
import dev.revolutions.data.SegmentEntity
import dev.revolutions.data.VideoEntity
import kotlinx.coroutines.launch

/** A-B loop state. Lives outside the player listener so Compose can observe it. */
class LoopController {
    var player: YouTubePlayer? = null
    var time by mutableFloatStateOf(0f)
    var duration by mutableFloatStateOf(0f)
    var a by mutableStateOf<Float?>(null)
    var b by mutableStateOf<Float?>(null)
    var looping by mutableStateOf(false)
    var rate by mutableStateOf(PlayerConstants.PlaybackRate.RATE_1)
    var playing by mutableStateOf(false)

    fun togglePlay() { if (playing) player?.pause() else player?.play() }
    fun seek(t: Float) { time = t; player?.seekTo(t) }

    /** Called by the IFrame bridge several times a second; overshoot of B is a fraction of a second. */
    fun onTime(t: Float) {
        time = t
        val start = a ?: return
        val end = b ?: return
        if (looping && end > start && t >= end) {
            if (BuildConfig.DEBUG) Log.d(TAG, "loop jump at %.3f (B=%.3f, overshoot %.0f ms) -> A=%.3f".format(t, end, (t - end) * 1000, start))
            player?.seekTo(start)
        }
    }

    fun changeRate(r: PlayerConstants.PlaybackRate) { rate = r; player?.setPlaybackRate(r) }

    fun play(seg: SegmentEntity) {
        a = seg.startSec
        b = seg.endSec ?: duration.takeIf { it > 0f }
        looping = b != null
        player?.seekTo(seg.startSec)
        player?.play()
    }

    fun nudgeA(d: Float) { a = ((a ?: time) + d).coerceAtLeast(0f) }
    fun nudgeB(d: Float) { b = ((b ?: time) + d).coerceIn(0f, duration.takeIf { it > 0f } ?: Float.MAX_VALUE) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(repo: Repository, videoId: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctrl = remember { LoopController() }
    var video by remember { mutableStateOf<VideoEntity?>(null) }
    val segments by remember(videoId) { repo.segments(videoId) }.collectAsState(initial = emptyList())
    var showSave by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var hideOverlay by remember { mutableStateOf(YouTubeOverlayHack.isEnabled(context)) }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(videoId) { video = repo.video(videoId) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(video?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Hide YouTube overlay") },
                            trailingIcon = { Checkbox(hideOverlay, onCheckedChange = null) },
                            onClick = {
                                menu = false
                                hideOverlay = !hideOverlay
                                YouTubeOverlayHack.setEnabled(context, hideOverlay)
                            },
                        )
                    }
                }
            },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            // The hack must be installed before the player page loads, so toggling it
            // rebuilds the player; it resumes where it was.
            key(hideOverlay) { YouTubePlayer(videoId, ctrl, hideOverlay) }
            Transport(ctrl)
            LoopControls(ctrl, onSave = { showSave = true })
            HorizontalDivider()
            Text("Sections", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(12.dp, 8.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                items(segments, key = { it.id }) { s ->
                    ListItem(
                        supportingContent = { Text("${fmt(s.startSec)} – ${s.endSec?.let(::fmt) ?: "end"}  ·  ${s.source}") },
                        trailingContent = {
                            if (s.source == "user") IconButton(onClick = { scope.launch { repo.deleteSegment(s) } }) {
                                Icon(Icons.Default.Delete, "Delete")
                            }
                        },
                        modifier = Modifier.clickable { ctrl.play(s) },
                    ) { Text(s.label) }
                }
            }
        }
    }

    if (showSave) {
        var label by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text("Save loop ${fmt(ctrl.a ?: 0f)} – ${fmt(ctrl.b ?: 0f)}") },
            text = { OutlinedTextField(label, { label = it }, singleLine = true, placeholder = { Text("e.g. Trapeze catch") }) },
            confirmButton = {
                TextButton(onClick = {
                    showSave = false
                    val a = ctrl.a; val b = ctrl.b
                    if (a != null && b != null && b > a) scope.launch {
                        repo.saveSegment(SegmentEntity(videoId = videoId, label = label.ifBlank { "Loop" },
                            startSec = a, endSec = b, source = "user"))
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun YouTubePlayer(videoId: String, ctrl: LoopController, hideOverlay: Boolean) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember {
        YouTubePlayerView(context).apply {
            enableAutomaticInitialization = false
            val listener = object : AbstractYouTubePlayerListener() {
                override fun onReady(youTubePlayer: YouTubePlayer) {
                    ctrl.player = youTubePlayer
                    youTubePlayer.loadVideo(videoId, ctrl.time)
                    youTubePlayer.setPlaybackRate(ctrl.rate)
                }
                override fun onCurrentSecond(youTubePlayer: YouTubePlayer, second: Float) = ctrl.onTime(second)
                override fun onVideoDuration(youTubePlayer: YouTubePlayer, duration: Float) { ctrl.duration = duration }
                override fun onStateChange(youTubePlayer: YouTubePlayer, state: PlayerConstants.PlayerState) {
                    if (BuildConfig.DEBUG) Log.d(TAG, "state $state at %.3f".format(ctrl.time))
                    ctrl.playing = state == PlayerConstants.PlayerState.PLAYING || state == PlayerConstants.PlayerState.BUFFERING
                }
            }
            // controls(0) hides the classic control bar, but YouTube's mobile embed still shows
            // its own control layer after every seek; YouTubeOverlayHack hides that when enabled.
            // Our transport controls live below the player.
            if (hideOverlay && !YouTubeOverlayHack.install(this)) Log.w(TAG, "Overlay hack not supported by this WebView")
            val opts = IFramePlayerOptions.Builder(context).controls(0).rel(0).ivLoadPolicy(3).build()
            initialize(listener, opts)
        }
    }
    DisposableEffect(lifecycle) {
        lifecycle.addObserver(view)
        onDispose { lifecycle.removeObserver(view); ctrl.player = null; view.release() }
    }
    AndroidView({ view }, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
}

/** Play/pause and a seek bar, replacing YouTube's hidden controls. */
@Composable
private fun Transport(ctrl: LoopController) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ctrl::togglePlay) {
            Icon(if (ctrl.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (ctrl.playing) "Pause" else "Play")
        }
        Slider(
            value = dragging ?: ctrl.time,
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let(ctrl::seek); dragging = null },
            valueRange = 0f..ctrl.duration.coerceAtLeast(1f),
            modifier = Modifier.weight(1f),
        )
        Text(
            "${fmt(dragging ?: ctrl.time)} / ${fmt(ctrl.duration)}",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun LoopControls(ctrl: LoopController, onSave: () -> Unit) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(fmt(ctrl.time), style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(64.dp))
            FilledTonalButton(onClick = { ctrl.a = ctrl.time }) { Text("A") }
            FilledTonalButton(onClick = { ctrl.b = ctrl.time; if (ctrl.a != null) ctrl.looping = true }) { Text("B") }
            FilterChip(ctrl.looping, { ctrl.looping = !ctrl.looping },
                leadingIcon = { Icon(Icons.Default.Repeat, null) }, label = { Text("Loop") })
            TextButton(onClick = onSave, enabled = ctrl.a != null && ctrl.b != null) { Text("Save") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Nudge("A ${ctrl.a?.let(::fmt) ?: "--"}", ctrl::nudgeA)
            Spacer(Modifier.width(12.dp))
            Nudge("B ${ctrl.b?.let(::fmt) ?: "--"}", ctrl::nudgeB)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                PlayerConstants.PlaybackRate.RATE_0_25 to "0.25×",
                PlayerConstants.PlaybackRate.RATE_0_5 to "0.5×",
                PlayerConstants.PlaybackRate.RATE_1 to "1×",
            ).forEach { (r, l) -> FilterChip(ctrl.rate == r, { ctrl.changeRate(r) }, label = { Text(l) }) }
        }
    }
}

@Composable
private fun Nudge(label: String, nudge: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { nudge(-0.5f) }) { Text("−") }
        Text(label, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { nudge(0.5f) }) { Text("+") }
    }
}

private const val TAG = "Player"

private fun fmt(s: Float): String {
    val t = s.toInt()
    val tenths = ((s - t) * 10).toInt()
    return "%d:%02d.%d".format(t / 60, t % 60, tenths)
}
