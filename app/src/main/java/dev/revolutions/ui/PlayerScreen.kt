package dev.revolutions.ui

import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.view.OrientationEventListener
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
import dev.revolutions.data.TrickGroup
import dev.revolutions.data.VideoEntity
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(
    repo: Repository,
    videoId: String,
    loopId: Long?,
    onBack: () -> Unit,
    /** Opens another video in place of this one (from the trick's other videos). */
    onOpenVideo: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // The mute button's choice is remembered across videos.
    val ctrl = remember {
        LoopController().apply { userMuted = context.getSharedPreferences(PLAYER_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MUTED, false) }
    }
    var video by remember { mutableStateOf<VideoEntity?>(null) }
    val segments by remember(videoId) { repo.segments(videoId) }.collectAsState(initial = emptyList())
    var showSave by remember { mutableStateOf(false) }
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
                ctrl.playSavedLoop(loop, Speed.fromKey(loop.lastRate) ?: Speed.X1)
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
    // The screen's orientation: the video's own at first, then whichever way the phone is turned.
    var turnedPortrait by remember(videoId) { mutableStateOf<Boolean?>(null) }
    val portrait = turnedPortrait ?: vertical
    FullscreenWindowEffect(shapeKnown, portrait)
    // The lock button beside speed keeps the screen as it is; remembered across videos.
    var rotationLocked by remember {
        mutableStateOf(context.getSharedPreferences(PLAYER_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ROTATION_LOCKED, false))
    }
    FollowPhoneRotation(enabled = shapeKnown && !rotationLocked) { turnedPortrait = it }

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
    val settings = LocalSettings.current
    ctrl.defaultSpeed = settings?.defaultSpeed
    ctrl.frameStep = settings?.frameStep ?: DEFAULT_FRAME_STEP
    ctrl.muteLoops = settings?.muteLoops == true
    LaunchedEffect(Unit) { tutorial?.onPlayerShown() }
    LaunchedEffect(ctrl.step) { tutorial?.onRevolutionStep(ctrl.step) }
    val tourStep = tutorial?.step
    // Paused for the frame buttons step, so the buttons it points at are there.
    LaunchedEffect(tourStep) { if (tourStep == TutorialStep.FrameButtons && ctrl.isPlaying) ctrl.togglePlay() }

    // Practising a saved loop moves it to the front of the recent list, with its speed.
    val savedLoopId = ctrl.savedLoopId
    LaunchedEffect(savedLoopId, ctrl.step, ctrl.speed) {
        if (savedLoopId != null && ctrl.step == RevolutionStep.Looping) repo.markLoopUsed(savedLoopId, ctrl.speed.key)
    }

    // Frame by frame "playing": one frame forward each second.
    LaunchedEffect(ctrl.frameMode, ctrl.frameAuto) {
        if (!ctrl.frameMode || !ctrl.frameAuto) return@LaunchedEffect
        while (true) {
            delay(FRAME_AUTO_MS)
            ctrl.stepFrames(1)
        }
    }

    // Keep the screen on for a whole practice session while a loop runs.
    val hostView = LocalView.current
    val looping = ctrl.looping
    DisposableEffect(looping) {
        hostView.keepScreenOn = looping
        onDispose { hostView.keepScreenOn = false }
    }

    // The YouTube app handles these links if it's installed; otherwise the browser. It picks up
    // at the current time; ours pauses so the two don't play over each other.
    val openInYouTube = {
        ctrl.player?.pause()
        val t = ctrl.time.toInt()
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.youtube.com/watch?v=$videoId&t=${t}s".toUri())) }
        Unit
    }

    val overflowMenu = @Composable {
        PlayerMenu(
            hideOverlay = hideOverlay,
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
    // The trick this video teaches, for its other videos under the loops.
    val trickIndex by repo.trickIndex.collectAsState()
    val trick = trickIndex?.trickOf(videoId)
    val elementIndex by repo.elementIndex.collectAsState()
    val sections = @Composable { mod: Modifier, afterPick: () -> Unit ->
        Column(mod) {
            SectionsList(
                segments,
                onLoop = { ctrl.loopSection(it); afterPick() },
                onDelete = { s -> scope.launch { repo.deleteSegment(s) } },
            )
            // A chapter's element jumps there, ready to loop with Revolution.
            PlayerElements(elementIndex, videoId, onSeek = { ctrl.seek(it); afterPick() })
            if (trick != null) TrickVideos(trick, videoId, onOpen = onOpenVideo)
        }
    }

    // Play/pause and the frame buttons live in the centre of the video, leaving the bar to the
    // seek bar. Only when YouTube's own controls take taps (no centre buttons) are they in the bar.
    val playInBar = !hideOverlay

    Box(Modifier.fillMaxSize()) {
        when {
            !shapeKnown -> Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                player(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            }
            // Fullscreen, controls in a bar over the video that pulls up for loops and sections,
            // or down to hide. The bar is laid out for the screen, not the video's shape.
            else -> SheetPlayer(
                title = video?.title.orEmpty(),
                favorite = video?.favorite == true,
                onToggleFavorite = {
                    video?.let { v ->
                        video = v.copy(favorite = !v.favorite)
                        scope.launch { repo.toggleFavorite(v.id) }
                    }
                },
                player = { player(it) },
                aspect = aspect ?: if (vertical) 9f / 16f else 16f / 9f,
                controls = {
                    if (portrait) {
                        resumeNote()
                        FullscreenControls(ctrl, onSave = { showSave = true }, playInBar = playInBar, modifier = Modifier.fillMaxWidth())
                    } else {
                        FullscreenControls(ctrl, onSave = { showSave = true }, wide = true, playInBar = playInBar, extra = { resumeNote() }, modifier = Modifier.fillMaxWidth())
                    }
                },
                menu = overflowMenu,
                onOpenInYouTube = openInYouTube,
                sections = sections,
                // Controls hide while playing, like a normal player. Not while paused (the user is
                // working the controls, e.g. stepping frames), not while setting A, B or the speed
                // (their buttons must be there at the right moment), and not during the tour.
                autoFade = ctrl.isPlaying && tourStep == null && !ctrl.pickingSpeed &&
                    (ctrl.step == RevolutionStep.Off || ctrl.step == RevolutionStep.Looping),
                // Only while YouTube's own controls are hidden; otherwise taps go to them.
                tapToPause = hideOverlay,
                playing = ctrl.isPlaying,
                onTogglePlay = ctrl::togglePlay,
                frameStep = ctrl.frameStep,
                // Short, so the corner buttons fit beside each other on a narrow phone.
                speedLabel = if (ctrl.speed == Speed.Frames) "Frames" else ctrl.speed.label,
                onSpeed = ctrl::openSpeedPicker,
                muted = ctrl.muted,
                onToggleMute = {
                    ctrl.toggleMute()
                    context.getSharedPreferences(PLAYER_PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_MUTED, ctrl.userMuted) }
                },
                rotationLocked = rotationLocked,
                onToggleRotationLock = {
                    rotationLocked = !rotationLocked
                    context.getSharedPreferences(PLAYER_PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_ROTATION_LOCKED, rotationLocked) }
                },
                onBack = onBack,
                stepAction = { RevolutionAction(ctrl) },
                playInBar = playInBar,
                // While setting up a loop the play button stays, to pause and step to the spot.
                holdCenter = tourStep != null || ctrl.step == RevolutionStep.SetA || ctrl.step == RevolutionStep.SetB ||
                    ctrl.step == RevolutionStep.Speed,
                onFrameButton = ctrl::frameButton,
                onSkip = ctrl::skip,
            )
        }
        if (ctrl.pickingSpeed) SpeedPicker(ctrl)
        ctrl.error?.let { e ->
            PlaybackError(
                e,
                onOpenInYouTube = openInYouTube,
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
                startSec = a!!, endSec = b, source = "user", createdAt = now, lastUsedAt = now, lastRate = ctrl.speed.key))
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
                                lastUsedAt = System.currentTimeMillis(), lastRate = ctrl.speed.key))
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
                    ctrl.applyMute()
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
/** While playing, the controls hide this long after the last touch. */
private const val HIDE_AFTER_MS = 5_000L
/** How long they take to fade out. */
private const val FADE_MS = 900
/** The centre play/pause button. */
private val PLAY_SIZE = 72.dp
private const val PLAYER_PREFS = "player"
private const val KEY_MIRROR = "mirror_video"
private const val KEY_ROTATION_LOCKED = "rotation_locked"
private const val KEY_MUTED = "muted"
private const val KEY_MIRROR_NOTICE_SEEN = "mirror_notice_seen"


