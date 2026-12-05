package dev.revolutions.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Titles and descriptions are real uploads from the built-in channels. */
class ElementsTest {
    private fun found(text: String) = Elements.find(text).toSet()
    private fun scan(title: String, description: String = "") = Elements.scan(title, description)
    private fun untimed(title: String, description: String = "") = scan(title, description).filter { it.sec == null }.map { it.element }.toSet()

    @Test fun findsElementsNamedInADescription() {
        assertEquals(
            setOf("slack", "ripcord", "trapeze", "whip"),
            found("Supercharger is one of Jake Elliott's original yoyo string tricks which utilizes a Yuuki Slack, Ripcord, Trapeze and his Brother Slack, and a cool whip to finish the trick."),
        )
        assertEquals(
            setOf("suicide", "chopstick", "bind"),
            found("incorporates Gorilla Style elements, a suicide, chopstick mount transition, and an exciting bind."),
        )
        assertEquals(setOf("double-or-nothing"), found("The Matrix is a combination of Double or Nothing and Reverse Flips."))
    }

    @Test fun longestNameWins() {
        assertEquals(listOf("plastic-whip"), Elements.find("3A - Two Handed Plastic Whip - SLUSNY Yoyo Tutorials"))
        assertEquals(listOf("trapeze"), Elements.find("How to do the Man on the Flying Trapeze"))
        assertEquals(listOf("green-triangle"), Elements.find("Green Triangle mount"))
        assertEquals(listOf("split-bottom"), Elements.find("Learn the Split-Bottom Mount Yoyo Trick."))
    }

    @Test fun pluralsAndPunctuation() {
        assertEquals(setOf("slack", "laceration", "eli-hop"), found("Slacks, lacerations & Eli Hops!"))
        assertEquals(setOf("mach-5"), found("1 MIN Mach 5 Essential yoyotricks"))
        assertEquals(setOf("one-and-a-half"), found("from a 1.5 mount"))
    }

    @Test fun theMostSpecificElementOfATypeWins() {
        assertEquals(listOf("beefhook"), Elements.find("Throw hand hook a.k.a. Beefhook yoyo trick tutorial").distinct())
        assertEquals(listOf("tension-hook"), Elements.find("Reverse Tension Hook Variation"))
        assertEquals(listOf("hook"), Elements.find("1A - Hook - SLUSNY yoyo Tutorials"))
        assertEquals(listOf("one-and-a-half-gt", "green-triangle"), Elements.find("1.5 GT→GT Combo"))
        assertEquals(listOf("reverse-gt"), Elements.find("Reverse Green Triangle"))
        assertEquals(listOf("brent-stole"), Elements.find("Reverse Brent Stole"))
        assertEquals(listOf("ninja-vanish"), Elements.find("Rejection to ninja vanish").drop(1))
        assertEquals(listOf("barrel-roll"), Elements.find("Chopstick Barrel Roll").drop(1))
        assertEquals(listOf("boingy-boing"), Elements.find("Boingy-Boingy"))
    }

    @Test fun typesHoldTheirElements() {
        assertEquals("triangle", Elements.top("brent-stole"))
        assertEquals("triangle", Elements.top("green-triangle"))
        assertEquals("hook", Elements.top("hook"))
        assertEquals("laceration", Elements.top("laceration"))
        assertTrue(Elements.members("hook").any { it.key == "beefhook" })
        // An element sits in its type's section.
        assertEquals(Elements.Kind.Mount, Elements.get("ninja-vanish")?.kind)
        assertEquals(setOf("whip") + Elements.members("whip").map { it.key }, Elements.expand(setOf("whip")))
        // Every type exists, and a type comes before its elements in the list.
        val at = Elements.all.withIndex().associate { (i, e) -> e.key to i }
        Elements.all.forEach { e -> e.type?.let { assertTrue(e.key, (at[it] ?: Int.MAX_VALUE) < at.getValue(e.key)) } }
    }

    @Test fun techAndRailAreCombos() {
        assertEquals(setOf("tech", "green-triangle"), found("Easy Tech GT Combo"))
        assertEquals(Elements.Kind.Combo, Elements.get("tech")?.kind)
        assertEquals(Elements.Kind.Combo, Elements.get("speed-rail")?.kind)
        assertEquals(setOf("rail"), found("[Basic GODSPEED 2] Godspeed Combo"))
    }

