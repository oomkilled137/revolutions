package dev.revolutions.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(repo: Repository, videoId: String, loopId: Long?) {
    val scope = rememberCoroutineScope()
    val ctrl = remember { LoopController() }
    var video by remember { mutableStateOf<VideoEntity?>(null) }
    val segments by remember(videoId) { repo.segments(videoId) }.collectAsState(initial = emptyList())
    var showSave by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var hideOverlay by remember { mutableStateOf(YouTubeOverlayHack.isEnabled(context)) }
    var aspect by remember { mutableStateOf<Float?>(null) }
    /** Until the shape is known the layout (and orientation) can't be picked. */
    var shapeKnown by remember { mutableStateOf(false) }
    var resumedAt by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(videoId) {
        video = repo.video(videoId)
        aspect = video?.aspect
        shapeKnown = aspect != null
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
        // Unknown shape (e.g. offline): treat as horizontal, the common case.
        if (aspect == null) aspect = repo.videoAspect(videoId)
        shapeKnown = true
    }
    // Every video plays fullscreen in the orientation of its shape; Back goes to the list.
    val vertical = aspect?.let { it < 1f } == true
    FullscreenWindowEffect(shapeKnown, vertical)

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

    val overflowMenu = @Composable {
        PlayerMenu(hideOverlay) {
            hideOverlay = !hideOverlay
            YouTubeOverlayHack.setEnabled(context, hideOverlay)
        }
    }
    val resumeNote = @Composable {
        resumedAt?.let { r ->
            // Wraps onto two lines in the narrow landscape strip.
            FlowRow(Modifier.padding(horizontal = 12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text("Resumed at ${fmt(r)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { ctrl.seek(0f); resumedAt = null }) { Text("Start over") }
            }
        }
    }
    val sections = @Composable { mod: Modifier, afterPick: () -> Unit ->
        SectionsList(
            segments,
            onLoop = { ctrl.loopSection(it); afterPick() },
            onDelete = { s -> scope.launch { repo.deleteSegment(s) } },
            modifier = mod,
        )
    }

    when {
        !shapeKnown -> Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            player(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        }
        vertical -> VerticalPlayer(
            title = video?.title.orEmpty(),
            player = { player(it) },
            aspect = aspect ?: (9f / 16f),
            controls = {
                resumeNote()
                FullscreenControls(ctrl, onSave = { showSave = true }, onExit = null, modifier = Modifier.fillMaxWidth())
            },
            menu = overflowMenu,
            sections = sections,
        )
        else -> HorizontalPlayer(
            title = video?.title.orEmpty(),
            player = { player(it) },
            aspect = aspect ?: (16f / 9f),
            controls = {
                resumeNote()
                FullscreenControls(ctrl, onSave = { showSave = true }, onExit = null, stacked = true, modifier = Modifier.fillMaxWidth())
            },
            menu = overflowMenu,
            sections = sections,
        )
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
private const val TAG = "Player"

/**
 * Vertical videos: fullscreen portrait is the player itself, so Back goes to the list. The
 * strip under the video is the top of a sheet; pulling it up shows the loops and sections.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VerticalPlayer(
    title: String,
    player: @Composable (Modifier) -> Unit,
    aspect: Float,
    controls: @Composable ColumnScope.() -> Unit,
    menu: @Composable () -> Unit,
    /** The list of loops; the callback runs after one is picked. */
    sections: @Composable (Modifier, () -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // Pulling the sheet down past the controls hides it, for an uncluttered practice view.
    val sheet = rememberBottomSheetScaffoldState(rememberStandardBottomSheetState(skipHiddenState = false))
    val expanded = sheet.bottomSheetState.targetValue == SheetValue.Expanded
    val hidden = sheet.bottomSheetState.targetValue == SheetValue.Hidden
    BackHandler(enabled = expanded) { scope.launch { sheet.bottomSheetState.partialExpand() } }
    // The collapsed sheet is exactly the controls strip; the video gets the rest of the screen.
    var peekPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val peek = with(density) { peekPx.toDp() }
    val screenHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    // The video grows into the space when the controls are hidden.
    val videoBottom by animateDpAsState(if (hidden) 0.dp else peek, label = "videoBottom")

    BottomSheetScaffold(
        scaffoldState = sheet,
        sheetPeekHeight = peek,
        sheetDragHandle = null,
        sheetShape = MaterialTheme.shapes.large.copy(bottomStart = CornerSize(0), bottomEnd = CornerSize(0)),
        containerColor = Color.Black,
        sheetContent = {
            Column(Modifier.fillMaxWidth().onSizeChanged { peekPx = it.height }) {
                Box(
                    Modifier.fillMaxWidth().clickable {
                        scope.launch { if (expanded) sheet.bottomSheetState.partialExpand() else sheet.bottomSheetState.expand() }
                    }.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(32.dp, 4.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape))
                }
                controls()
            }
            Column(Modifier.fillMaxWidth().height(screenHeight * 0.6f)) {
                HorizontalDivider()
                Row(Modifier.padding(start = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    menu()
                }
                // Picking a loop closes the sheet so the video is in view.
                sections(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    scope.launch { sheet.bottomSheetState.partialExpand() }
                }
            }
        },
    ) {
        Box(
            Modifier.fillMaxSize().padding(bottom = videoBottom).windowInsetsPadding(WindowInsets.displayCutout),
            contentAlignment = Alignment.Center,
        ) {
            player(Modifier.aspectRatio(aspect))
            // With the controls hidden, a tap anywhere on the video brings them back. (A swipe up
            // from the bottom edge is taken by the system to reveal its bars.)
            if (hidden) Box(
                Modifier.matchParentSize().clickable(interactionSource = null, indication = null) {
                    scope.launch { sheet.bottomSheetState.partialExpand() }
                },
            )
        }
    }
}

@Composable
private fun PlayerMenu(hideOverlay: Boolean, onToggleOverlay: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "More") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                text = { Text("Hide YouTube overlay") },
                trailingIcon = { Checkbox(hideOverlay, onCheckedChange = null) },
                onClick = { open = false; onToggleOverlay() },
            )
        }
    }
}

