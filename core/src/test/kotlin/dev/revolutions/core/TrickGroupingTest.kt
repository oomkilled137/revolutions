package dev.revolutions.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrickGroupingTest {
    private data class V(val title: String, val channel: String = "", val userTrick: String? = null)

    private fun group(vararg videos: V, aliases: Map<String, String> = emptyMap()) =
        TrickGrouping.group(videos.toList(), aliases, { it.title }, { it.channel }, { it.userTrick })

    @Test fun groupsTheSameTrickAcrossChannels() {
        val r = group(
            V("1A - Spirit Bomb - SLUSNY yoyo Tutorials", "SLUSNY"),
            V("ATC Tutorial - Spirit Bomb", "Average Throwers Club"),
            V("Weekly vlog"),
        )
        assertEquals(1, r.groups.size)
        assertEquals("Spirit Bomb", r.groups[0].name)
        assertEquals(2, r.groups[0].items.size)
        assertEquals(listOf("Weekly vlog"), r.unmatched.map { it.title })
    }

    @Test fun userTrickWinsAndBlankMeansNone() {
        val r = group(V("ATC Tutorial - Spirit Bomb", userTrick = "Kwyjibo"), V("Trapeze Tutorial", userTrick = ""))
        assertEquals(listOf("Kwyjibo"), r.groups.map { it.name })
        assertEquals(1, r.unmatched.size)
    }

    @Test fun aliasesRenameByKey() {
        val key = TrickNamer.name("ATC Tutorial - Spirit Bomb")!!.key
        val r = group(V("ATC Tutorial - Spirit Bomb"), aliases = mapOf(key to "Genki Dama"))
        assertEquals("Genki Dama", r.groups.single().name)
        assertNull(TrickGrouping.trickOf("Weekly vlog", "", null, emptyMap()))
    }

    @Test fun displayNamePrefersCapitals() {
        assertEquals("Eli Hops", TrickGrouping.displayName(listOf("eli hops", "eli hops", "Eli Hops")))
        assertEquals("Eli Hops", TrickGrouping.displayName(listOf("eli hops")))
    }
}
