package dev.revolutions.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import kotlinx.coroutines.delay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.options.IFramePlayerOptions
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView
import android.util.Log
import androidx.compose.ui.graphics.graphicsLayer
import androidx.core.content.edit
import android.content.Context
import androidx.compose.ui.text.style.TextAlign
import androidx.core.net.toUri
import android.content.Intent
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
    var mirror by remember { mutableStateOf(context.getSharedPreferences(PLAYER_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MIRROR, false)) }
    var showMirrorNotice by remember { mutableStateOf(false) }
    fun setMirror(on: Boolean) {
        mirror = on
        context.getSharedPreferences(PLAYER_PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_MIRROR, on) }
    }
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
            key(hideOverlay) {
                // Left-handed mode (#6): mirror only the video; our controls are drawn separately.
                YouTubePlayer(videoId, ctrl, hideOverlay, modifier.graphicsLayer { scaleX = if (mirror) -1f else 1f })
            }
        }
    }

    // Save the position when leaving the player or when the app goes to the background.
    val savePosition = { if (ctrl.duration > 0f) repo.rememberPosition(videoId, ctrl.time, ctrl.duration) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { savePosition() }
    DisposableEffect(videoId) { onDispose { savePosition() } }
    // The "Resumed at" note stays until the user moves on: hiding it on a timer shifted the
    // Revolution button up under a finger that was reaching for it.
    LaunchedEffect(ctrl.step) { if (ctrl.step != RevolutionStep.Off) resumedAt = null }
    // The first-run tutorial follows along with the Revolution flow.
    val tutorial = LocalTutorial.current
    ctrl.defaultRate = LocalSettings.current?.defaultRate
    LaunchedEffect(Unit) { tutorial?.onPlayerShown() }
    LaunchedEffect(ctrl.step) { tutorial?.onRevolutionStep(ctrl.step) }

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
        PlayerMenu(
            hideOverlay,
            onToggleOverlay = {
                hideOverlay = !hideOverlay
                YouTubeOverlayHack.setEnabled(context, hideOverlay)
            },
            mirror = mirror,
            onToggleMirror = {
                val prefs = context.getSharedPreferences(PLAYER_PREFS, Context.MODE_PRIVATE)
                // Turning it on explains the known problems first, unless the user opted out.
                if (!mirror && !prefs.getBoolean(KEY_MIRROR_NOTICE_SEEN, false)) showMirrorNotice = true
                else setMirror(!mirror)
            },
        )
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

    Box(Modifier.fillMaxSize()) {
        when {
            !shapeKnown -> Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                player(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            }
            // Both shapes: fullscreen in their own orientation, controls in a bar over the video
            // that pulls up for loops and sections, or down to hide.
            else -> SheetPlayer(
                title = video?.title.orEmpty(),
                player = { player(it) },
                aspect = aspect ?: if (vertical) 9f / 16f else 16f / 9f,
                controls = {
                    if (vertical) {
                        resumeNote()
                        FullscreenControls(ctrl, onSave = { showSave = true }, modifier = Modifier.fillMaxWidth())
                    } else {
                        FullscreenControls(ctrl, onSave = { showSave = true }, wide = true, extra = { resumeNote() }, modifier = Modifier.fillMaxWidth())
                    }
                },
                menu = overflowMenu,
                sections = sections,
                // Not while stepping frames: the user is working the controls.
                autoFade = ctrl.step == RevolutionStep.Looping && !ctrl.frameMode,
                // Only while YouTube's own controls are hidden; otherwise taps go to them.
                tapToPause = hideOverlay,
                playing = ctrl.playing,
                onTogglePlay = ctrl::togglePlay,
            )
        }
        ctrl.error?.let { e ->
            PlaybackError(
                e,
                onOpenInYouTube = {
                    // The YouTube app handles these links if it's installed; otherwise the browser.
                    val t = ctrl.time.toInt()
                    context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.youtube.com/watch?v=$videoId&t=${t}s".toUri()))
                },
                onRetry = { ctrl.error = null; ctrl.player?.loadVideo(videoId, ctrl.time) },
            )
        }
    }

    if (showMirrorNotice) {
        MirrorNotice(
            onConfirm = { dontShowAgain ->
                showMirrorNotice = false
                if (dontShowAgain) context.getSharedPreferences(PLAYER_PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_MIRROR_NOTICE_SEEN, true) }
                setMirror(true)
            },
            onDismiss = { showMirrorNotice = false },
        )
    }

    if (showSave) {
        // Practising a saved loop: offer to update it rather than save a duplicate.
        val existing = segments.firstOrNull { it.id == ctrl.savedLoopId && it.source == "user" }
        var label by remember { mutableStateOf(existing?.label.orEmpty()) }
        val a = ctrl.a; val b = ctrl.b
        val valid = a != null && b != null && b > a
        fun saveNew() = scope.launch {
            if (!valid) return@launch
            val now = System.currentTimeMillis()
            val id = repo.saveSegment(SegmentEntity(videoId = videoId, label = label.ifBlank { "Loop" },
                startSec = a!!, endSec = b, source = "user", createdAt = now, lastUsedAt = now, lastRate = ctrl.rate.name))
            ctrl.savedLoopId = id
        }
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text("Save loop ${fmt(a ?: 0f)} – ${fmt(b ?: 0f)}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (existing != null) {
                        Text(
                            "You're practising “${existing.label}” (${fmt(existing.startSec)} – ${existing.endSec?.let(::fmt) ?: "end"}). " +
                                "Update it, or keep it and save this as a new loop.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    OutlinedTextField(label, { label = it }, singleLine = true, placeholder = { Text("e.g. Trapeze catch") })
                }
            },
            confirmButton = {
                if (existing != null) {
                    TextButton(onClick = {
                        showSave = false
                        if (valid) scope.launch {
                            repo.updateSegment(existing.copy(label = label.ifBlank { existing.label }, startSec = a!!, endSec = b,
                                lastUsedAt = System.currentTimeMillis(), lastRate = ctrl.rate.name))
                        }
                    }) { Text("Update") }
                } else {
                    TextButton(onClick = { showSave = false; saveNew() }) { Text("Save") }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showSave = false }) { Text("Cancel") }
                    if (existing != null) TextButton(onClick = { showSave = false; saveNew() }) { Text("Save as new") }
                }
            },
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
                override fun onError(youTubePlayer: YouTubePlayer, error: PlayerConstants.PlayerError) {
                    Log.w(TAG, "player error $error for $videoId")
                    ctrl.error = error
                }
                override fun onStateChange(youTubePlayer: YouTubePlayer, state: PlayerConstants.PlayerState) {
                    if (BuildConfig.DEBUG) Log.d(TAG, "state $state at %.3f".format(ctrl.time))
                    ctrl.onState(state)
                }
            }
            // controls(0) hides the classic control bar, but YouTube's mobile embed still shows
            // its own control layer after every seek; YouTubeOverlayHack hides that when enabled.
            // Our own controls sit in the bar over the video.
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

