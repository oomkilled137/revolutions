package dev.revolutions.data

import dev.revolutions.data.Classifier.OTHER
import dev.revolutions.data.Classifier.TUTORIAL
import org.junit.Assert.assertEquals
import org.junit.Test

/** Titles are real uploads from the built-in channels. */
class ClassifierTest {
    private fun kind(title: String, durationSec: Int? = 300, wasLive: Boolean = false) =
        Classifier.classify(title, durationSec, wasLive)

    @Test fun tutorials() {
        listOf(
            "2A Terminology: Rhythm and Tempo",
            "Learn the Brain Twister Yo-Yo Trick",
            "Kamikaze - Yo-Yo Trick Tutorial",
            "Learn this trick in 30 seconds #shorts",
        ).forEach { assertEquals(it, TUTORIAL, kind(it, durationSec = 40)) }
    }

    @Test fun businessUpdatesVlogsAndStreamsAreOther() {
        listOf(
            "G2HQ LIVE - 12.11.24",
            "10-30-19 Life update - Banshee SS - Respawn - Showdown Bracket - G2 HQ Sold",
            "YoYo Showdown Saturday #23 Adam Schultz vs Andrew Maider",
            "G2 YoYos Baby Gender Reveal - Vlog 181",
            "MMYY - 4.3.23 - Huge Birthday Sale Recap",
            "Invictus Yoyo by Thesis - 90 Second Review",
            "Yoyo News Update 11-10-16",
            "[September 27th. 10PM EDT] Yo-Yo Live Stream REWIND TV",
            "MMYY 11.30.26 Week of wonders, new trick tutorial drops",
            "MMYY - 2.17.25 - YoYo Tariffs, ATC Challenge has exploded, Protos!",
        ).forEach { assertEquals(it, OTHER, kind(it)) }
    }

    @Test fun longLivestreamIsOtherEvenWithTutorialTitle() {
        assertEquals(OTHER, kind("Trick tutorial Q and A", durationSec = 2 * 3600, wasLive = true))
    }

    @Test fun shortPremiereStillCounts() {
        assertEquals(TUTORIAL, kind("Gyroscopic Flop Tutorial", durationSec = 8 * 60, wasLive = true))
    }

    @Test fun noSignalIsOther() {
        assertEquals(OTHER, kind("That New YoYo H Y P E"))
    }

    @Test fun durations() {
        assertEquals(3723, Classifier.parseDuration("PT1H2M3S"))
        assertEquals(59, Classifier.parseDuration("PT59S"))
        assertEquals(90000, Classifier.parseDuration("P1DT1H"))
        assertEquals(null, Classifier.parseDuration("garbage"))
        assertEquals(null, Classifier.parseDuration(null))
    }

    @Test fun contestResultsAreOther() {
        listOf(
            "YYMCR 2016 1A ADVANCED - 2nd Eliska Chylikova",
            "BYK 2014 1A Intermediate 13th Lukas Fajmon",
            "TYC-intermediate-42th-Filip Bodnár",
            "HRYZ-2012-1A-intermediate-11th-Veronika-Dlesková",
        ).forEach { assertEquals(it, OTHER, kind(it)) }
        assertEquals(TUTORIAL, kind("5th Dimension - Yo-Yo Trick Tutorial"))
    }
}
