package dev.revolutions.ui

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.ScreenLockRotation
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import dev.revolutions.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Fullscreen practice mode (F9). The video gets as much of the screen as its shape allows and
 * the controls are a translucent bar over its bottom edge (see SheetPlayer in PlayerScreen.kt).
 */

/**
 * Hides the system bars and locks the orientation to [portrait] or landscape while [fullscreen]
 * (the video's shape at first, then however the phone is turned; see FollowPhoneRotation).
 * Outside fullscreen the app turns with the device (respecting auto-rotate), so leaving the
 * player releases the lock rather than forcing portrait. A phone lying flat keeps whichever way
 * the player last had it until it's tilted; the menus work either way.
 */
/** The player that last set the screen up (see [FullscreenWindowEffect]). */
private var fullscreenOwner: Any? = null

@SuppressLint("SourceLockedOrientationActivity")
@Composable
fun FullscreenWindowEffect(fullscreen: Boolean, portrait: Boolean) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(fullscreen, portrait) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        // Opening one video from another replaces the player, and the old one can be disposed
        // after the new one has set the screen up; only the newest may put it back.
        val token = Any()
        fullscreenOwner = token
        if (fullscreen) {
            activity.requestedOrientation =
                if (portrait) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (fullscreenOwner === token) {
                fullscreenOwner = null
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                bars.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

/**
 * Compact controls for the bar under the video: play/pause (unless [playInBar] is false, when the
 * centre buttons on the video do it), the seek bar and the time, and Save while looping. During
 * Revolution a second row keeps one shape through every step (see [RevolutionRow]). [wide] is
 * landscape: the time sits beside the seek bar rather than under it.
 */
@Composable
fun FullscreenControls(
    ctrl: LoopController,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    playInBar: Boolean = true,
    /** Extra items for the end of the wide row (e.g. the "Resumed at" note). */
    extra: @Composable () -> Unit = {},
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    // While setting A and B the tutorial highlights the whole bar, so the seek bar and
    // play/pause stay usable for finding the spot.
    @Suppress("NAME_SHADOWING")
    val modifier = modifier.tutorialTarget(TutorialStep.SetA).tutorialTarget(TutorialStep.SetB)
    val now = dragging ?: ctrl.time
    // The time alone; during Revolution the A and B panels show the loop's ends.
    val timeText = if (ctrl.frameMode) fmtFine(now) else fmt(now)
    val time = @Composable { mod: Modifier -> Text(timeText, style = MaterialTheme.typography.labelMedium, modifier = mod) }
    val inlineEnds = ctrl.step == RevolutionStep.SetB || ctrl.step == RevolutionStep.Speed || ctrl.step == RevolutionStep.Looping

    Column(modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (playInBar) PlayPause(ctrl) else Spacer(Modifier.width(8.dp))
            Slider(
                value = dragging ?: ctrl.time,
                onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let(ctrl::seek); dragging = null },
                valueRange = 0f..ctrl.duration.coerceAtLeast(1f),
                modifier = Modifier.weight(1f),
            )
            if (wide) time(Modifier.padding(horizontal = 6.dp))
            // Landscape, from setting B on: the panels join this row, keeping the bar to one line
            // so the step's button under the centre play button (Set B, Stop) stays clear of it.
            if (wide && inlineEnds) {
                LoopEnd("A", ctrl.a, ctrl::nudgeA)
                if (ctrl.step != RevolutionStep.SetB) {
                    Spacer(Modifier.width(8.dp))
                    LoopEnd("B", ctrl.b, ctrl::nudgeB)
                }
            }
            if (ctrl.step == RevolutionStep.Looping) {
                Spacer(Modifier.width(8.dp))
                OutlinedIconButton(onClick = onSave) { Icon(Icons.Default.BookmarkAdd, "Save loop") }
            }
            if (wide) extra()
        }
        if (!wide) time(Modifier.padding(start = 12.dp))
        if (ctrl.step != RevolutionStep.Off && !(wide && inlineEnds)) RevolutionRow(ctrl)
    }
}

/**
 * The Revolution steps' row in the bar, the same shape in every step so nothing jumps as the
 * loop is set up: A's panel centred in the left half, B's in the right half (each once it's
 * set). The step's own button (Set A, Set B, Stop) and its Cancel or Back are on the video,
 * under the play button (see [RevolutionAction]). In landscape the panels join the seek bar's
 * row instead.
 */