private const val TAG = "Player"
private const val PLAYER_PREFS = "player"
private const val KEY_MIRROR = "mirror_video"
private const val KEY_MIRROR_NOTICE_SEEN = "mirror_notice_seen"


/**
 * Fullscreen is the player itself, so Back goes to the list. The controls are a translucent
 * bar over the bottom of the video, and the top of a sheet: pull it up for the loops and
 * sections, pull it down to hide it. While a loop runs the bar fades out after a few seconds
 * without a touch; a tap on the video (or where the bar was) brings it back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetPlayer(
    title: String,
    player: @Composable (Modifier) -> Unit,
    aspect: Float,
    controls: @Composable ColumnScope.() -> Unit,
    menu: @Composable () -> Unit,
    /** The list of loops; the callback runs after one is picked. */
    sections: @Composable (Modifier, () -> Unit) -> Unit,
    /** Fade the bar out after a few idle seconds (while looping). */
    autoFade: Boolean,
    /** A tap on the video shows a centre play/pause button. */
    tapToPause: Boolean,
    playing: Boolean,
    onTogglePlay: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // Pulling the sheet down past the controls hides it, for an uncluttered practice view.
    val sheet = rememberBottomSheetScaffoldState(rememberStandardBottomSheetState(skipHiddenState = false))
    val expanded = sheet.bottomSheetState.targetValue == SheetValue.Expanded
    val hidden = sheet.bottomSheetState.targetValue == SheetValue.Hidden
    BackHandler(enabled = expanded) { scope.launch { sheet.bottomSheetState.partialExpand() } }
    // The collapsed sheet is exactly the controls bar.
    var peekPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val peek = with(density) { peekPx.toDp() }
    val screenHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }

    // When the centre play/pause button was last shown or used; it fades out after a moment.
    var centerShownAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(centerShownAt) { if (centerShownAt != null) { delay(2_500); centerShownAt = null } }

    // Fading while looping: restarts on every touch of the bar or the video.
    var lastTouch by remember { mutableLongStateOf(0L) }
    var faded by remember { mutableStateOf(false) }
    fun wake() { faded = false; lastTouch = System.nanoTime() }
    LaunchedEffect(autoFade, lastTouch, expanded) {
        if (!autoFade || expanded) { faded = false; return@LaunchedEffect }
        delay(3_000)
        faded = true
    }
    val barAlpha by animateFloatAsState(if (faded) 0f else 1f, tween(600), label = "barAlpha")
    // Darker when pulled up, so the list reads well over the video.
    val scrim by animateFloatAsState(if (expanded) 0.9f else 0.6f, label = "scrim")

    BottomSheetScaffold(
        scaffoldState = sheet,
        sheetPeekHeight = peek,
        sheetDragHandle = null,
        // Full width in landscape too (the default caps sheets at 640 dp).
        sheetMaxWidth = Dp.Unspecified,
        sheetShape = MaterialTheme.shapes.large.copy(bottomStart = CornerSize(0), bottomEnd = CornerSize(0)),
        containerColor = Color.Black,
        // Over the video: a dark scrim with white text, whatever the app theme. (With a
        // translucent colour the sheet can't infer its content colour and falls back to black.)
        sheetContainerColor = Color.Black.copy(alpha = scrim * barAlpha),
        sheetContentColor = Color.White,
        sheetShadowElevation = 0.dp,
        sheetContent = {
            Box {
                Column(
                    Modifier.alpha(barAlpha).pointerInput(Unit) {
                        // Any touch on the bar counts as activity (without consuming it).
                        awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); lastTouch = System.nanoTime() } }
                    },
                ) {
                    Column(Modifier.fillMaxWidth().onSizeChanged { peekPx = it.height }) {
                        Box(
                            Modifier.fillMaxWidth().clickable {
                                scope.launch { if (expanded) sheet.bottomSheetState.partialExpand() else sheet.bottomSheetState.expand() }
                            }.padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(32.dp, 4.dp).background(Color.White.copy(alpha = 0.4f), CircleShape))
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
                }
                // Faded out: a touch where the bar was brings it back rather than pressing an
                // invisible button.
                if (faded) Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null) { wake() })
            }
        },
    ) {
        Box(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout),
            // Vertical videos sit at the top, so the bar mostly covers the black space below.
            contentAlignment = if (aspect < 1f) Alignment.TopCenter else Alignment.Center,
        ) {
            player(Modifier.aspectRatio(aspect))
            // A tap on the video toggles the controls: it shows the centre play/pause button for a
            // moment and brings the bar back if it's hidden or faded; a tap beside the button
            // while it's showing fades both away. (A swipe up from the bottom edge is taken by the
            // system to reveal its bars.) With YouTube's controls showing, taps go to them instead.
            if (tapToPause || hidden || faded) Box(
                Modifier.matchParentSize().clickable(interactionSource = null, indication = null) {
                    if (tapToPause && centerShownAt != null && !expanded) {
                        centerShownAt = null
                        faded = true
                    } else {
                        if (tapToPause) centerShownAt = System.nanoTime()
                        wake()
                        if (hidden) scope.launch { sheet.bottomSheetState.partialExpand() }
                    }
                },
            )
            AnimatedVisibility(
                tapToPause && centerShownAt != null, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                FilledIconButton(
                    onClick = { onTogglePlay(); centerShownAt = System.nanoTime(); wake() },
                    modifier = Modifier.size(72.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.55f), contentColor = Color.White,
                    ),
                ) {
                    Icon(
                        if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (playing) "Pause" else "Play",
                        Modifier.size(40.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerMenu(hideOverlay: Boolean, onToggleOverlay: () -> Unit, mirror: Boolean, onToggleMirror: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "More") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                text = { Text("Mirror video (left-handed)") },
                trailingIcon = { Checkbox(mirror, onCheckedChange = null) },
                onClick = { open = false; onToggleMirror() },
            )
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
 * Shown over the player when YouTube won't play the video here, most often because the creator
 * has turned off embedding. The video can still be watched in the YouTube app.
 */
@Composable
private fun PlaybackError(error: PlayerConstants.PlayerError, onOpenInYouTube: () -> Unit, onRetry: () -> Unit) {
    val (message, canRetry) = when (error) {
        // YouTube reports private and removed videos this way too, so don't blame the creator.
        PlayerConstants.PlayerError.VIDEO_NOT_PLAYABLE_IN_EMBEDDED_PLAYER ->
            "YouTube won't play this video inside other apps. The creator may have turned that off, or the video may be private or removed." to false
        PlayerConstants.PlayerError.REQUEST_MISSING_HTTP_REFERER ->
            "YouTube refused to play this video here." to false
        PlayerConstants.PlayerError.VIDEO_NOT_FOUND ->
            "This video is private or has been removed." to false
        else -> "The video couldn't be played." to true
    }
    Box(
        // Covers the controls too: they can't do anything without a playing video.
        // Solid, so YouTube's own error text underneath doesn't show through.
        Modifier.fillMaxSize().background(Color.Black).clickable(interactionSource = null, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 360.dp).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(message, color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Button(onClick = onOpenInYouTube) { Text("Open in YouTube") }
            if (canRetry) TextButton(onClick = onRetry) { Text("Try again") }
        }
    }
}

/** Shown before mirroring is turned on: what flips along with the video. */
@Composable
private fun MirrorNotice(onConfirm: (dontShowAgain: Boolean) -> Unit, onDismiss: () -> Unit) {
    var dontShowAgain by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mirror video") },
        text = {
            Column {
                // The notes scroll when the dialog is short (landscape); the checkbox stays in view.
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Flips the video so right-handed tutorials look left-handed. Your controls stay as they are.")
                    Text("Known problems:", style = MaterialTheme.typography.titleSmall)
                    Text("•  YouTube's captions read backwards.")
                    Text("•  Text in the video itself, like titles and logos, reads backwards.")
                    Text("•  With \"Hide YouTube overlay\" off, YouTube's own controls are mirrored too.")
                }
                Row(
                    Modifier.fillMaxWidth().clickable { dontShowAgain = !dontShowAgain },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(dontShowAgain, onCheckedChange = { dontShowAgain = it })
                    Text("Don't show this again")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(dontShowAgain) }) { Text("Mirror") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
