package dev.revolutions.ui

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants.PlaybackRate
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import dev.revolutions.BuildConfig
import dev.revolutions.data.SegmentEntity

/** The guided Revolution flow: set A, then B, then a speed, then loop until stopped. */
enum class RevolutionStep { Off, SetA, SetB, Speed, Looping }

/** Speeds offered in Revolution mode, slowest first. */
val LOOP_RATES = listOf(
    PlaybackRate.RATE_0_25 to "0.25×",
    PlaybackRate.RATE_0_5 to "0.5×",
    PlaybackRate.RATE_0_75 to "0.75×",
    PlaybackRate.RATE_1 to "1×",
)

/** Shortest loop allowed, in seconds; shorter ones jump back before the player settles. */
private const val MIN_LOOP_SEC = 0.3f
private const val NUDGE_SEC = 0.5f
/** When B is nudged, replay this much before it so the change is visible straight away. */
private const val B_PREVIEW_SEC = 1.5f
private const val TAG = "Revolution"

/**
 * Player and loop state. Lives outside the player listener so Compose can observe it.
 * Looping runs on the player's time updates (every 100 ms): once time passes B it seeks to A.
 */
class LoopController {
    var player: YouTubePlayer? = null
    var time by mutableFloatStateOf(0f)
    var duration by mutableFloatStateOf(0f)
    var playing by mutableStateOf(false)
    var rate by mutableStateOf(PlaybackRate.RATE_1)

    var step by mutableStateOf(RevolutionStep.Off)
        private set
    var a by mutableStateOf<Float?>(null)
        private set
    var b by mutableStateOf<Float?>(null)
        private set
    /** The saved loop being practised, if any; its use is recorded for the recent list. */
    var savedLoopId by mutableStateOf<Long?>(null)

    /** Looping is live from the speed step on, so nudges can be judged before picking a speed. */
    val looping get() = (step == RevolutionStep.Speed || step == RevolutionStep.Looping) && a != null && b != null
    val canSetB get() = a?.let { time >= it + MIN_LOOP_SEC } == true

    fun onTime(t: Float) {
        time = t
        val start = a ?: return
        val end = b ?: return
        if (looping && t >= end) {
            if (BuildConfig.DEBUG) Log.d(TAG, "loop jump at %.3f (B=%.3f, overshoot %.0f ms) -> A=%.3f".format(t, end, (t - end) * 1000, start))
            player?.seekTo(start)
        }
    }

    fun togglePlay() { if (playing) player?.pause() else player?.play() }
    fun seek(t: Float) { time = t; player?.seekTo(t) }
    fun changeRate(r: PlaybackRate) { rate = r; player?.setPlaybackRate(r) }

    fun start() {
        a = null; b = null; savedLoopId = null
        step = RevolutionStep.SetA
        player?.play()
    }

    fun setA() {
        a = time
        step = RevolutionStep.SetB
    }

    fun setB() {
        if (!canSetB) return
        b = time
        step = RevolutionStep.Speed
        replayFromA()
    }

    fun chooseSpeed(r: PlaybackRate) {
        changeRate(r)
        step = RevolutionStep.Looping
        replayFromA()
    }

    /** Loops a ready-made section: skips straight to choosing a speed. */
    fun loopSection(seg: SegmentEntity) {
        savedLoopId = seg.id.takeIf { seg.source == "user" }
        a = seg.startSec
        b = seg.endSec ?: duration.takeIf { it > seg.startSec + MIN_LOOP_SEC } ?: return
        step = RevolutionStep.Speed
        replayFromA()
    }

    /** Opens straight into looping a saved loop at [r] (from the recent list). */
    fun playSavedLoop(seg: SegmentEntity, r: PlaybackRate) {
        loopSection(seg)
        if (step == RevolutionStep.Speed) chooseSpeed(r)
    }

    fun back() {
        step = when (step) {
            RevolutionStep.SetB -> { a = null; RevolutionStep.SetA }
            RevolutionStep.Speed -> { b = null; RevolutionStep.SetB }
            RevolutionStep.Looping -> RevolutionStep.Speed
            else -> RevolutionStep.Off
        }
    }

