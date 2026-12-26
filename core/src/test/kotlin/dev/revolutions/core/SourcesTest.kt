package dev.revolutions.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourcesTest {
    @Test fun sourceOfIds() {
        assertEquals(Source.YOUTUBE, Source.of("dQw4w9WgXcQ"))
        assertEquals(Source.YOUTUBE, Source.of("UCabcdefghijklmnopqrstuv"))
        assertEquals(Source.INSTAGRAM, Source.of("ig:Cq8ZsoTt9PB"))
        assertEquals(Source.INSTAGRAM, Source.of("ig:@shabibo"))
    }

    @Test fun idsRoundTrip() {
        assertEquals("ig:Cq8ZsoTt9PB", Instagram.videoId("Cq8ZsoTt9PB"))
        assertEquals("Cq8ZsoTt9PB", Instagram.shortcode("ig:Cq8ZsoTt9PB"))
        assertEquals("ig:@yo.tricks_1", Instagram.channelId("Yo.Tricks_1"))
        assertEquals("yo.tricks_1", Instagram.username("ig:@yo.tricks_1"))
        assertNull(Instagram.shortcode("dQw4w9WgXcQ"))
        assertNull(Instagram.shortcode("ig:@someone"))
        assertTrue(Instagram.isVideoId("ig:ChzmJokpb__"))
        assertFalse(Instagram.isVideoId("ig:a b"))
        assertFalse(Instagram.isChannelId("ig:Cq8ZsoTt9PB"))
    }

    @Test fun postLinks() {
        assertEquals("Cq8ZsoTt9PB", Instagram.postShortcode("https://www.instagram.com/reel/Cq8ZsoTt9PB/?igsh=MWQ1ZGUxMzBkMA=="))
        assertEquals("BVei4tyAkKx", Instagram.postShortcode("https://instagram.com/p/BVei4tyAkKx/"))
        assertEquals("ChzmJokpb__", Instagram.postShortcode("Look at this https://www.instagram.com/reels/ChzmJokpb__"))
        assertEquals("C1a2b3c4d5e", Instagram.postShortcode("https://www.instagram.com/someone/reel/C1a2b3c4d5e/"))
        assertNull(Instagram.postShortcode("https://www.instagram.com/someone/"))
        assertNull(Instagram.postShortcode("https://youtu.be/dQw4w9WgXcQ"))
    }

    @Test fun accountReferences() {
        assertEquals("shabibo", Instagram.accountUsername("https://www.instagram.com/Shabibo/"))
        assertEquals("yotricks", Instagram.accountUsername("instagram.com/yotricks?hl=en"))
        assertEquals("yo.tricks", Instagram.accountUsername("ig:@yo.tricks"))
        assertNull(Instagram.accountUsername("https://www.instagram.com/reel/Cq8ZsoTt9PB/"))
        assertNull(Instagram.accountUsername("https://www.instagram.com/explore/"))
        assertNull(Instagram.accountUsername("@yotricks"))
        assertNull(Instagram.accountUsername("yoyo tricks"))
    }

    @Test fun titlesFromCaptions() {
        assertEquals("Kwijibo tutorial, slow motion", Instagram.title("Kwijibo tutorial, slow motion\n\n#yoyo #yoyotricks", "someone"))
        // Hashtag-only and mention-only lines are skipped.
        assertEquals("Trapeze and his brother", Instagram.title("#yoyo #1a\n@clyw @yoyoexpert\nTrapeze and his brother", null))
        assertEquals("Instagram video by @someone", Instagram.title("#yoyo", "someone"))
        assertEquals("Instagram video", Instagram.title(null, null))
        val long = "Took the Rugrats to City View Park for a stroll this afternoon, not a puddle was safe and everyone had a great time with it"
        val t = Instagram.title(long, null)
        assertTrue(t.endsWith("…") && t.length <= 101, t)
        assertTrue(long.startsWith(t.removeSuffix("…")))
    }

    @Test fun captionsGoThroughTheTrickNamer() {
        // The same path as a YouTube title: the first line names the trick.
        val title = Instagram.title("Kwijibo tutorial\n#yoyotricks", "someone")
        assertEquals(Classifier.TUTORIAL, Classifier.classify(title, null, false))
        assertEquals("Kwijibo", TrickNamer.name(title, "someone")?.name)
    }
}
