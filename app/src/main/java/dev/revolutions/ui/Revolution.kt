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

/**
 * The speeds offered, slowest first. Frame by frame isn't a YouTube rate: the app keeps the
 * player paused and steps it (see [LoopController.frameMode]).
 */
enum class Speed(val rate: PlaybackRate?, val label: String) {
    Frames(null, "Frame by frame"),
    X0_25(PlaybackRate.RATE_0_25, "0.25×"),
    X0_5(PlaybackRate.RATE_0_5, "0.5×"),
    X0_75(PlaybackRate.RATE_0_75, "0.75×"),
    X1(PlaybackRate.RATE_1, "1×");

    /** Stored in Settings and saved loops: a YouTube rate's name (as before frames), or "FRAMES". */
    val key get() = rate?.name ?: FRAMES_KEY

    companion object {
        private const val FRAMES_KEY = "FRAMES"
        fun fromKey(key: String?): Speed? = entries.firstOrNull { it.key == key }
        fun of(rate: PlaybackRate): Speed = entries.firstOrNull { it.rate == rate } ?: X1
    }
}

/** Shortest loop allowed, in seconds; shorter ones jump back before the player settles. */
const val MIN_LOOP_SEC = 0.3f
private const val NUDGE_SEC = 0.5f
/** When B is nudged, replay this much before it so the change is visible straight away. */
private const val B_PREVIEW_SEC = 1.5f
/**
 * One frame. YouTube's player doesn't report the frame rate, so this assumes 30 fps, the
 * common rate for tutorials; on a 60 fps video each frame step moves two frames.
 */
