package dev.revolutions.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
import android.view.ViewGroup
import dev.revolutions.BuildConfig
import dev.revolutions.data.Repository
import dev.revolutions.data.SegmentEntity
import dev.revolutions.data.VideoEntity
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(repo: Repository, videoId: String, loopId: Long?, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctrl = remember { LoopController() }
    var video by remember { mutableStateOf<VideoEntity?>(null) }
    val segments by remember(videoId) { repo.segments(videoId) }.collectAsState(initial = emptyList())
    var showSave by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var hideOverlay by remember { mutableStateOf(YouTubeOverlayHack.isEnabled(context)) }
    var menu by remember { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var aspect by remember { mutableStateOf<Float?>(null) }
    var autoFullscreenDone by rememberSaveable { mutableStateOf(false) }
    var resumedAt by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(videoId) {
        video = repo.video(videoId)
        // Opened from a recent loop: start looping it at the speed last used. Otherwise pick up
        // where the user left off. If the player isn't ready yet, onReady loads the video at
        // ctrl.time (and ctrl.rate); if it is, this seeks.
        val loop = loopId?.let { repo.segment(it) }
        if (loop != null) {
            if (ctrl.step == RevolutionStep.Off) {
                val rate = PlayerConstants.PlaybackRate.entries.firstOrNull { it.name == loop.lastRate }
                    ?: PlayerConstants.PlaybackRate.RATE_1
                ctrl.playSavedLoop(loop, rate)
            }
        } else video?.resumeSec?.let { r ->
            if (ctrl.time < 1f) { ctrl.seek(r); resumedAt = r }
        }
        aspect = repo.videoAspect(videoId)
        // Vertical videos open in fullscreen portrait by default (once per visit).
        if (!autoFullscreenDone) {
            autoFullscreenDone = true
            if (aspect?.let { it < 1f } == true) fullscreen = true
        }
    }
    val vertical = aspect?.let { it < 1f } == true
    FullscreenWindowEffect(fullscreen, vertical)
    BackHandler(enabled = fullscreen) { fullscreen = false }

    // One player instance that moves between layouts, so switching doesn't reload the video.
    // The overlay hack must be installed before the player page loads, so toggling it
    // rebuilds the player; it resumes where it was.
    val player = remember(videoId) {
        movableContentOf { modifier: Modifier ->
            key(hideOverlay) { YouTubePlayer(videoId, ctrl, hideOverlay, modifier) }
        }
    }

    // Save the position when leaving the player or when the app goes to the background.
    val savePosition = { if (ctrl.duration > 0f) repo.rememberPosition(videoId, ctrl.time, ctrl.duration) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { savePosition() }
    DisposableEffect(videoId) { onDispose { savePosition() } }
    // The "Resumed at" note stays until the user moves on: hiding it on a timer shifted the
    // Revolution button up under a finger that was reaching for it.
    LaunchedEffect(ctrl.step) { if (ctrl.step != RevolutionStep.Off) resumedAt = null }

    // Practising a saved loop moves it to the front of the recent list, with its speed.
    val savedLoopId = ctrl.savedLoopId
    LaunchedEffect(savedLoopId, ctrl.step, ctrl.rate) {
        if (savedLoopId != null && ctrl.step == RevolutionStep.Looping) repo.markLoopUsed(savedLoopId, ctrl.rate.name)
    }

    // Keep the screen on for a whole practice session while a loop runs.
    val hostView = LocalView.current
    val looping = ctrl.looping
    DisposableEffect(looping) {
        hostView.keepScreenOn = looping
        onDispose { hostView.keepScreenOn = false }
    }

    if (fullscreen) {
        // Black behind the camera cutout margin so it reads as part of the video frame.
        Surface(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.displayCutout)) {
            val controls = @Composable { mod: Modifier ->
                FullscreenControls(ctrl, onSave = { showSave = true }, onExit = { fullscreen = false }, stacked = !vertical, modifier = mod)
            }
            if (vertical) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                        player(Modifier.aspectRatio(aspect ?: (9f / 16f)))
                    }
                    controls(Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black), contentAlignment = Alignment.Center) {
                        player(Modifier.aspectRatio(aspect ?: (16f / 9f)))
                    }
                    controls(Modifier.width(184.dp).fillMaxHeight())
                }
            }
        }
    } else Scaffold(topBar = {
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
            player(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Transport(ctrl, onFullscreen = { fullscreen = true })
            resumedAt?.let { r ->
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Resumed at ${fmt(r)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { ctrl.seek(0f); resumedAt = null }) { Text("Start over") }
                }
            }
            RevolutionPanel(ctrl, onSave = { showSave = true })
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
                        modifier = Modifier.clickable { ctrl.loopSection(s) },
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
                        val now = System.currentTimeMillis()
                        val id = repo.saveSegment(SegmentEntity(videoId = videoId, label = label.ifBlank { "Loop" },
                            startSec = a, endSec = b, source = "user", createdAt = now, lastUsedAt = now, lastRate = ctrl.rate.name))
                        ctrl.savedLoopId = id
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun YouTubePlayer(videoId: String, ctrl: LoopController, hideOverlay: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember {
        YouTubePlayerView(context).apply {
            // The library forces a 16:9 height when the view's height is WRAP_CONTENT (the
            // default inside AndroidView). MATCH_PARENT lets Compose size it, e.g. 9:16 in
            // fullscreen portrait.
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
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
    AndroidView({ view }, modifier)
}

/** Play/pause and a seek bar, replacing YouTube's hidden controls. */
@Composable
private fun Transport(ctrl: LoopController, onFullscreen: () -> Unit) {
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
            modifier = Modifier.padding(start = 8.dp),
        )
        IconButton(onClick = onFullscreen) { Icon(Icons.Default.Fullscreen, "Fullscreen") }
    }
}

private const val TAG = "Player"
