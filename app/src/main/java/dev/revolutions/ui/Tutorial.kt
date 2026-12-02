package dev.revolutions.ui

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.revolutions.data.STARTER_CHANNEL

/**
 * The first-run tour. Each step highlights one real control and waits for the user to use it;
 * the rest of the screen is dimmed and doesn't respond. Info steps have a button instead.
 * Every step can be skipped. Steps advance from what the app sees happen (a channel added, the
 * player opened, a Revolution step reached), so it doesn't matter how the user got there.
 */
enum class TutorialStep(
    val text: String,
    /** The card's own button, for steps that don't wait on a control. */
    val button: String? = null,
    /** Shown while the step's control isn't on screen yet. */
    val waiting: String? = null,
) {
    Welcome(
        "Welcome to Revolutions. Let's add a first channel: ${STARTER_CHANNEL.name}. It has about 100 videos, so it imports quickly.",
        button = "Start",
    ),
    AddChannel("Tap Add to import ${STARTER_CHANNEL.name}."),
    GoBack("Tap back to see your library."),
    OpenVideo("Tap a video to watch it.", waiting = "Importing ${STARTER_CHANNEL.name}. The first videos appear in a moment."),
    Revolution("This is Revolution mode, for drilling the hard part of a trick. Tap Revolution."),
    SetA("Play or drag to the start of the hard part, then tap Set A."),
    SetB("Let it play to the end of the part, then tap Set B."),
    Speed("Pick a speed. 0.5× is a good start."),
    Looping(
        "It loops until you tap Stop. Save keeps the loop for next time; pull the bar up to see saved loops.",
        button = "Next",
    ),
    Leave("Press Back to return to the list."),
    LongPress("Long-press a video for its options: favorite, change its trick, or move it out of Tricks."),
    ChannelsTab("Tap Channels."),
    Channels(
        "Tap a channel for just its videos, or long-press it to remove it. The last card adds more channels.",
        button = "Done",
    ),
}

class Tutorial(private val prefs: SharedPreferences) {
    var step by mutableStateOf<TutorialStep?>(null)
        private set
    /** Where each step's control is, in window coordinates. */
    val targets = mutableStateMapOf<TutorialStep, Rect>()

    val seen get() = prefs.getBoolean(KEY_SEEN, false)

    /** From the start, or from the library part if channels are already there. */
    fun start(hasChannels: Boolean) {
        step = if (hasChannels) TutorialStep.OpenVideo else TutorialStep.Welcome
    }

    /** Set from Settings; the library starts the tour when it next appears. */
    private var replayRequested = false

    fun requestReplay() {
        replayRequested = true
    }

    /** Starts the tour the first time, or when a replay was asked for. Called by the library. */
    fun startIfNew(hasChannels: Boolean) {
        if ((!seen || replayRequested) && step == null) {
            replayRequested = false
            start(hasChannels)
        }
    }

    /** The user did what [s] asked; moves on if that's the current step. */
    fun complete(s: TutorialStep) {
        if (step == s) next()
    }

    fun next() {
        val nextStep = TutorialStep.entries.getOrNull((step ?: return).ordinal + 1)
        if (nextStep == null) finish() else step = nextStep
    }

    fun finish() {
        step = null
        prefs.edit { putBoolean(KEY_SEEN, true) }
    }

    /** The library came into view. */
    fun onHomeShown() {
        when (step) {
            TutorialStep.GoBack, TutorialStep.Leave -> next()
            else -> Unit
        }
    }

    /** A video was opened. */
    fun onPlayerShown() = complete(TutorialStep.OpenVideo)

    /** The Revolution flow moved on, whichever way the user got there. */
    fun onRevolutionStep(s: RevolutionStep) = when (s) {
        RevolutionStep.SetA -> complete(TutorialStep.Revolution)
        RevolutionStep.SetB -> complete(TutorialStep.SetA)
        RevolutionStep.Speed -> complete(TutorialStep.SetB)
        // With a default speed set, B goes straight to looping and there's no speed step.
        RevolutionStep.Looping -> if (step == TutorialStep.SetB || step == TutorialStep.Speed) step = TutorialStep.Looping else Unit
        RevolutionStep.Off -> Unit
    }

