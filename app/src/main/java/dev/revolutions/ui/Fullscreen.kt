package dev.revolutions.ui

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants.PlaybackRate
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Fullscreen practice mode (F9). The video gets as much of the screen as its shape allows and
 * the controls are a translucent bar over its bottom edge (see SheetPlayer in PlayerScreen.kt).
 */

/**
 * Hides the system bars and locks the orientation to the video's shape while [fullscreen].
 * Outside fullscreen the app is portrait-only (see the manifest): releasing the lock to
 * "unspecified" left the app stuck in landscape whenever the phone lay flat.
 */
// Phone-only for now: layouts are portrait, and Android 16+ ignores these locks on large
// screens anyway. Revisit with the tablet layout (#5).
@SuppressLint("SourceLockedOrientationActivity")
@Composable
fun FullscreenWindowEffect(fullscreen: Boolean, vertical: Boolean) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(fullscreen, vertical) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (fullscreen) {
            activity.requestedOrientation =
                if (vertical) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/**
 * Compact controls for the bar under the video. In portrait: seek row, time, then the
 * Revolution step's buttons. In landscape ([wide]) everything shares one wrapping row so the
 * bar stays short and the video big: the idle step fits on one line, busier steps wrap to two.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullscreenControls(
    ctrl: LoopController,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    /** Extra items for the end of the wide row (e.g. the "Resumed at" note). */
    extra: @Composable () -> Unit = {},
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    // While setting A and B the tutorial highlights the whole bar, so the seek bar and
    // play/pause stay usable for finding the spot.
    @Suppress("NAME_SHADOWING")
    val modifier = modifier.tutorialTarget(TutorialStep.SetA).tutorialTarget(TutorialStep.SetB)
    val a = ctrl.a; val b = ctrl.b
    val now = dragging ?: ctrl.time
    val timeText = (if (ctrl.frameMode) fmtFine(now) else fmt(now)) + if (ctrl.looping && a != null && b != null) "  ·  loop ${fmt(a)}–${fmt(b)}" else ""
    val slider = @Composable { mod: Modifier ->
        Slider(
            value = dragging ?: ctrl.time,
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let(ctrl::seek); dragging = null },
            valueRange = 0f..ctrl.duration.coerceAtLeast(1f),
            modifier = mod,
        )
    }
    val time = @Composable { mod: Modifier -> Text(timeText, style = MaterialTheme.typography.labelMedium, modifier = mod) }

    if (wide) {
        FlowRow(
            modifier.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            PlayPause(ctrl)
            slider(Modifier.weight(1f).widthIn(min = 260.dp))
            time(Modifier.padding(end = 6.dp))
            StepButtons(ctrl, onSave)
            extra()
        }
    } else {
        Column(modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { PlayPause(ctrl); slider(Modifier.weight(1f)) }
            time(Modifier.padding(start = 12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) { StepButtons(ctrl, onSave) }
        }
    }
}

@Composable
private fun PlayPause(ctrl: LoopController) {
    IconButton(onClick = ctrl::togglePlay) {
        Icon(if (ctrl.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (ctrl.playing) "Pause" else "Play")
    }
}

/** The current Revolution step's buttons; each is its own item in the surrounding flow row. */
@Composable
private fun StepButtons(ctrl: LoopController, onSave: () -> Unit) {
    when (ctrl.step) {
        RevolutionStep.Off -> {
            Button(onClick = ctrl::start, modifier = Modifier.tutorialTarget(TutorialStep.Revolution)) {
                Icon(Icons.Default.Loop, null)
                Spacer(Modifier.width(6.dp))
                Text("Revolution")
            }
            RateCycle(ctrl)
        }
        RevolutionStep.SetA -> {
            Button(onClick = ctrl::setA) { Text("Set A at ${fmt(ctrl.time)}") }
            TextButton(onClick = ctrl::stop) { Text("Cancel") }
        }
        RevolutionStep.SetB -> {
            MiniNudge("A", ctrl.a, ctrl::nudgeA)
            Button(onClick = ctrl::setB, enabled = ctrl.canSetB) { Text("Set B at ${fmt(ctrl.time)}") }
            TextButton(onClick = ctrl::back) { Text("Back") }
        }
        RevolutionStep.Speed -> {
            LOOP_RATES.forEach { (r, label) ->
                OutlinedButton(
                    onClick = { ctrl.chooseSpeed(r) },
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = if (r == PlaybackRate.RATE_0_5) Modifier.tutorialTarget(TutorialStep.Speed) else Modifier,
                ) { Text(label) }
            }
            // A and B stay together when the row wraps.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniNudge("A", ctrl.a, ctrl::nudgeA)
                MiniNudge("B", ctrl.b, ctrl::nudgeB)
            }
            TextButton(onClick = ctrl::back) { Text("Back") }
        }
        RevolutionStep.Looping -> if (ctrl.frameMode) {
            // Stepping frames: back and forward stay together when the row wraps.
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = { ctrl.stepFrame(-1) }) { Icon(Icons.Default.SkipPrevious, "Previous frame") }
                Text("Frame", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp))
                FilledTonalIconButton(onClick = { ctrl.stepFrame(1) }) { Icon(Icons.Default.SkipNext, "Next frame") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = ctrl::setAHere, enabled = ctrl.canSetAHere, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("A here") }
                OutlinedButton(onClick = ctrl::setBHere, enabled = ctrl.canSetBHere, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("B here") }
            }
            FilledTonalButton(onClick = ctrl::exitFrameMode) { Text("Done") }
        } else {
            // A and B stay together when the row wraps.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniNudge("A", ctrl.a, ctrl::nudgeA)
                MiniNudge("B", ctrl.b, ctrl::nudgeB)
            }
            RateCycle(ctrl)
            OutlinedButton(onClick = ctrl::enterFrameMode, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Frames") }
            OutlinedButton(onClick = onSave) { Text("Save") }
            FilledTonalButton(onClick = ctrl::stop) { Text("Stop") }
        }
    }
}

/** One chip that steps through the loop speeds; saves space over four chips. */
@Composable
private fun RateCycle(ctrl: LoopController) {
    val i = LOOP_RATES.indexOfFirst { it.first == ctrl.rate }.coerceAtLeast(0)
    AssistChip(
        onClick = { ctrl.changeRate(LOOP_RATES[(i + 1) % LOOP_RATES.size].first) },
        label = { Text("Speed ${LOOP_RATES[i].second}") },
    )
}

@Composable
private fun MiniNudge(label: String, value: Float?, nudge: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { nudge(-1) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("−0.5") }
        Text("$label ${value?.let(::fmt) ?: "--"}", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { nudge(1) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("+0.5") }
    }
}