@Composable
private fun RevolutionRow(ctrl: LoopController) {
    val step = ctrl.step
    if (step == RevolutionStep.SetA) return
    val looping = step == RevolutionStep.Looping
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            LoopEnd("A", ctrl.a, ctrl::nudgeA)
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (step == RevolutionStep.Speed || looping) LoopEnd("B", ctrl.b, ctrl::nudgeB)
        }
    }
}

/**
 * The Revolution button under the centre play button, which becomes each step's button in the
 * same spot: Revolution, then Set A, then Set B, with Cancel or Back to its right. Nothing once
 * looping (Stop is in the bar).
 */
@Composable
fun RevolutionAction(ctrl: LoopController) {
    val secondary = @Composable { label: String, onClick: () -> Unit ->
        // Dark, so it reads over the video.
        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(containerColor = Color.Black.copy(alpha = 0.6f), contentColor = Color.White),
            contentPadding = PaddingValues(horizontal = 20.dp),
        ) { Text(label) }
    }
    when (ctrl.step) {
        RevolutionStep.Off -> BesideCentre({ RevolutionButton(onClick = ctrl::start) })
        RevolutionStep.SetA -> BesideCentre(
            { SetButton("Set A", ctrl.time, onClick = ctrl::setA, modifier = Modifier.tutorialTarget(TutorialStep.SetA)) },
            { secondary("Cancel", ctrl::stop) },
        )
        RevolutionStep.SetB -> BesideCentre(
            { SetButton("Set B", ctrl.time, onClick = ctrl::setB, enabled = ctrl.canSetB, modifier = Modifier.tutorialTarget(TutorialStep.SetB)) },
            { secondary("Back", ctrl::back) },
        )
        // The speed picker opens by itself (and from the speed button if closed).
        RevolutionStep.Speed -> secondary("Back", ctrl::back)
        // Stop takes the same spot too, so the flow's one button goes Revolution, A, B, Stop.
        RevolutionStep.Looping -> BesideCentre({ StopButton(onClick = ctrl::stop) })
    }
}

/** Ends the loop (and puts back the speed from before it). */
@Composable
private fun StopButton(onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = Modifier.tutorialTarget(TutorialStep.Looping).widthIn(min = 160.dp).heightIn(min = 52.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 20.dp),
    ) {
        Icon(Icons.Default.Stop, null, Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text("Stop", style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * [main] centred, with [side] just to its right. The layout is as wide on the left as on the
 * right, so [main] stays centred under the play button whatever [side] is (or without one).
 */
@Composable
private fun BesideCentre(main: @Composable () -> Unit, side: (@Composable () -> Unit)? = null) {
    Layout(content = { main(); side?.invoke() }) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val m = measurables[0].measure(loose)
        val sd = measurables.getOrNull(1)?.measure(loose)
        val gap = 12.dp.roundToPx()
        val reach = sd?.let { gap + it.width } ?: 0
        val width = m.width + 2 * reach
        val height = maxOf(m.height, sd?.height ?: 0)
        layout(width, height) {
            m.place(reach, (height - m.height) / 2)
            sd?.place(reach + m.width + gap, (height - sd.height) / 2)
        }
    }
}

/** "Set A" or "Set B" with the time it would set underneath, the same size as Revolution. */
@Composable
private fun SetButton(label: String, time: Float, onClick: () -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.widthIn(min = 160.dp).heightIn(min = 52.dp),
        // Disabled, it still has to read over the video.
        colors = ButtonDefaults.buttonColors(disabledContainerColor = Color.Black.copy(alpha = 0.6f), disabledContentColor = Color.White.copy(alpha = 0.5f)),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(fmt(time), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Starts Revolution: under the centre play button on the video, with the app's yoyo icon. */
@Composable
fun RevolutionButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick, modifier = modifier.tutorialTarget(TutorialStep.Revolution).widthIn(min = 160.dp).heightIn(min = 52.dp),
        contentPadding = PaddingValues(start = 8.dp, end = 20.dp),
    ) {
        Icon(painterResource(R.drawable.ic_launcher_monochrome), null, Modifier.size(40.dp))
        Text("Revolution", style = MaterialTheme.typography.titleMedium)
    }
}

/** Play/pause; while paused, flanked by the frame buttons. */
@Composable
private fun PlayPause(ctrl: LoopController) {
    val playing = ctrl.isPlaying
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!playing) FrameButton(-1, ctrl.frameStep, onClick = { ctrl.frameButton(-1) })
        IconButton(onClick = ctrl::togglePlay, modifier = Modifier.tutorialTarget(TutorialStep.FrameButtons)) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pause" else "Play")
        }
        if (!playing) FrameButton(1, ctrl.frameStep, onClick = { ctrl.frameButton(1) })
    }
}

