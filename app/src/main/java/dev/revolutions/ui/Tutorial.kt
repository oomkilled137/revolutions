package dev.revolutions.ui

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import dev.revolutions.core.STARTER_CHANNEL
import kotlinx.coroutines.delay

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
    /** The user has to watch the video to do it: dim the screen only lightly. */
    val watch: Boolean = false,
) {
    Welcome(
        "Welcome to Revolutions. Let's add a first channel: ${STARTER_CHANNEL.name}. It has about 100 videos, so it imports quickly.",
        button = "Start",
    ),
    AddChannel("Tap Add to import ${STARTER_CHANNEL.name}."),
    GoBack("Tap back to see your library."),
    /** Only for people who finished an older tour: what's new, before the player part of it. */
    WhatsNew(
        "Revolutions has a new player: frame by frame, double tap to skip, turning with your phone, and more videos of the same trick. Here's a quick look.",
        button = "Show me",
    ),
    OpenVideo("Tap a video to watch it.", waiting = "Importing ${STARTER_CHANNEL.name}. The first videos appear in a moment."),
    // The main flow: each step waits for the user to do it.
    Revolution("This is Revolution mode, for drilling the hard element of a trick. Tap Revolution."),
    SetA("Play or drag to the start of the hard element, then tap Set A.", watch = true),
    SetB("Let it play to the end of the element, then tap Set B.", watch = true),
    Speed("The video waits while you pick a speed. 0.5× is a good start. A default speed can be set up in Settings, so it doesn't ask."),
    Looping(
        "It loops until you tap Stop. Save, by the seek bar, keeps the loop for next time, and A and B nudge its ends.",
        button = "Next",
        watch = true,
    ),
    // Optional extras: pointed at, with Next; nothing to do.
    ChangeSpeed(
        "Change the speed here any time. The slowest, Frame by frame, steps through one frame a second. The default speed can be set up in Settings.",
        button = "Next",
    ),
    FrameButtons(
        "Tap the video for these controls. When paused, buttons either side of play step back or forward 10 frames; how many is configurable in Settings.",
        button = "Next",
    ),
    DoubleTap("Double tap the left or right half of the video to skip back or forward 5 seconds.", button = "Next", watch = true),
    RotationLock("Turn your phone and the video turns with it. This button locks the screen the way it is.", button = "Next"),
    MoreVideos("Pull this bar up for your saved loops, and other videos of the same trick from every channel.", button = "Next"),
    Leave("Tap back to return to the list."),
    LongPress("Tap a video's heart to keep it in Favorites. Long-press it for its other options: change its trick, or move it out of Tutorials."),
    /** Only for people who finished the player tour: what's new, before the element steps. */
    ElementsIntro(
        "New: tutorials are labelled with the mounts and elements they teach, like a slack or a GT, grouped into types. Here's how to find them.",
        button = "Show me",
    ),
    ElementsView("Tricks can also be browsed by element. Tap Elements."),
    OpenElementType(
        "Tap a type of element, like Triangle, to see what's in it.",
        waiting = "Scroll down to a type of element, like Triangle (it shows how many elements it has).",
    ),
    ElementType(
        "A type gathers its elements: tap one for its tricks, or this row for every trick with any of them.",
        button = "Next",
    ),
    ElementBack("Tap back to return to the list."),
    HideElements("Hide elements leaves out tricks that include elements you'd rather not see; a whole type, or just some of it.", button = "Next"),
    ChannelsTab("Tap Channels."),
    Channels(
        "Tap a channel for just its videos, or long-press it to remove it. The last card adds more channels.",
        button = "Next",
    ),
    Settings(
        "Settings is in this menu, with Favorites and History: the default speed, how many frames the frame buttons step, the theme, and Show tutorial to see this again.",
        button = "Done",
    ),
}

/**
 * The tour is switched off: users found it confusing. The code stays, so it can come back by
 * setting this to true (Settings then offers Show tutorial again).
 */
const val TOUR_ENABLED = false

class Tutorial(private val prefs: SharedPreferences) {
    var step by mutableStateOf<TutorialStep?>(null)
        private set
    /** Where each step's control is, in window coordinates. */
    private val targets = mutableStateMapOf<Pair<TutorialStep, Any>, Rect>()

