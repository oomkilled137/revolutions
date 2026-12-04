package dev.revolutions.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private val titles = listOf(
        "Rethinkyoyo Contest Entry - STRING REJECTION TO TOWER",
        "Thumb Pluck Rejection Tower Yoyo Trick Tutorial",
        "Takahiro Iizuka tutorial - Rejection to tower yoyo trick",
        "Rejection Whip",
    )

    @Test fun everyWordInAnyOrder() {
        val s = Search("tower rejection")
        assertTrue(s.matches("Rethinkyoyo Contest Entry - STRING REJECTION TO TOWER"))
        assertFalse(s.matches("Rejection Whip"))
    }

    @Test fun exactPhraseRanksFirstThenGivenOrder() {
        assertEquals(
            listOf(
                "Thumb Pluck Rejection Tower Yoyo Trick Tutorial",
                "Rethinkyoyo Contest Entry - STRING REJECTION TO TOWER",
                "Takahiro Iizuka tutorial - Rejection to tower yoyo trick",
            ),
            Search("rejection tower").filter(titles) { it },
        )
        // Words match inside others ("to" in "Tower"), so the loose match still comes, last.
        assertEquals(
            listOf(
                "Rethinkyoyo Contest Entry - STRING REJECTION TO TOWER",
                "Takahiro Iizuka tutorial - Rejection to tower yoyo trick",
                "Thumb Pluck Rejection Tower Yoyo Trick Tutorial",
            ),
            Search("rejection to tower").filter(titles) { it },
        )
    }

    @Test fun blankOrSpacedQueries() {
        assertEquals(titles, Search("   ").filter(titles) { it })
        val s = Search("  rejection   whip ")
        assertEquals("rejection whip", s.phrase)
        assertEquals("rejection", s.longestWord)
        assertEquals(1, s.rank("1A - Rejection Whip - SLUSNY"))
        assertEquals(0, s.rank("Rejection Whip"))
    }

    @Test fun exactNameBeforeLongerOnes() {
        assertEquals(
            listOf("Tension Hook", "Reverse Tension Hook Combo", "Tension hook variations"),
            Search("tension hook").filter(listOf("Reverse Tension Hook Combo", "Tension Hook", "Tension hook variations")) { it },
        )
    }
}