    private companion object {
        const val KEY_SEEN = "seen"
    }
}

val LocalTutorial = staticCompositionLocalOf<Tutorial?> { null }

/** Marks this control as what [step] points at. */
fun Modifier.tutorialTarget(step: TutorialStep): Modifier = composed {
    val t = LocalTutorial.current ?: return@composed this
    DisposableEffect(t, step) { onDispose { t.targets.remove(step) } }
    onGloballyPositioned { t.targets[step] = it.boundsInWindow() }
}

/** Draws the current step over the whole window. Put it above everything else. */
@Composable
fun TutorialOverlay(t: Tutorial) {
    val step = t.step ?: return
    var origin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val pad = with(density) { 6.dp.toPx() }
    val scrim = Color.Black.copy(alpha = 0.65f)

    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        val h = with(density) { maxHeight.toPx() }
        val w = with(density) { maxWidth.toPx() }
        // A position left over from another layout (e.g. before the screen rotated) can lie
        // off screen for a frame; ignore it until the control reports where it is now.
        val hole = t.targets[step]?.translate(-origin)?.inflate(pad)
            ?.takeIf { it.left >= -pad && it.top >= -pad && it.right <= w + pad && it.bottom <= h + pad }
        when {
            hole != null -> {
                val ring = MaterialTheme.colorScheme.primary
                Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
                    val r = CornerRadius(12.dp.toPx())
                    drawRect(scrim)
                    drawRoundRect(Color.Transparent, hole.topLeft, hole.size, r, blendMode = BlendMode.Clear)
                    drawRoundRect(ring, hole.topLeft, hole.size, r, style = Stroke(2.dp.toPx()))
                }
                // Touches outside the hole stop here; inside it they reach the real control.
                Blocker(0f, 0f, w, hole.top)
                Blocker(0f, hole.bottom, w, h - hole.bottom)
                Blocker(0f, hole.top, hole.left, hole.height)
                Blocker(hole.right, hole.top, w - hole.right, hole.height)
            }
            step.button != null -> Box(Modifier.fillMaxSize().background(scrim).blockTouches())
        }

        // The card goes on the far side of the hole from the screen edge it's nearest.
        val card = Modifier.padding(horizontal = 16.dp).widthIn(max = 420.dp)
        when {
            hole == null && step.button != null -> TutorialCard(t, step, step.text, card.align(Alignment.Center))
            hole == null -> TutorialCard(t, step, step.waiting ?: step.text, card.align(Alignment.TopCenter).padding(top = 64.dp))
            hole.center.y < h / 2 -> {
                val top = with(density) { (hole.bottom + 16.dp.toPx()).coerceAtLeast(0f).toDp() }
                TutorialCard(t, step, step.text, card.align(Alignment.TopCenter).padding(top = top))
            }
            else -> {
                val bottom = with(density) { (h - hole.top + 16.dp.toPx()).coerceAtLeast(0f).toDp() }
                TutorialCard(t, step, step.text, card.align(Alignment.BottomCenter).padding(bottom = bottom))
            }
        }
    }
}

@Composable
private fun TutorialCard(t: Tutorial, step: TutorialStep, text: String, modifier: Modifier) {
    ElevatedCard(modifier.blockTouches()) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Text(
                "${step.ordinal + 1} of ${TutorialStep.entries.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (step.ordinal < TutorialStep.entries.lastIndex) TextButton(onClick = t::finish) { Text("Skip tutorial") }
                step.button?.let { label -> TextButton(onClick = t::next) { Text(label) } }
            }
        }
    }
}

@Composable
private fun Blocker(x: Float, y: Float, width: Float, height: Float) {
    if (width <= 0f || height <= 0f) return
    val density = LocalDensity.current
    Box(
        Modifier.offset { IntOffset(x.toInt(), y.toInt()) }
            .size(with(density) { width.toDp() }, with(density) { height.toDp() })
            .blockTouches(),
    )
}

/** Swallows every touch, so nothing underneath reacts. */
private fun Modifier.blockTouches() = pointerInput(Unit) {
    awaitEachGesture {
        while (true) {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
            if (event.changes.none { it.pressed }) break
        }
    }
}