    /** Where [step]'s control is: one rect, or the box around several (e.g. bar and Set button). */
    fun target(step: TutorialStep): Rect? = targets.filterKeys { it.first == step }.values
        .reduceOrNull { a, b -> Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)) }

    fun setTarget(step: TutorialStep, key: Any, bounds: Rect) { targets[step to key] = bounds }
    fun removeTarget(step: TutorialStep, key: Any) { targets.remove(step to key) }

    /** The newest tour version finished (or skipped); 1 for the first tour, before versions. */
    private val seenVersion get() = prefs.getInt(KEY_VERSION, if (prefs.getBoolean(KEY_SEEN, false)) 1 else 0)
    val seen get() = seenVersion >= VERSION

    /** Showing what's new to someone who finished an older tour. */
    private var updateTour = false
    /** The tour version they finished, for an update tour. */
    private var fromVersion = 0

    private fun range(from: TutorialStep, to: TutorialStep) = TutorialStep.entries.subList(from.ordinal, to.ordinal + 1)

    /**
     * The steps this run of the tour goes through: a first tour skips the what's-new cards; an
     * update tour is what's new (the player before version 2, elements before version 3), then
     * where Settings is (they know the rest of the library).
     */
    val steps: List<TutorialStep>
        get() = if (updateTour) {
            (if (fromVersion < 2) range(TutorialStep.WhatsNew, TutorialStep.Leave) else emptyList()) +
                range(TutorialStep.ElementsIntro, TutorialStep.HideElements) + TutorialStep.Settings
        } else TutorialStep.entries - TutorialStep.WhatsNew - TutorialStep.ElementsIntro

    /**
     * From the start, or from the library part if channels are already there. After an update,
     * someone who finished an older tour starts at what's new.
     */
    fun start(hasChannels: Boolean) {
        updateTour = seenVersion in 1 until VERSION && hasChannels
        fromVersion = seenVersion
        step = when {
            updateTour -> steps.first()
            hasChannels -> TutorialStep.OpenVideo
            else -> TutorialStep.Welcome
        }
    }

    /** Set from Settings; the library starts the tour when it next appears. */
    private var replayRequested = false

    fun requestReplay() {
        replayRequested = true
    }

    /** Starts the tour the first time, or when a replay was asked for. Called by the library. */
    fun startIfNew(hasChannels: Boolean) {
        if (!TOUR_ENABLED) return
        if ((!seen || replayRequested) && step == null) {
            replayRequested = false
            start(hasChannels)
        }
    }

    /** The user did what [s] asked; moves on if that's the current step. */
    fun complete(s: TutorialStep) {
        if (step == s) acted()
    }

    /**
     * True for a moment after the user did what a step asked: the tour has moved on, but the
     * overlay stays out of the way so they see what their tap did. The overlay clears it.
     */
    var resting by mutableStateOf(false)
        private set

    fun rested() { resting = false }

    /** Moves on after the user did what the step asked, and gets out of the way. */
    private fun acted(to: TutorialStep? = null) {
        resting = true
        if (to != null) step = to else next()
    }

    fun next() {
        val order = steps
        val nextStep = order.getOrNull(order.indexOf(step ?: return) + 1)
        if (nextStep == null) finish() else step = nextStep
    }

    fun finish() {
        step = null
        updateTour = false
        resting = false
        prefs.edit { putBoolean(KEY_SEEN, true); putInt(KEY_VERSION, VERSION) }
    }

    /** The library came into view. */
    fun onHomeShown() {
        when (step) {
            TutorialStep.GoBack, TutorialStep.Leave, TutorialStep.ElementBack -> acted()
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
        RevolutionStep.Looping -> if (step == TutorialStep.SetB || step == TutorialStep.Speed) acted(TutorialStep.Looping) else Unit
        // Cancelled part way (Cancel, or closing the speed picker): start the flow again.
        RevolutionStep.Off -> if (step in listOf(TutorialStep.SetA, TutorialStep.SetB, TutorialStep.Speed)) step = TutorialStep.Revolution else Unit
    }

    companion object {
        /** Steps that ask the user to go back; Back is ignored during every other step. */
        val backSteps = setOf(TutorialStep.GoBack, TutorialStep.Leave, TutorialStep.ElementBack)
        private const val KEY_SEEN = "seen"
        private const val KEY_VERSION = "seen_version"
        /**
         * Raise this when the tour gains something everyone should see: people who finished an
         * older one get what's new. 2: the reworked player. 3: elements.
         */
        private const val VERSION = 3
    }
}