    /** Leaves Revolution mode; the video keeps playing normally. A and B are kept for Save. */
    fun stop() { step = RevolutionStep.Off }

    fun nudgeA(sign: Int) {
        val current = a ?: return
        val max = (b ?: duration.takeIf { it > 0f } ?: Float.MAX_VALUE) - MIN_LOOP_SEC
        a = (current + sign * NUDGE_SEC).coerceIn(0f, max)
        if (looping) replayFromA()
    }

    fun nudgeB(sign: Int) {
        val current = b ?: return
        val min = (a ?: 0f) + MIN_LOOP_SEC
        val max = duration.takeIf { it > 0f } ?: Float.MAX_VALUE
        val next = (current + sign * NUDGE_SEC).coerceIn(min, max)
        b = next
        if (looping) seek(maxOf(a ?: 0f, next - B_PREVIEW_SEC))
    }

    private fun replayFromA() {
        seek(a ?: return)
        player?.play()
    }
}

/** The Revolution controls under the player; one panel per step. */
@Composable
fun RevolutionPanel(ctrl: LoopController, onSave: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (ctrl.step) {
            RevolutionStep.Off -> {
                Button(onClick = ctrl::start, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Loop, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Revolution")
                }
                RateChips(ctrl)
            }

            RevolutionStep.SetA -> {
                StepHeader(1, "Play or scrub to where the move starts.")
                Button(onClick = ctrl::setA, modifier = Modifier.fillMaxWidth()) { Text("Set A at ${fmt(ctrl.time)}") }
                TextButton(onClick = ctrl::stop) { Text("Cancel") }
            }

            RevolutionStep.SetB -> {
                StepHeader(2, "Let it play to where the move ends.")
                Nudge("A", ctrl.a, ctrl::nudgeA)
                Button(onClick = ctrl::setB, enabled = ctrl.canSetB, modifier = Modifier.fillMaxWidth()) {
                    Text("Set B at ${fmt(ctrl.time)}")
                }
                TextButton(onClick = ctrl::back) { Text("Back") }
            }

            RevolutionStep.Speed -> {
                StepHeader(3, "Pick a speed to start looping.")
                Nudge("A", ctrl.a, ctrl::nudgeA)
                Nudge("B", ctrl.b, ctrl::nudgeB)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LOOP_RATES.forEach { (r, label) ->
                        OutlinedButton(onClick = { ctrl.chooseSpeed(r) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp)) {
                            Text(label)
                        }
                    }
                }
                TextButton(onClick = ctrl::back) { Text("Back") }
            }

            RevolutionStep.Looping -> {
                val a = ctrl.a ?: 0f
                val b = ctrl.b ?: 0f
                Text(
                    "Looping ${fmt(a)} – ${fmt(b)}  ·  %.1f s".format(b - a),
                    style = MaterialTheme.typography.titleSmall,
                )
                Nudge("A", ctrl.a, ctrl::nudgeA)
                Nudge("B", ctrl.b, ctrl::nudgeB)
                RateChips(ctrl)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onSave, modifier = Modifier.weight(1f)) { Text("Save loop") }
                    FilledTonalButton(onClick = ctrl::stop, modifier = Modifier.weight(1f)) { Text("Stop") }
                }
            }
        }
    }
}

@Composable
private fun StepHeader(n: Int, text: String) {
    Column {
        Text("Step $n of 3", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RateChips(ctrl: LoopController) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LOOP_RATES.forEach { (r, label) ->
            FilterChip(ctrl.rate == r, { ctrl.changeRate(r) }, label = { Text(label, maxLines = 1) }, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun Nudge(label: String, value: Float?, nudge: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label  ${value?.let(::fmt) ?: "--"}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(96.dp))
        OutlinedButton(onClick = { nudge(-1) }) { Text("−0.5 s") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = { nudge(1) }) { Text("+0.5 s") }
    }
}

fun fmt(s: Float): String {
    val t = s.toInt()
    val tenths = ((s - t) * 10).toInt()
    return "%d:%02d.%d".format(t / 60, t % 60, tenths)
}
