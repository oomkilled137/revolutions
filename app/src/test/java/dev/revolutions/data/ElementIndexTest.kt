package dev.revolutions.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ElementIndexTest {
    private fun video(id: String, title: String = id) =
        VideoWithChannel(VideoEntity(id = id, channelId = "c", title = title, publishedAt = "", thumbnailUrl = null), "Channel")

    private val rows = listOf(
        VideoElement(videoId = "a", element = "slack"),
        VideoElement(videoId = "a", element = "trapeze", sec = 42f),
        VideoElement(videoId = "b", element = "slack"),
        VideoElement(videoId = "b", element = "whip"),
        VideoElement(videoId = "loose", element = "whip"),
    )
    private val index = ElementIndex(rows.groupBy { it.videoId })
    private val trick = TrickGroup("1A|combo", "Combo", "1A", listOf(video("a"), video("b")))

    @Test fun mountsComeFirstForAVideo() {
        assertEquals(listOf("trapeze", "slack"), index.of("a"))
        assertEquals(listOf(ElementIndex(rows.groupBy { it.videoId }).timed("a").single().sec), listOf(42f))
    }

    @Test fun aTricksElementsAreOrderedByHowManyVideosNameThem() {
        assertEquals(listOf("slack" to 2, "trapeze" to 1, "whip" to 1), index.of(trick))
    }

    @Test fun hidingAnElementHidesItsVideosAndTricks() {
        assertTrue(index.hides("b", setOf("whip")))
        assertFalse(index.hides("a", setOf("whip")))
        assertTrue(index.hides(trick, setOf("whip")))
        assertFalse(index.hides(trick, emptySet()))
    }

    @Test fun hidingATypeHidesItsElements() {
        val i = ElementIndex(listOf(VideoElement(videoId = "x", element = "beefhook")).groupBy { it.videoId })
        assertTrue(i.hides("x", setOf("hook")))
        assertTrue(i.hides("x", setOf("beefhook")))
        assertFalse(i.hides("x", setOf("tension-hook")))
    }

    @Test fun aTypeCountsItsElements() {
        val i = ElementIndex(listOf(
            VideoElement(videoId = "a", element = "beefhook"),
            VideoElement(videoId = "b", element = "hook"),
        ).groupBy { it.videoId })
        val idx = TrickIndex(listOf(trick), emptyList())
        val hook = i.summary(idx).single { it.element.key == "hook" }
        assertEquals("1 element  ·  1 trick", hook.counts)
        assertEquals(setOf("hook", "beefhook"), i.summary(idx, exact = true).map { it.element.key }.toSet())
    }

    @Test fun typesInsideTypesCountEverythingUnderThem() {
        val i = ElementIndex(listOf(VideoElement(videoId = "a", element = "eiffel-tower")).groupBy { it.videoId })
        val idx = TrickIndex(listOf(trick), emptyList())
        val s = i.summary(idx).associateBy { it.element.key }
        assertEquals("1 element  ·  1 trick", s.getValue("picture").counts) // Tower
        assertEquals("1 element  ·  1 trick", s.getValue("tower").counts) // Eiffel Tower
        assertTrue(i.hides("a", setOf("picture")))
    }

    @Test fun summaryListsTricksAndUnmatchedVideos() {
        val s = index.summary(TrickIndex(listOf(trick), listOf(video("loose")))).associateBy { it.element.key }
        assertEquals(setOf("trapeze", "slack", "whip"), s.keys)
        assertEquals("1 trick  ·  1 other video", s.getValue("whip").counts)
        assertEquals("1 trick", s.getValue("slack").counts)
    }
}
