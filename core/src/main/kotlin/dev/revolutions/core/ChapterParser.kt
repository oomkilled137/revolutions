package dev.revolutions.core

/**
 * Pulls YouTube-style chapter timestamps out of a video description:
 *   "0:00 Intro", "1:23 - Trapeze", "[01:05:10] Dismount", "Bind 2:40"
 * Returns segments with end = next chapter's start (last one open-ended).
 * Requires >= 2 timestamps so a lone "check out 3:15" doesn't become a chapter list.
 */
object ChapterParser {
    /** Bump whenever the parsing rules change, so the server parses stored descriptions again (#24). */
    const val VERSION = 1

    private val ts = Regex("""(?<![\d:])(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?![\d:])""")

    data class Chapter(val label: String, val start: Float, val end: Float?)

    fun parse(description: String): List<Chapter> {
        val raw = description.lineSequence().mapNotNull { line ->
            val m = ts.find(line) ?: return@mapNotNull null
            val (h, mnt, s) = m.destructured
            val sec = (h.toIntOrNull() ?: 0) * 3600 + mnt.toInt() * 60 + s.toInt()
            val label = line.removeRange(m.range)
                .trim()
                .trim('-', '–', '—', '|', ':', '[', ']', '(', ')', ' ')
                .ifBlank { "Part" }
            sec.toFloat() to label
        }.distinctBy { it.first }.sortedBy { it.first }.toList()

        if (raw.size < 2) return emptyList()
        return raw.mapIndexed { i, (start, label) ->
            Chapter(label, start, raw.getOrNull(i + 1)?.first)
        }
    }
}
