package dev.revolutions.data

import dev.revolutions.data.Classifier.CONTEST
import dev.revolutions.data.Classifier.OTHER
import dev.revolutions.data.Classifier.TUTORIAL
import org.junit.Assert.assertEquals
import org.junit.Test

/** Titles are real uploads from the built-in channels. */
class ClassifierTest {
    private fun kind(title: String, durationSec: Int? = 300, wasLive: Boolean = false, contestChannel: Boolean = false) =
        Classifier.classify(title, durationSec, wasLive, contestChannel)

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

    @Test fun contestFootageOnAnyChannelIsContest() {
        listOf(
            // SLUSNY yoyoshop's Czech contests: a placing names a division that looks like a level.
            "YYMCR 2016 1A ADVANCED - 2nd Eliska Chylikova",
            "BYK 2014 1A Intermediate 13th Lukas Fajmon",
            "TYC-intermediate-42th-Filip Bodnár",
            "HRYZ-2012-1A-intermediate-11th-Veronika-Dlesková",
            // Jacob Gross's showdowns.
            "YoYo Showdown Saturday #23 Adam Schultz vs Andrew Maider",
            "Showdown 2019 Group 4 - Connor Seals, Kyle Kosarek, Andrew Bergen, Ahmad Kharisma",
            "Showdown Finals - Jakub Plader Vs Dario Circle",
            // Contest channels' titles, judged without knowing the channel.
            "#WYYC2026 Junior Freestyle Prelim 40th Place - Yosuke SHIBATA - World YoYo Contest 2026",
            "Adrian Velez - 1st Place - 1A Final - MN States 2026 - Presented by Yoyo Contest Central",
            "Arata Imai (JP): 2A Finals - AP Yo-Yo Open 2026",
            "NYYC 2017 4A Finals 1st Place   Philip White",
            "Czech Yoyo Nationals 2026   Battle   Nosek vs Kucerov",
            "KNYC2026 SIDETRACK 1A Final 8th 이준호",
            "#JJ26 OpenA 22nd Kikunoshin Yamamoto",
            "[AXELYC 2025] 1A Preliminary 17th - 44nollieYoshinori",
            // Canopy Collection's showdowns.
            "Leonid Nemchik vs Aliyah Tan at Stargazing Night Yo yo Battle Osaka #canopycollection",
            "Showdown Saturday #8 Loris Rosa Vs Patrick Canny",
        ).forEach { assertEquals(it, CONTEST, kind(it)) }
        // A lesson that mentions a contest or a placing is still a lesson.
        assertEquals(TUTORIAL, kind("5th Dimension - Yo-Yo Trick Tutorial"))
        assertEquals(TUTORIAL, kind("How to write a contest freestyle - tips"))
        assertEquals(TUTORIAL, kind("Battle Axe - Yo-Yo Trick"))
        // Comparing two things isn't a battle.
        assertEquals(TUTORIAL, kind("Gyro Flop vs Reverse Gyro Flop - Tutorial"))
        assertEquals(OTHER, kind("Shutter vs Gnarwhal - Review"))
        // A placing in a date isn't a result.
        assertEquals(OTHER, kind("[September 27th. 10PM EDT] Yo-Yo Live Stream REWIND TV"))
    }

    @Test fun contestChannelUploadsAreContestUnlessPlainlySomethingElse() {
        listOf(
            "AP Yo-yo Open 2026 Official Full Highlights",
            "AP Yo-Yo Open Guest Performance: Rei Iwakura",
            "[After Movie] AXEL YO-YO CUP -2026-",
            "Canopy Collection Presents: Stargazing Night Osaka",
            "Recap video - Czech Yoyo Nationals 2026",
            "#JJ26 Compulsory Trick Basic #03 Taichi Tokumoto",
        ).forEach { assertEquals(it, CONTEST, kind(it, contestChannel = true)) }
        // A whole contest streamed live is still its footage.
        assertEquals(CONTEST, kind("WYYC 2026 Day 3 Live", durationSec = 6 * 3600, wasLive = true, contestChannel = true))
        assertEquals(OTHER, kind("Registration announcement for Nationals 2027", contestChannel = true))
        assertEquals(TUTORIAL, kind("Compulsory trick tutorial: Double or Nothing", contestChannel = true))
    }

    @Test fun contestTitlesAreStillSkippedByTheTrickNamer() {
        assertEquals(true, Classifier.isContestEntry("BYK 2014 1A Intermediate 13th Lukas Fajmon"))
        assertEquals(false, Classifier.isContestEntry("5th Dimension - Yo-Yo Trick Tutorial"))
    }
}