    @Test fun pictureTricks() {
        assertEquals(setOf("star", "tower"), found("STAR TO PACMAN TO TOWER").minus("pacman"))
        assertEquals(setOf("eiffel-tower"), found("4A - Star To Eiffel - SLUSNY Yoyo Tutorials").minus("star"))
        assertEquals(setOf("ladder", "picture"), found("Ladder picture combo - Yoyo trick tutorial"))
        assertTrue(found("Yoyo Trick Sport Ladder 1a #21 Iron Whip").none { it == "ladder" })
        assertTrue(found("Trick #7 of the yoyo string trick ladder, Trapeze.").none { it == "ladder" })
        assertEquals(setOf("ladder"), found("1A Ladder: Making ladder structure with string"))
        // Picture holds Tower, which holds Eiffel Tower.
        assertEquals(listOf("tower", "picture"), Elements.ancestors("eiffel-tower"))
        assertEquals("picture", Elements.top("eiffel-tower"))
        assertEquals(Elements.Kind.Element, Elements.get("eiffel-tower")?.kind)
        assertTrue("eiffel-tower" in Elements.expand(setOf("picture")))
        assertEquals(listOf("tower", "star", "ladder", "rock-the-baby", "meteor", "pacman"), Elements.members("picture").map { it.key })
        assertEquals(setOf("one-handed-star"), found("1A - One Handed Star - SLUSNY Yoyo Tutorial"))
    }

    @Test fun branding() {
        assertEquals(setOf("branding"), found("Double Branding combo"))
        assertEquals(setOf("branding"), found("ブランディング"))
        assertTrue(found("Our favourite yoyo brand, and other brands").isEmpty())
    }

    @Test fun slackicideIsShownForSuicides() {
        assertEquals("Slackicide", Elements.get("suicide")?.name)
        assertEquals(setOf("suicide"), found("Learn the Slackicide"))
        assertEquals(setOf("suicide"), found("Suicides and slackicides"))
    }

    @Test fun fingerspinsAndGrinds() {
        assertEquals(setOf("fingerspin"), found("Fingerspins for beginners"))
        assertEquals(setOf("fingerspin"), found("a finger spin, or a Finger-Spin"))
        assertEquals(setOf("grind", "laceration", "slack"), found("[No.405] Laceration Grind to Slack"))
        assertEquals(setOf("grind", "bind"), found("Learn Three 1A Yoyo Grind Binds"))
        assertEquals(setOf("grind"), found("アームグラインド"))
    }

    @Test fun everydayWordsAreNotElements() {
        assertTrue(found("music: hip hop beat").isEmpty())
        assertTrue(found("That's a wrap, thanks for watching").isEmpty())
        assertTrue(found("rock and roll").isEmpty())
        assertTrue(found("2. Wrap the string around the yo-yo.").isEmpty())
        assertTrue(found("Installation and staller words: whipped cream, hooked on bindings").isEmpty())
    }

    @Test fun katakanaInJapaneseTitles() {
        assertEquals(setOf("trapeze"), found("【YYR 3A TRICK TUTORIAL】 ツーハンドインバーテッドトラピーズ"))
        assertEquals(setOf("triangle", "whip"), found("【YYR 3A TRICK TUTORIAL】キンクトライアングル（スイッチバック&ウィップ）"))
        assertEquals(setOf("hook", "green-triangle"), found("【YYR 1A TRICK TUTORIAL】右フックグリーントライアングル"))
        // Plastic whip is counted once, not also as a whip.
        assertEquals(listOf("plastic-whip"), Elements.find("プラスチックウィップ"))
    }

    @Test fun gearShopsAndLinksAreIgnored() {
        val d = """
            Yoyo tutorial to flashy slack catch trick by Ryota Ogi.
            Right handed version: https://youtu.be/AL16Bpzf-eA
            String: Kitty String fat - http://amzn.to/2huBisR
            Yo-Yo: Hook by Example Brand
            Music: Max McFerren - Wrap Party
            Check out the Trapeze tutorial: https://youtu.be/x
            #yoyo #whip #yoyotricks
        """.trimIndent()
        assertEquals(setOf("slack"), untimed("Left handed: Ryota Ogi tutorial - Slack catch yoyo trick", d))
    }

    @Test fun chaptersGiveTimes() {
        val d = """
            Learn the combo.
            0:00 Intro
            0:42 Trapeze and slack
            1:30 Double or nothing
            2:10 Bind
        """.trimIndent()
        val m = scan("Combo tutorial", d)
        assertTrue(Elements.Mention("trapeze", 42f) in m)
        assertTrue(Elements.Mention("slack", 42f) in m)
        assertTrue(Elements.Mention("double-or-nothing", 90f) in m)
        assertTrue(Elements.Mention("bind", 130f) in m)
        // Timed mentions aren't repeated without a time.
        assertTrue(m.none { it.sec == null })
    }

    @Test fun titleAloneCounts() {
        assertEquals(setOf("whip"), untimed("[No.372]🪀Today's Yo-Yo Trick & Tutorial: Full Loop String Big Whip #yoyo #yoyotricks"))
        assertEquals(setOf("hidemasa-hook"), untimed("High Speed Breakdown: Hidemasa Hook"))
    }

    @Test fun keysAreUniqueAndNamed() {
        assertEquals(Elements.all.size, Elements.all.map { it.key }.distinct().size)
        Elements.all.forEach { assertTrue(it.key, it.names.isNotEmpty()) }
    }
}