/**
 * Calls [onTurned] (true = portrait) when the phone is physically turned the other way, so the
 * player can follow it. Only changes count: the way the phone is held when the video opens
 * doesn't override the video's own orientation. Respects the phone's auto-rotate setting.
 */
@Composable
private fun FollowPhoneRotation(enabled: Boolean, onTurned: (Boolean) -> Unit) {
    val context = LocalContext.current
    val current by rememberUpdatedState(onTurned)
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        var held: Boolean? = null
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return // lying flat
                // Within 30° of upright or upside down is portrait, of either side is landscape;
                // in between keeps the last, so a tilt near 45° doesn't flip back and forth.
                val now = when (degrees) {
                    in 0..30, in 150..210, in 330..359 -> true
                    in 60..120, in 240..300 -> false
                    else -> return
                }
                val autoRotate = android.provider.Settings.System.getInt(
                    context.contentResolver, android.provider.Settings.System.ACCELEROMETER_ROTATION, 1,
                ) == 1
                if (held != null && now != held && autoRotate) current(now)
                held = now
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }
}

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
    /** The heart in the top right corner, beside rotation lock and speed. */
    favorite: Boolean,
    onToggleFavorite: () -> Unit,
    player: @Composable (Modifier) -> Unit,
    aspect: Float,
    controls: @Composable ColumnScope.() -> Unit,
    menu: @Composable () -> Unit,
    /** Hands the video to the YouTube app at the current time, from a chip under the title. */
    onOpenInYouTube: () -> Unit,
    /** The list of loops; the callback runs after one is picked. */
    sections: @Composable (Modifier, () -> Unit) -> Unit,
    /** Hide the controls after a few idle seconds (while playing). */
    autoFade: Boolean,
    /** A tap on the video shows a centre play/pause button. */
    tapToPause: Boolean,
    playing: Boolean,
    onTogglePlay: () -> Unit,
    /** How many frames the frame buttons move, for their labels. */
    frameStep: Int,
    /** Back (-1) or forward (1) by [frameStep] frames, from the buttons beside the centre one while paused. */
    onFrameButton: (Int) -> Unit,
    /** Seconds to skip, from a double tap on either half of the video. */
    onSkip: (Float) -> Unit,
    /** The current speed, for the button over the top right of the video that opens the picker. */
    speedLabel: String,
    onSpeed: () -> Unit,
    /** The mute button, in the top right corner: the one control that never hides. */
    muted: Boolean,
    onToggleMute: () -> Unit,
    /** The screen stays as it is when the phone turns; toggled by the button beside speed. */
    rotationLocked: Boolean,
    onToggleRotationLock: () -> Unit,
    /** Back to the list, from the button over the top left (shown with the centre controls). */
    onBack: () -> Unit,
    /** Under the centre play button: Revolution, or the step's Set button; null while looping. */
    stepAction: (@Composable () -> Unit)?,
    /** Play/pause is in the bar too; if not, the tutorial points at the centre buttons. */
    playInBar: Boolean,
    /** Keep the centre buttons up (setting up a loop, or the tutorial pointing at them). */
    holdCenter: Boolean,
) {
    val scope = rememberCoroutineScope()
    // Pulling the sheet down past the controls hides it, for an uncluttered practice view.
    val sheet = rememberBottomSheetScaffoldState(rememberStandardBottomSheetState(skipHiddenState = false))
    val expanded = sheet.bottomSheetState.targetValue == SheetValue.Expanded
    val hidden = sheet.bottomSheetState.targetValue == SheetValue.Hidden
    // Pulled up, the sheet is a screen of its own, so the phone's back leaves the player for the
    // list (like the back button in the corner) rather than just lowering the sheet.
    BackHandler(enabled = expanded) { onBack() }
    // Pulled up, the sheet is an ordinary screen of lists: the phone's navigation buttons come
    // back with it, and go again when it's pulled down (the player is otherwise fullscreen).
    val activity = LocalActivity.current
    LaunchedEffect(expanded) {
        val window = activity?.window ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (expanded) bars.show(WindowInsetsCompat.Type.navigationBars()) else bars.hide(WindowInsetsCompat.Type.navigationBars())
    }
    // The collapsed sheet is exactly the controls bar.
    var peekPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val peek = with(density) { peekPx.toDp() }
    val screenHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }

    // When the centre play/pause button was last shown or used. While paused it stays, with the
    // frame buttons beside it, until a tap beside it. While playing it hides with the bar (below),
    // or on its own after a moment in the steps where the bar stays up.
    // Shown when the player opens, so play and Revolution are there from the start.
    var centerShownAt by remember { mutableStateOf<Long?>(System.nanoTime()) }
    LaunchedEffect(centerShownAt, playing, autoFade, holdCenter) {
        if (centerShownAt != null && playing && !autoFade && !holdCenter) { delay(HIDE_AFTER_MS); centerShownAt = null }
    }
    // Double-tap skips, shown in the middle for a moment. Quick repeats in the same direction add
    // up ("+10 s"); the total is kept while the label fades out.
    var skipShownAt by remember { mutableStateOf<Long?>(null) }
    var skipTotal by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(skipShownAt) { if (skipShownAt != null) { delay(800); skipShownAt = null } }

    // Like a normal video player: while playing, the bar, the speed button and the centre button
    // all hide 5 s after the last touch of any of them or the video; a tap brings them back.
    // Pausing brings them back and keeps them up.
    var lastTouch by remember { mutableLongStateOf(0L) }
    var faded by remember { mutableStateOf(false) }
    fun wake() { faded = false; lastTouch = System.nanoTime() }
    LaunchedEffect(autoFade, lastTouch, expanded) {
        if (!autoFade || expanded) { faded = false; return@LaunchedEffect }
        delay(HIDE_AFTER_MS)
        faded = true
        centerShownAt = null
    }
    val barAlpha by animateFloatAsState(if (faded) 0f else 1f, tween(FADE_MS), label = "barAlpha")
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
            // Beside the navigation buttons when they show in landscape (they sit at the side).
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))) {
                Column(
                    Modifier.alpha(barAlpha).pointerInput(Unit) {
                        // Any touch on the bar counts as activity (without consuming it).
                        awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); lastTouch = System.nanoTime() } }
                    },
                ) {
                    Column(Modifier.fillMaxWidth().onSizeChanged { peekPx = it.height }.tutorialTarget(TutorialStep.MoreVideos)) {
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
                    // Clear of the navigation buttons, which show while the sheet is up.
                    Column(Modifier.fillMaxWidth().height(screenHeight * 0.6f).windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) {
                        HorizontalDivider()
                        Row(Modifier.padding(start = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                            menu()
                        }
                        AssistChip(
                            onClick = onOpenInYouTube,
                            label = { Text("Open in YouTube") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(AssistChipDefaults.IconSize)) },
                            modifier = Modifier.padding(start = 16.dp),
                        )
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
        // Pinch to zoom into part of the video (two fingers; one finger works as before). Turning
        // the screen changes the video's size, which starts it over at normal size.
        val zoom = remember { VideoZoom() }
        val videoBounds = remember { arrayOf(Rect.Zero) }
        Box(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)
                .pinchToZoom(zoom) { videoBounds[0] },
            // Vertical videos sit at the top, so the bar mostly covers the black space below.
            contentAlignment = if (aspect < 1f) Alignment.TopCenter else Alignment.Center,
        ) {
            player(
                Modifier.aspectRatio(aspect)
                    .onPlaced { val b = it.boundsInParent(); if (b.size != videoBounds[0].size) zoom.reset(); videoBounds[0] = b }
                    .zoomedBy(zoom),
            )
            // A tap on the video toggles the controls: it shows the centre play/pause button (and,
            // while paused, the frame buttons beside it) and brings the bar back if it's hidden or
            // faded; a tap beside the buttons while they're showing fades them away. A double tap
            // on the left or right half skips back or forward. (A swipe up from the bottom edge is
            // taken by the system to reveal its bars.) With YouTube's controls showing, taps go to
            // them instead.
            // Everything on the video hides with the bar: nothing stays up once it has faded.
            // Not while the sheet is pulled up over the video.
            val centerVisible = tapToPause && !faded && !expanded && (centerShownAt != null || holdCenter)
            val controlsVisible = !faded && !hidden
            val centerShowing by rememberUpdatedState(centerVisible)
            // Setting up a loop (or on the tour), nothing hides: the Set button must stay in reach.
            val holding by rememberUpdatedState(holdCenter)
            if (tapToPause || hidden || faded) Box(
                Modifier.matchParentSize().pointerInput(tapToPause, expanded, hidden) {
                    detectTapGestures(
                        onTap = {
                            if (holding) {
                                wake()
                                if (hidden) scope.launch { sheet.bottomSheetState.partialExpand() }
                            } else if (centerShowing && !expanded) {
                                centerShownAt = null
                                faded = true
                            } else {
                                if (tapToPause) centerShownAt = System.nanoTime()
                                wake()
                                if (hidden) scope.launch { sheet.bottomSheetState.partialExpand() }
                            }
                        },
                        onDoubleTap = { at ->
                            val sec = if (at.x < size.width / 2) -SKIP_SEC else SKIP_SEC
                            onSkip(sec)
                            val adding = skipShownAt != null && skipTotal * sec > 0f
                            skipTotal = if (adding) skipTotal + sec else sec
                            skipShownAt = System.nanoTime()
                        },
                    )
                },
            )
            AnimatedVisibility(
                skipShownAt != null, enter = fadeIn(), exit = fadeOut(tween(FADE_MS)),
                // Just above play/pause, which sits in the middle.
                modifier = Modifier.align(Alignment.Center).offset(y = -(PLAY_SIZE / 2 + 40.dp)),
            ) {
                Text(
                    (if (skipTotal < 0f) "−" else "+") + "${kotlin.math.abs(skipTotal).toInt()} s",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), CircleShape).padding(horizontal = 24.dp, vertical = 12.dp),
                )
            }
            // Zoomed in: a way back to the whole picture, shown with the rest of the controls.
            AnimatedVisibility(
                zoom.zoomed && controlsVisible, enter = fadeIn(), exit = fadeOut(tween(FADE_MS)),
                // Under the back, rotation and speed buttons, so it never overlaps them.
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp),
            ) {
                FilledTonalButton(
                    onClick = { zoom.reset(); wake() },
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color.Black.copy(alpha = 0.6f), contentColor = Color.White),
                ) { Text("%.1f× · Reset zoom".format(zoom.scale)) }
            }
            // Play/pause in the middle of the screen, with the frame buttons either side when paused.
            AnimatedVisibility(centerVisible, enter = fadeIn(), exit = fadeOut(tween(FADE_MS)), modifier = Modifier.align(Alignment.Center)) {
                val colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = Color.Black.copy(alpha = 0.55f), contentColor = Color.White,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    if (!playing) FrameButton(-1, frameStep, large = true, onClick = { onFrameButton(-1); centerShownAt = System.nanoTime(); wake() },
                        modifier = Modifier.tutorialTarget(TutorialStep.FrameButtons))
                    FilledIconButton(
                        onClick = { onTogglePlay(); centerShownAt = System.nanoTime(); wake() },
                        modifier = Modifier.size(PLAY_SIZE).tutorialTarget(TutorialStep.FrameButtons),
                        colors = colors,
                    ) {
                        Icon(
                            if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (playing) "Pause" else "Play",
                            Modifier.size(40.dp),
                        )
                    }
                    if (!playing) FrameButton(
                        1, frameStep, large = true,
                        onClick = { onFrameButton(1); centerShownAt = System.nanoTime(); wake() },
                        modifier = Modifier.tutorialTarget(TutorialStep.FrameButtons),
                    )
                }
            }
            // Revolution or the step's button (Cancel or Back to its right), just under the play
            // button. With YouTube's controls taking taps there are no centre buttons, so it comes
            // and goes with the bar instead.
            if (stepAction != null) BoxWithConstraints(Modifier.matchParentSize()) {
                AnimatedVisibility(
                    if (tapToPause) centerVisible else controlsVisible,
                    enter = fadeIn(), exit = fadeOut(tween(FADE_MS)),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = maxHeight / 2 + PLAY_SIZE / 2 + 12.dp),
                ) {
                    Box(Modifier.pointerInput(Unit) {
                        // A touch here counts as activity, like the bar.
                        awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); wake(); centerShownAt = System.nanoTime() } }
                    }) { stepAction() }
                }
            }
            // The screen's top corners (out on the black bars beside a wide video, so they cover
            // less of it): speed on the right whenever the controls are, back on the left with
            // the centre ones.
            Box(Modifier.matchParentSize().padding(12.dp)) {
                // Also while the sheet is pulled up (the centre buttons hide then; back stays).
                AnimatedVisibility(
                    centerVisible || expanded, enter = fadeIn(), exit = fadeOut(tween(FADE_MS)),
                    modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)),
                ) {
                    FilledIconButton(
                        onClick = onBack,
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape).tutorialTarget(TutorialStep.Leave),
                        // Nearly solid: YouTube's title text sits under this corner.
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = 0.8f), contentColor = Color.White),
                    ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                }
                Row(
                    Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedVisibility(
                        centerVisible || controlsVisible, enter = fadeIn(), exit = fadeOut(tween(FADE_MS)),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilledIconButton(
                                onClick = { onToggleFavorite(); wake() },
                                modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = Color.Black.copy(alpha = 0.75f),
                                    contentColor = if (favorite) MaterialTheme.colorScheme.primary else Color.White,
                                ),
                            ) {
                                Icon(
                                    if (favorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                                    if (favorite) "Remove from favorites" else "Add to favorites",
                                )
                            }
                            RotationLockButton(rotationLocked, onClick = { onToggleRotationLock(); wake() }, modifier = Modifier.tutorialTarget(TutorialStep.RotationLock))
                            SpeedButton(
                                speedLabel,
                                onClick = { onSpeed(); wake() },
                                modifier = Modifier.tutorialTarget(TutorialStep.ChangeSpeed),
                            )
                        }
                    }
                    // Never hides, only dims with the rest. While they're hidden it doesn't bring them back.
                    val muteAlpha by animateFloatAsState(if (centerVisible || controlsVisible) 1f else 0.6f, tween(FADE_MS), label = "muteAlpha")
                    MuteButton(muted, onClick = { onToggleMute(); if (!faded) wake() }, modifier = Modifier.alpha(muteAlpha))
                }
            }
        }
    }
}

@Composable
private fun PlayerMenu(
    hideOverlay: Boolean,
    onToggleOverlay: () -> Unit,
    mirror: Boolean,
    onToggleMirror: () -> Unit,
) {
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

/**
 * The other videos of the trick this one teaches (from every channel), so another take on the
 * same trick is a tap away. Opening one replaces this video.
 */
@Composable
private fun TrickVideos(trick: TrickGroup, videoId: String, onOpen: (String) -> Unit) {
    val others = trick.videos.filter { it.video.id != videoId }
    Column(Modifier.padding(top = 8.dp, bottom = 16.dp)) {
        HorizontalDivider(Modifier.padding(bottom = 4.dp))
        Text("More ${trick.name}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp, 8.dp))
        if (others.isEmpty()) Text(
            "No other videos of this trick yet.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        others.forEach { vc ->
            key(vc.video.id) {
                MediaRow(vc.video.thumbnailUrl, vc.video.title, vc.channelTitle, onClick = { onOpen(vc.video.id) })
            }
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