/**
 * Moves [frames] frames back ([sign] -1) or forward (1). Says so in words, "+10 frames", since
 * no icon reads as "frame" (skip icons look like next track).
 */
@Composable
fun FrameButton(sign: Int, frames: Int, onClick: () -> Unit, modifier: Modifier = Modifier, large: Boolean = false) {
    val desc = (if (sign < 0) "Back " else "Forward ") + if (frames == 1) "1 frame" else "$frames frames"
    val content = @Composable {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                (if (sign < 0) "−" else "+") + frames,
                style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                if (frames == 1) "frame" else "frames",
                style = if (large) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall,
            )
        }
    }
    val m = modifier.semantics(mergeDescendants = true) { contentDescription = desc }
    if (large) FilledIconButton(
        onClick = onClick, modifier = m.size(64.dp),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = 0.55f), contentColor = Color.White),
    ) { content() }
    else IconButton(onClick = onClick, modifier = m.size(52.dp)) { content() }
}

/**
 * Turns following the phone's rotation off or on (top right, beside speed). Locked, it's lit
 * so the state is clear at a glance.
 */
@Composable
fun RotationLockButton(locked: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledIconButton(
        onClick = onClick,
        modifier = modifier.border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = if (locked) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.7f),
            contentColor = if (locked) MaterialTheme.colorScheme.onPrimary else Color.White,
        ),
    ) {
        Icon(
            if (locked) Icons.Default.ScreenLockRotation else Icons.Default.ScreenRotation,
            if (locked) "Rotation locked. Tap to follow the phone's rotation" else "Follows the phone's rotation. Tap to lock",
        )
    }
}

/** Mutes the video, in the top right corner. It stays when the other controls hide. */
@Composable
fun MuteButton(muted: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledIconButton(
        onClick = onClick,
        modifier = modifier.border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = 0.75f), contentColor = Color.White),
    ) {
        Icon(if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, if (muted) "Unmute" else "Mute")
    }
}

/** The current speed, over the top right of the video; opens the speed picker. */
@Composable
fun SpeedButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.7f),
        contentColor = Color.White,
        // Reads on the black bars beside a wide video as well as on the video.
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
        modifier = modifier.heightIn(min = 40.dp).semantics { contentDescription = "Speed $label" },
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Speed, null, Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * The speed picker, over the whole player. Drawn in the app's own window (not a popup) so the
 * tutorial can point at its rows. A tap outside or Back closes it.
 */
@Composable
fun SpeedPicker(ctrl: LoopController) {
    BackHandler(onBack = ctrl::closeSpeedPicker)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f))
            .clickable(interactionSource = null, indication = null, onClick = ctrl::closeSpeedPicker),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            // Swallows taps so they don't close the picker.
            modifier = Modifier.padding(24.dp).widthIn(min = 260.dp, max = 360.dp)
                .clickable(interactionSource = null, indication = null) {},
        ) {
            Column(Modifier.padding(vertical = 16.dp).verticalScroll(rememberScrollState()).selectableGroup()) {
                Text("Speed", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                Speed.entries.forEach { s ->
                    val target = when (s) {
                        Speed.X0_5 -> Modifier.tutorialTarget(TutorialStep.Speed)
                        else -> Modifier
                    }
                    Row(
                        target.fillMaxWidth().heightIn(min = 52.dp)
                            .selectable(ctrl.speed == s, onClick = { ctrl.pickSpeed(s) }, role = Role.RadioButton)
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(ctrl.speed == s, onClick = null)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(s.label, style = MaterialTheme.typography.bodyLarge)
                            if (s == Speed.Frames) Text(
                                "One frame a second. Pause to step ${ctrl.frameStep} at a time.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One end of the loop on its own tinted panel: nudge buttons either side of its time. */
@Composable
private fun LoopEnd(label: String, value: Float?, nudge: (Int) -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = Color.White.copy(alpha = 0.12f), contentColor = Color.White) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NudgeButton("−0.5", "Move $label 0.5 s earlier") { nudge(-1) }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(min = 52.dp)) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
                    Text(value?.let(::fmt) ?: "--", style = MaterialTheme.typography.labelLarge)
                }
                NudgeButton("+0.5", "Move $label 0.5 s later") { nudge(1) }
            }
        }
    }
}

/** A compact text button for nudging A or B; narrower than a TextButton's 58 dp minimum. */
@Composable
private fun NudgeButton(text: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(width = 44.dp, height = 44.dp).clip(CircleShape)
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
}