const val FRAME_SEC = 1f / 30f
/** Frame by frame "playing" moves one frame this often: slow enough to see each one. */
const val FRAME_AUTO_MS = 1_000L
/** How far the frame buttons move, in frames, unless changed in Settings. */
const val DEFAULT_FRAME_STEP = 10
/** A double tap on either half of the video skips this far back or forward. */
const val SKIP_SEC = 5f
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
        private set
    /** Set when YouTube refuses or fails to play the video. */
    var error by mutableStateOf<PlayerConstants.PlayerError?>(null)

    var step by mutableStateOf(RevolutionStep.Off)
        private set
    var a by mutableStateOf<Float?>(null)
        private set
    var b by mutableStateOf<Float?>(null)
        private set
    /** The saved loop being practised, if any; its use is recorded for the recent list. */
    var savedLoopId by mutableStateOf<Long?>(null)
    /** From Settings: loops start at this speed once B is set; null asks each time. */
    var defaultSpeed: Speed? = null
    /** From Settings: how many frames the frame buttons move. */
    var frameStep = DEFAULT_FRAME_STEP
    /** From Settings: starting a loop mutes the video until Revolution ends. */
    var muteLoops = false
    /** Muted with the mute button; the player remembers it across videos. */
    var userMuted by mutableStateOf(false)
    /** Set by [muteLoops] while a loop is on: true, or false once the user turns the sound back on. */
    private var loopMuted by mutableStateOf<Boolean?>(null)
    val muted get() = loopMuted ?: userMuted
    /**
     * Frame by frame, the speed below 0.25×. YouTube's player stays paused and the app moves it
     * one frame at a time: on its own once a second while "playing" ([frameAuto]), or by
     * [frameStep] frames with the frame buttons while paused. In a loop, stepping past B goes
     * back to A, so a catch or landing can be studied and A or B set on the exact frame.
     */
    var frameMode by mutableStateOf(false)
        private set
    /** In frame mode: stepping on its own (shown as playing). */
    var frameAuto by mutableStateOf(false)
        private set
    /** What play/pause buttons show: the player's state, or frame autoplay in frame mode. */
    val isPlaying get() = if (frameMode) frameAuto else playing
    val speed get() = if (frameMode) Speed.Frames else Speed.of(rate)
    /** The speed picker is open: from the speed chip, or when the guided flow asks for a speed. */
    var pickingSpeed by mutableStateOf(false)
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

    /**
     * The mute button. While a loop has muted the video it only changes this loop, so the sound
     * comes back after it; turning the sound on also ends an earlier mute.
     */
    fun toggleMute() {
        val mute = !muted
        changeMute {
            if (loopMuted != null) loopMuted = mute
            if (loopMuted == null || !mute) userMuted = mute
        }
    }

    private fun changeMute(change: () -> Unit) {
        val before = muted
        change()
        if (muted != before) applyMute()
    }

    /** Puts the player in step with [muted]. */
    fun applyMute() { if (muted) player?.mute() else player?.unMute() }

    fun togglePlay() { if (isPlaying) pause() else play() }

    private fun play() { if (frameMode) frameAuto = true else player?.play() }
    private fun pause() { if (frameMode) frameAuto = false else player?.pause() }

    /** From the player's state changes. In frame mode the player must stay paused, whoever started it. */
    fun onState(state: PlayerConstants.PlayerState) {
        playing = state == PlayerConstants.PlayerState.PLAYING || state == PlayerConstants.PlayerState.BUFFERING
        if (state == PlayerConstants.PlayerState.PLAYING && frameMode) player?.pause()
    }

    /**
     * Switches speed, keeping play or pause: into frame by frame (stepping on its own if the
     * video was playing), or out of it to a YouTube rate (playing on if it was stepping).
     */
    fun setSpeed(s: Speed) {
        val r = s.rate
        if (r == null) {
            if (frameMode) return
            frameAuto = playing
            frameMode = true
            player?.pause()
        } else {
            rate = r
            player?.setPlaybackRate(r)
            if (frameMode) {
                val resume = frameAuto
                frameMode = false
                frameAuto = false
                if (resume) player?.play()
            }
        }
    }

    fun openSpeedPicker() { pickingSpeed = true }
    /**
     * Closing the picker without a choice. In the guided flow's speed step there'd be nothing
     * left to do but find the speed button, so it cancels Revolution instead.
     */
    fun closeSpeedPicker() {
        pickingSpeed = false
        if (step == RevolutionStep.Speed) stop()
    }

    /** A speed from the picker: in the guided flow's speed step it starts the loop. */
    fun pickSpeed(s: Speed) {
        if (step == RevolutionStep.Speed) chooseSpeed(s)
        else { setSpeed(s); pickingSpeed = false }
    }

    /**
     * Steps [frames] frames forward (positive) or back. In a loop, a step that leaves A–B goes to
     * A going forward and to B going back; otherwise it stops at the ends of the video (ending
     * frame autoplay there).
     */
    fun stepFrames(frames: Int) {
        val start = a; val end = b
        val next = time + frames * FRAME_SEC
        val t = if (looping && start != null && end != null) {
            // A small tolerance, so landing exactly on B (or A) after a step isn't treated as past it.
            val outside = next > end + 0.001f || next < start - 0.001f
            if (!outside) next.coerceIn(start, end) else if (frames > 0) start else end
        } else {
            val last = duration.takeIf { it > 0f } ?: Float.MAX_VALUE
            if (next >= last) frameAuto = false
            next.coerceIn(0f, last)
        }
        seek(t)
    }

    /** The frame buttons beside play/pause: [frameStep] frames back (-1) or forward (1). */
    fun frameButton(sign: Int) {
        stepFrames(sign * frameStep)
    }

    /** Skips back or forward (a double tap on the video), within the video. */
    fun skip(sec: Float) {
        val last = duration.takeIf { it > 0f } ?: Float.MAX_VALUE
        seek((time + sec).coerceIn(0f, last))
    }

    fun seek(t: Float) { time = t; player?.seekTo(t) }

    /** The speed before Revolution started; Stop (or Cancel) goes back to it. */
    private var speedBefore: Speed? = null

    private fun enterRevolution() {
        if (step == RevolutionStep.Off) speedBefore = speed
    }

    private fun leaveRevolution() {
        step = RevolutionStep.Off
        speedBefore?.let { if (it != speed) setSpeed(it) }
        speedBefore = null
        changeMute { loopMuted = null }
    }

    fun start() {
        enterRevolution()
        a = null; b = null; savedLoopId = null
        step = RevolutionStep.SetA
        play()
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

    /**
     * Starts looping at the default speed if there is one. Otherwise asks: pauses on A and
     * opens the speed picker. Closing the picker leaves the step's bar to reopen it.
     */
    private fun toSpeedStep() {
        val d = defaultSpeed
        if (d != null) chooseSpeed(d)
        else {
            step = RevolutionStep.Speed
            pause()
            seek(a ?: return)
            pickingSpeed = true
        }
    }

    /** Starts looping from A at [s]. */
    fun chooseSpeed(s: Speed) {
        setSpeed(s)
        pickingSpeed = false
        step = RevolutionStep.Looping
        // Only as the loop starts: sound turned back on stays on when the speed changes.
        if (muteLoops && loopMuted == null) changeMute { loopMuted = true }
        replayFromA()
    }

    /** Loops a ready-made section: skips straight to choosing a speed (or the default one). */
    fun loopSection(seg: SegmentEntity) {
        enterRevolution()
        savedLoopId = seg.id.takeIf { seg.source == "user" }
        a = seg.startSec
        b = seg.endSec ?: duration.takeIf { it > seg.startSec + MIN_LOOP_SEC } ?: return
        toSpeedStep()
    }

    /** Opens straight into looping a saved loop at [s] (from the recent list). */
    fun playSavedLoop(seg: SegmentEntity, s: Speed) {
        loopSection(seg)
        if (step == RevolutionStep.Speed || step == RevolutionStep.Looping) chooseSpeed(s)
    }

    fun back() {
        pickingSpeed = false
        step = when (step) {
            RevolutionStep.SetB -> { a = null; RevolutionStep.SetA }
            RevolutionStep.Speed -> { b = null; changeMute { loopMuted = null }; play(); RevolutionStep.SetB }
            RevolutionStep.Looping -> { pause(); pickingSpeed = true; RevolutionStep.Speed }
            else -> { leaveRevolution(); RevolutionStep.Off }
        }
    }

    /** Leaves Revolution mode; the video keeps playing normally. A and B are kept for Save. */
    fun stop() { pickingSpeed = false; leaveRevolution() }

    fun nudgeA(sign: Int) {
        val current = a ?: return
        val max = (b ?: duration.takeIf { it > 0f } ?: Float.MAX_VALUE) - MIN_LOOP_SEC
        a = (current + sign * NUDGE_SEC).coerceIn(0f, max)
        // Still choosing a speed: show the new A without playing.
        if (step == RevolutionStep.Speed) seek(a ?: return)
        else if (looping) replayFromA()
    }

    fun nudgeB(sign: Int) {
        val current = b ?: return
        val min = (a ?: 0f) + MIN_LOOP_SEC
        val max = duration.takeIf { it > 0f } ?: Float.MAX_VALUE
        val next = (current + sign * NUDGE_SEC).coerceIn(min, max)
        b = next
        // Still choosing a speed: show the new B itself; looping, replay up to it.
        if (step == RevolutionStep.Speed) seek(next)
        else if (looping) seek(maxOf(a ?: 0f, next - B_PREVIEW_SEC))
    }

    private fun replayFromA() {
        seek(a ?: return)
        play()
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
