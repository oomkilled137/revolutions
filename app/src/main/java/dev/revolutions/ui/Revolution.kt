package dev.revolutions.ui

import android.util.Log
import androidx.compose.runtime.*
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants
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
/**
 * One frame step. YouTube's player doesn't report the frame rate, so this assumes 30 fps, the
 * common rate for tutorials; on a 60 fps video each step moves two frames.
 */
const val FRAME_SEC = 1f / 30f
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
    /** Set when YouTube refuses or fails to play the video. */
    var error by mutableStateOf<PlayerConstants.PlayerError?>(null)

    private var _step by mutableStateOf(RevolutionStep.Off)
    var step: RevolutionStep
        get() = _step
        private set(value) {
            _step = value
            // Frame mode belongs to the Looping step; Back, Stop or a new loop ends it.
            if (value != RevolutionStep.Looping) frameMode = false
        }
    var a by mutableStateOf<Float?>(null)
        private set
    var b by mutableStateOf<Float?>(null)
        private set
    /** The saved loop being practised, if any; its use is recorded for the recent list. */
    var savedLoopId by mutableStateOf<Long?>(null)
    /** From Settings: loops start at this speed once B is set; null asks each time. */
    var defaultRate: PlaybackRate? = null
    /**
     * Frame-by-frame mode, while looping: the video is paused and steps one frame at a time
     * between A and B (wrapping at either end), so a catch or landing can be studied and A or B
     * set on the exact frame. Playing again, or leaving the Looping step, ends it.
     */
    var frameMode by mutableStateOf(false)
        private set

    /** Looping is live from the speed step on, so nudges can be judged before picking a speed. */
    val looping get() = (step == RevolutionStep.Speed || step == RevolutionStep.Looping) && a != null && b != null
    val canSetB get() = a?.let { time >= it + MIN_LOOP_SEC } == true

    fun onTime(t: Float) {
        // Paused on a frame the time is ours: a late update from before the pause mustn't undo a step.
        if (frameMode) return
        time = t
        val start = a ?: return
        val end = b ?: return
        if (looping && t >= end) {
            if (BuildConfig.DEBUG) Log.d(TAG, "loop jump at %.3f (B=%.3f, overshoot %.0f ms) -> A=%.3f".format(t, end, (t - end) * 1000, start))
            player?.seekTo(start)
        }
    }

    fun togglePlay() {
        if (frameMode) exitFrameMode()
        else if (playing) player?.pause() else player?.play()
    }

    /** From the player's state changes. Playback started elsewhere (YouTube's own controls) ends frame mode. */
    fun onState(state: PlayerConstants.PlayerState) {
        playing = state == PlayerConstants.PlayerState.PLAYING || state == PlayerConstants.PlayerState.BUFFERING
        if (state == PlayerConstants.PlayerState.PLAYING && frameMode) frameMode = false
    }

    fun enterFrameMode() {
        if (step != RevolutionStep.Looping) return
        frameMode = true
        player?.pause()
    }

    /** Back to looping, from the current frame. */
    fun exitFrameMode() {
        frameMode = false
        player?.play()
    }

    /** Steps one frame forward or back; past B wraps to A and before A wraps to B, like the loop. */
    fun stepFrame(sign: Int) {
        val start = a ?: return
        val end = b ?: return
        val next = time + sign * FRAME_SEC
        // A small tolerance, so landing exactly on B (or A) after a step isn't treated as past it.
        val t = when {
            next > end + 0.001f -> start
            next < start - 0.001f -> end
            else -> next.coerceIn(start, end)
        }
        seek(t)
    }

    /** Moves A to the current frame (frame mode), keeping the loop at least the minimum length. */
    fun setAHere() {
        val end = b ?: return
        if (time > end - MIN_LOOP_SEC) return
        a = time
    }

    /** Moves B to the current frame (frame mode). */
    fun setBHere() {
        val start = a ?: return
        if (time < start + MIN_LOOP_SEC) return
        b = time
    }

    val canSetAHere get() = b?.let { time <= it - MIN_LOOP_SEC } == true
    val canSetBHere get() = a?.let { time >= it + MIN_LOOP_SEC } == true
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
        toSpeedStep()
    }

    /** Asks for a speed, or starts looping at the default one. */
    private fun toSpeedStep() {
        val r = defaultRate
        if (r != null) chooseSpeed(r)
        else {
            step = RevolutionStep.Speed
            replayFromA()
        }
    }

    fun chooseSpeed(r: PlaybackRate) {
        frameMode = false
        changeRate(r)
        step = RevolutionStep.Looping
        replayFromA()
    }

    /** Loops a ready-made section: skips straight to choosing a speed (or the default one). */
    fun loopSection(seg: SegmentEntity) {
        savedLoopId = seg.id.takeIf { seg.source == "user" }
        a = seg.startSec
        b = seg.endSec ?: duration.takeIf { it > seg.startSec + MIN_LOOP_SEC } ?: return
        toSpeedStep()
    }

    /** Opens straight into looping a saved loop at [r] (from the recent list). */
    fun playSavedLoop(seg: SegmentEntity, r: PlaybackRate) {
        loopSection(seg)
        if (step == RevolutionStep.Speed || step == RevolutionStep.Looping) chooseSpeed(r)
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

/** Like [fmt] with hundredths, for frame mode where a step is about 0.03 s. */
fun fmtFine(s: Float): String {
    val cs = (s * 100).toInt()
    return "%d:%02d.%02d".format(cs / 6000, cs / 100 % 60, cs % 100)
}

fun fmt(s: Float): String {
    val t = s.toInt()
    val tenths = ((s - t) * 10).toInt()
    return "%d:%02d.%d".format(t / 60, t % 60, tenths)
}