/** Saved loops and chapters; tapping one loops it. */
@Composable
private fun SectionsList(
    segments: List<SegmentEntity>,
    onLoop: (SegmentEntity) -> Unit,
    onDelete: (SegmentEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text("Loops and sections", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp, 8.dp))
        if (segments.isEmpty()) {
            Text(
                "No saved loops yet. Set one up with Revolution, then Save.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        segments.forEach { s ->
            key(s.id) {
                ListItem(
                    supportingContent = {
                        Text("${fmt(s.startSec)} – ${s.endSec?.let(::fmt) ?: "end"}  ·  ${if (s.source == "user") "saved loop" else "chapter"}")
                    },
                    trailingContent = {
                        if (s.source == "user") IconButton(onClick = { onDelete(s) }) { Icon(Icons.Default.Delete, "Delete") }
                    },
                    modifier = Modifier.clickable { onLoop(s) },
                ) { Text(s.label) }
            }
        }
    }
}

/**
 * Horizontal videos: fullscreen landscape is the player itself, so Back goes to the list. The
 * controls take the strip beside the video; scrolling the strip shows the loops and sections.
 */
@Composable
private fun HorizontalPlayer(
    title: String,
    player: @Composable (Modifier) -> Unit,
    aspect: Float,
    controls: @Composable ColumnScope.() -> Unit,
    menu: @Composable () -> Unit,
    sections: @Composable (Modifier, () -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    // Swiping the strip off to the right hides it; the video grows into the space as it goes.
    // `offset` is how far the strip has been pushed out, 0 (shown) to its full width (hidden).
    val stripWidth = 200.dp
    val density = LocalDensity.current
    val widthPx = with(density) { stripWidth.toPx() }
    val offset = remember { Animatable(0f) }
    val hidden = offset.targetValue >= widthPx
    val drag = rememberDraggableState { delta -> scope.launch { offset.snapTo((offset.value + delta).coerceIn(0f, widthPx)) } }
    fun settle(velocity: Float) = scope.launch {
        val hide = velocity > 800f || (velocity > -800f && offset.value > widthPx / 3)
        offset.animateTo(if (hide) widthPx else 0f)
    }

    // Black behind the camera cutout margin so it reads as part of the video frame.
    Surface(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.displayCutout)) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black), contentAlignment = Alignment.Center) {
                player(Modifier.aspectRatio(aspect))
                // With the strip hidden, a tap anywhere on the video brings it back.
                if (hidden) Box(
                    Modifier.matchParentSize().clickable(interactionSource = null, indication = null) {
                        scope.launch { offset.animateTo(0f) }
                    },
                )
            }
            Box(
                Modifier.width(stripWidth - with(density) { offset.value.toDp() }).fillMaxHeight().clipToBounds()
                    .draggable(drag, Orientation.Horizontal, onDragStopped = { v -> settle(v) }),
            ) {
                Column(
                    Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(stripWidth).fillMaxHeight()
                        .verticalScroll(scroll).padding(start = 8.dp),
                ) {
                    controls()
                    HorizontalDivider(Modifier.padding(top = 4.dp))
                    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f))
                        menu()
                    }
                    // Picking a loop scrolls back up to the controls.
                    sections(Modifier) { scope.launch { scroll.animateScrollTo(0) } }
                }
                // Handle on the strip's edge, like the sheet's on vertical videos.
                Box(
                    Modifier.align(Alignment.CenterStart).padding(start = 2.dp).size(4.dp, 32.dp)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape),
                )
            }
        }
    }
}
