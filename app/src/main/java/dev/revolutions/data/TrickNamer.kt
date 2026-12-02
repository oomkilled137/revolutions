package dev.revolutions.data

/**
 * Pulls a trick name out of a tutorial title, so videos teaching the same trick on different
 * channels can be grouped (F15). Titles wrap the name in channel branding, series names,
 * people and play style, usually split by dashes, bars or colons:
 *
 *   "1A - Spirit Bomb - SLUSNY yoyo Tutorials", "ATC Tutorial - Spirit Bomb",
 *   "4A Offstring Yoyo Trick Tutorial #16: Magic Trick", "Trick #16 - Four Drops"
 *
 * The rule: drop the noise words from each part and keep the last part that has anything left.
 * Only titles that clearly say they teach something are named; the rest stay unmatched until
 * the user assigns them. Play style is kept apart from the name: a 5A Eli Hop is not a 1A one.
 */
object TrickNamer {
    data class Trick(val style: String, val name: String) {
        val key get() = "$style|${normalize(name)}"
    }

    const val DEFAULT_STYLE = "1A"

    private val teaches = Regex("""\b(tutorials?|how to|breakdown|lessons?|learn)\b|\b(building )?trick #\d+""", RegexOption.IGNORE_CASE)
    private val style = Regex("""\b([1-5])a\b|\b(offstring)\b|\b(counterweight)\b""", RegexOption.IGNORE_CASE)
    private val emoji = Regex("""[\x{1F000}-\x{1FFFF}\x{2600}-\x{27BF}]""")
    private val separators = Regex("""\s+[-–—|:]\s+|:\s+|\s*\|\s*|\s+-\s*|\s*-\s+""")
    private val noise = Regex(
        """\b(yo-?yo|yoyos?|tutorials?|how to( do)?( the)?|learn( to| the)?|lessons?|tricks?|""" +
            """beginners?|intermediate|advanced|breakdown|slow[- ]?mo(tion)?|high speed|explained|""" +
            """[1-5]a|offstring|counterweight|g2|g squared|atc|average throwers club|part \d+|pt\.? ?\d+|building|remix|""" +
            """day \d+)\b|#\d+""",
        RegexOption.IGNORE_CASE,
    )
    /** "Tutorial for Average Throwers Club", "Lesson by Jake": who it's for or by, not the trick. */
    private val audience = Regex("""\b(tutorials?|lessons?|breakdown)\s+(for|by|from|with|feat\.?|ft\.?)\b.*$""", RegexOption.IGNORE_CASE)
    private val leadingArticle = Regex("""^(the|a|an)\b\s*""", RegexOption.IGNORE_CASE)
    private val numberWords = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")

    /** The trick a tutorial title teaches, or null if it doesn't name one clearly. */
    fun name(title: String, channelTitle: String = ""): Trick? {
        if (!teaches.containsMatchIn(title) || Classifier.isContestEntry(title)) return null
        val name = title.replace(emoji, "").split(separators)
            .map { clean(it, channelTitle) }
            .lastOrNull { it.length > 2 && !it.all(Char::isDigit) }
            ?: return null
        return Trick(styleOf(title), name)
    }

    fun styleOf(title: String): String {
        val m = style.find(title) ?: return DEFAULT_STYLE
        return when {
            m.groupValues[1].isNotEmpty() -> m.groupValues[1] + "A"
            m.groupValues[2].isNotEmpty() -> "4A"
            else -> "5A"
        }
    }

    /** Matching form of a name: case, punctuation, articles, plurals and number words don't count. */
    fun normalize(name: String): String =
        name.lowercase()
            .replace("&", " and ")
            .replace(Regex("""['´’`]s\b"""), "s")
            .replace(Regex("""[^a-z0-9 ]"""), " ")
            .split(' ')
            .filter { it.isNotEmpty() && it !in setOf("the", "a", "an") }
            .map { w -> w.toIntOrNull()?.let { numberWords.getOrNull(it) } ?: w }
            .joinToString(" ") { w ->
                if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("is") && !w.endsWith("us")) w.dropLast(1) else w
            }

    private fun clean(part: String, channelTitle: String): String {
        var s = part
        for (w in channelTitle.split(' ').filter { it.length > 1 }) {
            s = s.replace(Regex("""\b${Regex.escape(w)}\b""", RegexOption.IGNORE_CASE), " ")
        }
        s = s.replace(audience, " ").replace(noise, " ")
            .replace(Regex("""[´’`]"""), "'")
            .replace(Regex("""[^\p{L}\p{N}&'.° ]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '&', '\'', '.')
        return s.replace(leadingArticle, "").trim()
    }
}
