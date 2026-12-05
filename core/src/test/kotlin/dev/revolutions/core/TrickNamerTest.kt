package dev.revolutions.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Titles are real uploads from the built-in channels. */
class TrickNamerTest {
    private fun name(title: String, channel: String = "") = TrickNamer.name(title, channel)

    @Test fun picksTheTrickOutOfBranding() {
        mapOf(
            "1A - Spirit Bomb - SLUSNY yoyo Tutorials" to "Spirit Bomb",
            "ATC Tutorial - Spirit Bomb" to "Spirit Bomb",
            "G Squared Tutorial - Jade Whip" to "Jade Whip",
            "High Speed Breakdown: Brent Stole" to "Brent Stole",
            "Mike Marshall - Slack to Upside Down Triangle TUTORIAL" to "Slack to Upside Down Triangle",
            "4A Offstring Yoyo Trick Tutorial #16: Magic Trick" to "Magic",
            "Trick #16 - Four Drops" to "Four Drops",
            "Hunter Feuerstein | Jamaican Flag and Star Yoyo Tutorial" to "Jamaican Flag and Star",
            "How to do the yo-yo trick seasick" to "seasick",
        ).forEach { (title, expected) -> assertEquals(title, expected, name(title, "SLUSNY yoyos")?.name) }
    }

    @Test fun creditsAndTagsAreNotTheTrick() {
        assertEquals("Fury Cake", name("Fury Cake Yoyo Trick - Learn How", "YoTricks")?.name)
        assertEquals("Sinatra", name("The Sinatra YoYo Trick - Paul Kerbel Tutorial", "YoTricks")?.name)
        assertEquals("Barber's Pole", name("Learn the Barber's Pole 1A Yoyo Trick - Evan Nagao Tutorials", "YoTricks")?.name)
        assertEquals("Mini Ninja Vanish", name("Mini Ninja Vanish Yoyo Trick - Tyler Severance Bite Sized Tutorials", "YoTricks")?.name)
        assertEquals("Swipe Double Green Triangle", name("Learn Swipe Double Green Triangle Yoyo Trick - Tyler Severance Bite Sized Tricks.", "YoTricks")?.name)
        assertEquals("Neverland", name("Neverland YoYo Trick - Tessa Tutorials", "YoTricks")?.name)
        assertEquals(
            "Wrist Mount Entry Variation",
            name("[No.545]🪀Today's Yo-Yo Trick & Tutorial: Wrist Mount Entry Variation #yoyo #yoyotricks #ヨーヨー", "Yo-Yo Store REWIND (English Channel)")?.name,
        )
        // Different players' tech combos are different tricks; a named trick keeps its name.
        assertEquals("Jensen Kimmitt's Tech combo", name("Jensen Kimmitt tutorial - Tech yoyo combo", "mrmatio")?.name)
        assertEquals("Slack catch", name("Ryota Ogi tutorial - Slack catch yoyo trick", "mrmatio")?.name)
        assertEquals("Jensen Kimmitt's Tech combo", name("Left handed: Jensen Kimmitt tutorial - Tech yoyo combo", "mrmatio")?.name)
        assertNull(name("[YoYo Tutorial] Tech Combo", "Junyi Lin"))
        assertEquals("Ripcord", name("Learn the Ripcord Yoyo Trick - Yoyo String Trick", "YoTricks")?.name)
        assertEquals("Skin the Gerbil", name("🐹 Learn Skin the Gerbil Yoyo Trick - Combo  #shorts", "YoTricks")?.name)
        assertEquals("Upside Down Triangle", name("Mike Marshall - Upside Down Triangle Tutorial")?.name)
    }

    /** Bracketed taglines and series tags are split off like dashed ones. */
    @Test fun bracketsAreSeparators() {
        val rewind = "Yo-Yo Store REWIND (English Channel)"
        mapOf(
            "[Popular & Important!] Tension Hook [REWIND Yo-Yo Trick Tutorial] #yoyo #tutorial #yoyotricks" to "Tension Hook",
            "[Super Mysterious] Corkscrew [REWIND Yo-Yo Trick Tutorial] #yoyo #yoyotricks #tutorial" to "Corkscrew",
            "[Pro Trick] Ghost Bind (Aerial Bind) [REWIND Yo-Yo Trick Tutorial] #yoyo #yoyotricks" to "Ghost Bind Aerial Bind",
            "[1 MIN TUTORIAL] How to do Split Bottom Mount [REWIND Essential Yo-Yo Tricks] #yoyo #yoyotricks" to "Split Bottom Mount",
            "How to do a Gunslinger [REWIND Essential Yo-Yo Tricks] #yoyo #yoyotricks" to "Gunslinger",
        ).forEach { (title, expected) -> assertEquals(title, expected, name(title, rewind)?.name) }

        val yyr = "Yoyorecreation"
        mapOf(
            "【YYR 1A TRICK TUTORIAL】Slap Slack" to "Slap Slack",
            "【IN-DEPTH】Laceration Tower【YYR TUTORIAL】" to "Laceration Tower",
            "【YYR 1A TRICK TUTORIAL】ZJ" to "ZJ",
            "【YYR 1A TRICK TUTORIAL】ポゴ" to "ポゴ",
            "【YYR 3A TRICK TUTORIAL】キンクトライアングル（スイッチバック&ウィップ）" to "キンクトライアングル スイッチバック&ウィップ",
        ).forEach { (title, expected) -> assertEquals(title, expected, name(title, yyr)?.name) }

        // "YoYo Tutorial" isn't a credit, so a generic combo stays unmatched.
        assertNull(name("[YoYo Tutorial] Slack Combo", "Junyi Lin"))
    }

    @Test fun whoATutorialIsForIsNotTheTrick() {
        assertEquals("Tsunami Bomb", name("Tsunami Bomb - Tutorial for Average Throwers Club")?.name)
        assertEquals("Kamikaze", name("Kamikaze - yoyo lesson by Jake")?.name)
    }

    @Test fun sameTrickAcrossChannelsSharesAKey() {
        val keys = listOf(
            name("G Squared Tutorial - Eli Hops"),
            name("1A - Eli Hops - SLUSNY yoyo Tutorials", "SLUSNY yoyos"),
        ).map { it!!.key }
        assertEquals(keys[0], keys[1])
        assertEquals(name("Trick Tutorial - 4 Drops")!!.key, name("Trick #16 - Four Drops")!!.key)
        assertEquals(name("1A - Buddha´s Revenge - SLUSNY yoyo Tutorials", "SLUSNY yoyos")!!.key, name("Buddha's Revenge Tutorial")!!.key)
    }

    @Test fun styleAndSlackKeepTricksApart() {
        assertNotEquals(name("High Speed Breakdown: 5A Eli Hops")!!.key, name("G Squared Tutorial - Eli Hops")!!.key)
        assertEquals("5A", name("High Speed Breakdown: 5A Eli Hops")!!.style)
        assertEquals("4A", name("SLUSNY - Offstring Whip - Tutorial")!!.style)
        assertNotEquals(name("1A - Slack Trapeze - SLUSNY yoyo Tutorials", "SLUSNY yoyos")!!.key, name("1A - Trapeze - SLUSNY yoyo Tutorials", "SLUSNY yoyos")!!.key)
    }

    @Test fun leavesUnclearTitlesUnmatched() {
        listOf(
            "Amazing GLOW Yoyo Tricks MUST SEE",
            "Crazy slack yoyo trick!",
            "YYMCR 2016 1A ADVANCED - 2nd Eliska Chylikova",
            "G2 Trick Circle #004",
        ).forEach { assertNull(it, name(it)) }
    }
}