val LocalTutorial = staticCompositionLocalOf<Tutorial?> { null }

/** Marks this control as what [step] points at. */
fun Modifier.tutorialTarget(step: TutorialStep, whole: Boolean = false): Modifier = composed {
    val t = LocalTutorial.current ?: return@composed this
    // Several controls can mark the same step; the hole goes around all of them.
    val key = remember { Any() }
    DisposableEffect(t, step) { onDispose { t.removeTarget(step, key) } }
    onGloballyPositioned {
        val b = it.boundsInWindow()
        // [whole]: only once it's wholly in view. A list row half scrolled under a header would
        // get a sliver of a hole, and the blockers around it would stop the list scrolling it in.
        if (!whole || (b.height >= it.size.height - 1 && b.width >= it.size.width - 1)) t.setTarget(step, key, b)
        else t.removeTarget(step, key)
    }
}

/** Draws the current step over the whole window. Put it above everything else. */
@Composable
fun TutorialOverlay(t: Tutorial) {
    val step = t.step ?: return
    // Back (the button or the swipe) would leave the screen a step is about; only the steps
    // that ask you to go back let it through. Skip tutorial is the way out. Composed after the
    // screens, so this comes before their own back handling.
    BackHandler(enabled = step !in Tutorial.backSteps) {}
    // Just after an action: nothing over the screen for a moment, then the next step fades in.
    if (t.resting) {
        LaunchedEffect(step) { delay(1500); t.rested() }
        return
    }
    val shown = remember(step) { Animatable(0f) }
    LaunchedEffect(step) { shown.animateTo(1f, tween(300)) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val pad = with(density) { 6.dp.toPx() }
    val scrim = Color.Black.copy(alpha = if (step.watch) 0.25f else 0.65f)

    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.onGloballyPositioned { origin = it.positionInWindow() }) {
        val h = with(density) { maxHeight.toPx() }
        val w = with(density) { maxWidth.toPx() }
        // A position left over from another layout (e.g. before the screen rotated) can lie
        // off screen for a frame; ignore it until the control reports where it is now.
        val hole = t.target(step)?.translate(-origin)?.inflate(pad)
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

        // The card goes on the far side of the hole from the screen edge it's nearest; beside
        // it instead when there isn't room above or below (a control mid-screen in landscape).
        val card = Modifier.padding(horizontal = 16.dp).widthIn(max = 420.dp)
        val roomV = with(density) { maxOf(hole?.top ?: 0f, h - (hole?.bottom ?: h)).toDp() }
        val roomH = with(density) { maxOf(hole?.left ?: 0f, w - (hole?.right ?: w)).toDp() }
        when {
            hole == null && step.button != null -> TutorialCard(t, step, step.text, card.align(Alignment.Center))
            hole == null -> TutorialCard(t, step, step.waiting ?: step.text, card.align(Alignment.TopCenter).padding(top = 64.dp))
            roomV < 200.dp && roomH >= 300.dp -> with(density) {
                val left = hole.left > w - hole.right
                val y = (hole.center.y.toDp() - 90.dp).coerceIn(16.dp, maxOf(16.dp, maxHeight - 196.dp))
                val width = Modifier.widthIn(max = minOf(420.dp, roomH - 32.dp))
                if (left) TutorialCard(t, step, step.text, Modifier.align(Alignment.TopEnd).padding(top = y, end = (w - hole.left).toDp() + 16.dp).then(width))
                else TutorialCard(t, step, step.text, Modifier.align(Alignment.TopStart).padding(top = y, start = hole.right.toDp() + 16.dp).then(width))
            }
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
    ElevatedCard(modifier.holdTouches()) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Text(
                "${t.steps.indexOf(step) + 1} of ${t.steps.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (step != t.steps.last()) TextButton(onClick = t::finish) { Text("Skip tutorial") }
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

/**
 * Keeps touches on the card from reaching the screen underneath, without consuming them: the
 * card's own buttons need them. (Consuming a finger's small moves while it's down makes a
 * button treat the press as cancelled, so it ripples but never clicks.)
 */
private fun Modifier.holdTouches() = pointerInput(Unit) {
    awaitEachGesture {
        while (true) {
            if (awaitPointerEvent().changes.none { it.pressed }) break
        }
    }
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
