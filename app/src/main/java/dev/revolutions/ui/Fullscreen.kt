package dev.revolutions.ui

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
 * the controls take the strip that's left: on a 9:19.5 phone, a 16:9 video in landscape leaves
 * a side strip, and a 9:16 video in portrait leaves a strip below. Nothing is drawn over the video.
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

/** Compact controls for the strip beside or below the video. Wraps to fit either shape. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullscreenControls(
    ctrl: LoopController,
    onSave: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    /** Narrow side strip (landscape): give the seek bar its own row. */
    stacked: Boolean = false,
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SeekBar(ctrl, onExit, stacked)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            when (ctrl.step) {
                RevolutionStep.Off -> {
                    Button(onClick = ctrl::start) {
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
                        OutlinedButton(onClick = { ctrl.chooseSpeed(r) }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(label) }
                    }
                    MiniNudge("A", ctrl.a, ctrl::nudgeA)
                    MiniNudge("B", ctrl.b, ctrl::nudgeB)
                    TextButton(onClick = ctrl::back) { Text("Back") }
                }
                RevolutionStep.Looping -> {
                    MiniNudge("A", ctrl.a, ctrl::nudgeA)
                    MiniNudge("B", ctrl.b, ctrl::nudgeB)
                    RateCycle(ctrl)
                    OutlinedButton(onClick = onSave) { Text("Save") }
                    FilledTonalButton(onClick = ctrl::stop) { Text("Stop") }
                }
            }
        }
    }
}

@Composable
private fun SeekBar(ctrl: LoopController, onExit: () -> Unit, stacked: Boolean) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val playPause = @Composable {
        IconButton(onClick = ctrl::togglePlay) {
            Icon(if (ctrl.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (ctrl.playing) "Pause" else "Play")
        }
    }
    val exit = @Composable { IconButton(onClick = onExit) { Icon(Icons.Default.FullscreenExit, "Exit fullscreen") } }
    val slider = @Composable { mod: Modifier ->
        Slider(
            value = dragging ?: ctrl.time,
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let(ctrl::seek); dragging = null },
            valueRange = 0f..ctrl.duration.coerceAtLeast(1f),
            modifier = mod,
        )
    }
    if (stacked) {
        Row(verticalAlignment = Alignment.CenterVertically) { playPause(); Spacer(Modifier.weight(1f)); exit() }
        slider(Modifier.fillMaxWidth())
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) { playPause(); slider(Modifier.weight(1f)); exit() }
    }
    val a = ctrl.a; val b = ctrl.b
    Text(
        fmt(dragging ?: ctrl.time) + if (ctrl.looping && a != null && b != null) "  ·  loop ${fmt(a)}–${fmt(b)}" else "",
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(start = 12.dp),
    )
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
