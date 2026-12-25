package dev.revolutions.ui

import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants.PlaybackRate
import dev.revolutions.data.SegmentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopControllerTest {
    private val eps = 0.0005f

    /** A controller looping 10 s – 12 s at [speed], with no player attached. */
    private fun looping(speed: Speed = Speed.Frames, frameStep: Int = 10) = LoopController().apply {
        duration = 60f
        this.frameStep = frameStep
        defaultSpeed = speed
        time = 10f
        start(); setA()
        time = 12f
        setB()
    }

    @Test fun speedKeysReadOldSavedRates() {
        // Saved loops and Settings stored YouTube rate names before frame by frame existed.
        assertEquals(Speed.X0_5, Speed.fromKey("RATE_0_5"))
        assertEquals(Speed.X1, Speed.fromKey("RATE_1"))
        assertEquals(Speed.Frames, Speed.fromKey(Speed.Frames.key))
        assertNull(Speed.fromKey(null))
        assertNull(Speed.fromKey("RATE_2"))
    }

    @Test fun framesIsTheSlowestSpeed() {
        assertEquals(Speed.Frames, Speed.entries.first())
        assertEquals(Speed.X0_25, Speed.entries[1])
    }

    @Test fun defaultSpeedStartsLoopingWithoutAsking() {
        val c = looping(Speed.Frames)
        assertEquals(RevolutionStep.Looping, c.step)
        assertFalse(c.pickingSpeed)
        assertTrue(c.frameMode)
        assertTrue("frame by frame steps on its own once looping", c.isPlaying)
        assertEquals(10f, c.time, eps)
    }

    @Test fun askEachTimePausesOnAAndOpensThePicker() {
        val c = looping(speed = Speed.X1)
        // Same again, but asking.
        val ask = LoopController().apply {
            duration = 60f; defaultSpeed = null
            time = 10f; start(); setA(); time = 12f; setB()
        }
        assertEquals(RevolutionStep.Looping, c.step)
        assertEquals(RevolutionStep.Speed, ask.step)
        assertTrue(ask.pickingSpeed)
        assertEquals(10f, ask.time, eps)
        ask.pickSpeed(Speed.X0_5)
        assertEquals(RevolutionStep.Looping, ask.step)
        assertFalse(ask.pickingSpeed)
        assertEquals(PlaybackRate.RATE_0_5, ask.rate)
        assertEquals(Speed.X0_5, ask.speed)
    }

    @Test fun closingThePickerInTheSpeedStepCancelsRevolution() {
        val c = LoopController().apply { duration = 60f; time = 10f; start(); setA(); time = 12f; setB() }
        assertEquals(RevolutionStep.Speed, c.step)
        c.closeSpeedPicker()
        assertFalse(c.pickingSpeed)
        assertEquals(RevolutionStep.Off, c.step)
        assertEquals(Speed.X1, c.speed)
    }

    @Test fun closingThePickerWhileLoopingKeepsLooping() {
        val c = looping(Speed.X0_5)
        c.openSpeedPicker()
        c.closeSpeedPicker()
        assertEquals(RevolutionStep.Looping, c.step)
        assertEquals(Speed.X0_5, c.speed)
    }

    @Test fun pickerWhileLoopingChangesSpeedOnly() {
        val c = looping(Speed.X0_5)
        c.time = 11f
        c.openSpeedPicker()
        c.pickSpeed(Speed.Frames)
        assertEquals(RevolutionStep.Looping, c.step)
        assertFalse(c.pickingSpeed)
        assertTrue(c.frameMode)
        assertEquals("picking a speed doesn't restart the loop", 11f, c.time, eps)
    }

    @Test fun leavingFramesForARate() {
        val c = looping(Speed.Frames)
        c.setSpeed(Speed.X0_25)
        assertFalse(c.frameMode)
        assertEquals(Speed.X0_25, c.speed)
    }

    @Test fun autoplayStepsOneFrameAndWrapsPastBToA() {
        val c = looping(Speed.Frames)
        c.stepFrames(1)
        assertEquals(10f + FRAME_SEC, c.time, eps)
        c.seek(12f)
        c.stepFrames(1)
        assertEquals("past B goes back to the beginning", 10f, c.time, eps)
    }

    @Test fun frameButtonsMoveTheConfiguredStep() {
        val c = looping(Speed.Frames, frameStep = 10)
        c.togglePlay()
        assertFalse(c.isPlaying)
        c.frameButton(1)
        assertEquals(10f + 10 * FRAME_SEC, c.time, eps)
        c.frameButton(-1)
        assertEquals(10f, c.time, eps)
    }

    @Test fun frameButtonsWrapAtTheLoopEnds() {
        val c = looping(Speed.Frames, frameStep = 10)
        c.seek(11.9f)
        c.frameButton(1)
        assertEquals("forward past B goes to A", 10f, c.time, eps)
        c.frameButton(-1)
        assertEquals("back past A goes to B", 12f, c.time, eps)
    }

    @Test fun skippedOutsideTheLoopStepsBackIn() {
        val c = looping(Speed.Frames)
        c.skip(SKIP_SEC)
        assertEquals(15f, c.time, eps)
        c.stepFrames(1)
        assertEquals(10f, c.time, eps)
        c.skip(-SKIP_SEC * 2) // 0 s, before A
        c.stepFrames(-1)
        assertEquals(12f, c.time, eps)
    }

    @Test fun withoutALoopFramesStopAtTheEnd() {
        val c = LoopController().apply { duration = 1f; time = 0.99f; playing = true }
        c.setSpeed(Speed.Frames)
        assertTrue(c.isPlaying)
        c.stepFrames(1)
        assertEquals(1f, c.time, eps)
        assertFalse("autoplay stops at the end of the video", c.isPlaying)
        c.seek(0f)
        c.frameButton(-1)
        assertEquals(0f, c.time, eps)
    }

    @Test fun skipStaysInsideTheVideo() {
        val c = LoopController().apply { duration = 30f; time = 2f }
        c.skip(-SKIP_SEC)
        assertEquals(0f, c.time, eps)
        c.seek(28f)
        c.skip(SKIP_SEC)
        assertEquals(30f, c.time, eps)
    }

    @Test fun backFromLoopingAsksForASpeedAgain() {
        val c = looping(Speed.X1)
        c.back()
        assertEquals(RevolutionStep.Speed, c.step)
        assertTrue(c.pickingSpeed)
        c.back()
        assertEquals(RevolutionStep.SetB, c.step)
        assertFalse(c.pickingSpeed)
    }

    @Test fun savedLoopOpensAtItsSpeedWithoutThePicker() {
        val c = LoopController().apply { duration = 60f }
        val seg = SegmentEntity(id = 3, videoId = "v", label = "x", startSec = 5f, endSec = 7f, source = "user")
        c.playSavedLoop(seg, Speed.Frames)
        assertEquals(RevolutionStep.Looping, c.step)
        assertFalse(c.pickingSpeed)
        assertTrue(c.frameMode)
        assertEquals(5f, c.time, eps)
    }

    @Test fun stopReturnsToTheSpeedFromBeforeRevolution() {
        val c = LoopController().apply { duration = 60f; time = 10f; defaultSpeed = Speed.X0_5 }
        c.setSpeed(Speed.X0_75)
        c.start(); c.setA(); c.time = 12f; c.setB()
        assertEquals(Speed.X0_5, c.speed)
        c.setSpeed(Speed.Frames) // changed while looping
        c.stop()
        assertEquals(RevolutionStep.Off, c.step)
        assertEquals(Speed.X0_75, c.speed)
        assertFalse(c.frameMode)
    }

    private val section = SegmentEntity(id = 3, videoId = "v", label = "x", startSec = 5f, endSec = 7f, source = "user")

    @Test fun loopsKeepTheSoundUnlessTheSettingIsOn() {
        assertFalse(looping(Speed.X1).muted)
    }

    @Test fun muteLoopsMutesOnceTheLoopStartsUntilStop() {
        val c = LoopController().apply { duration = 60f; time = 10f; defaultSpeed = Speed.X1; muteLoops = true }
        c.start(); c.setA(); c.time = 12f
        assertFalse("still setting it up", c.muted)
        c.setB()
        assertTrue(c.muted)
        c.stop()
        assertFalse(c.muted)
    }

    @Test fun goingBackToSetBBringsTheSoundBack() {
        val c = LoopController().apply { duration = 60f; muteLoops = true }
        c.playSavedLoop(section, Speed.X1)
        c.back()
        assertTrue(c.muted)
        c.back()
        assertEquals(RevolutionStep.SetB, c.step)
        assertFalse(c.muted)
    }

    @Test fun soundTurnedOnDuringALoopStaysOnUntilTheNextLoop() {
        val c = LoopController().apply { duration = 60f; muteLoops = true }
        c.playSavedLoop(section, Speed.X1)
        c.toggleMute()
        c.back(); c.pickSpeed(Speed.X0_5)
        assertEquals(RevolutionStep.Looping, c.step)
        assertFalse(c.muted)
        c.stop()
        c.playSavedLoop(section, Speed.X1)
        assertTrue(c.muted)
    }

    @Test fun mutedWithTheButtonStaysMutedAfterTheLoop() {
        val c = LoopController().apply { duration = 60f; muteLoops = true }
        c.toggleMute()
        c.playSavedLoop(section, Speed.X1)
        c.stop()
        assertTrue(c.muted)
        assertTrue(c.userMuted)
    }

    @Test fun cancelAndSavedLoopsAlsoRestoreTheSpeed() {
        val c = LoopController().apply { duration = 60f; time = 10f }
        c.start(); c.back() // Cancel at Set A
        assertEquals(Speed.X1, c.speed)
        val seg = SegmentEntity(id = 3, videoId = "v", label = "x", startSec = 5f, endSec = 7f, source = "user")
        c.playSavedLoop(seg, Speed.X0_25)
        assertEquals(Speed.X0_25, c.speed)
        c.stop()
        assertEquals(Speed.X1, c.speed)
    }
}
