package dev.revolutions.core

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

    /** Bump whenever the naming rules change, so the server names stored videos again (#24). */
    const val VERSION = 1

    private val teaches = Regex("""\b(tutorials?|how to|breakdown|lessons?|learn)\b|\b(building )?trick #\d+""", RegexOption.IGNORE_CASE)
    private val style = Regex("""\b([1-5])a\b|\b(offstring)\b|\b(counterweight)\b""", RegexOption.IGNORE_CASE)
    private val emoji = Regex("""[\x{1F000}-\x{1FFFF}\x{2600}-\x{27BF}]""")
    /** Dashes, bars and colons, and brackets: "[Popular & Important!] Tension Hook [REWIND Tutorial]". */
    private val separators = Regex("""\s+[-–—|:]\s+|:\s+|\s*\|\s*|\s+-\s*|\s*-\s+|\s*[\[\]【】]\s*""")
    private val noise = Regex(
        """\b(today'?s|(left|right)[- ]handed( version)?|no\.\s?\d+|learn how( to)?( do)?( the)?|yo-?yo|yoyos?|tutorials?|how to( do)?( the)?|learn( to| the)?|lessons?|tricks?|""" +
            """beginners?|intermediate|advanced|breakdown|slow[- ]?mo(tion)?|high speed|explained|""" +
            """[1-5]a|offstring|counterweight|g2|g squared|atc|average throwers club|yyr|part \d+|pt\.? ?\d+|building|remix|""" +
            // REWIND's "[REWIND Essential Yo-Yo Tricks]" and "[1 MIN TUTORIAL]" series tags.
            """essentials?|\d+ ?min|day \d+)\b|#\d+""",
        RegexOption.IGNORE_CASE,
    )
    /** "Tutorial for Average Throwers Club", "Lesson by Jake": who it's for or by, not the trick. */
    private val audience = Regex("""\b(tutorials?|lessons?|breakdown)\s+(for|by|from|with|feat\.?|ft\.?)\b.*$""", RegexOption.IGNORE_CASE)
    /** "#yoyo #yoyotricks #ヨーヨー": tags, not the name ("Trick #16" is kept for the noise rule). */
    private val hashtag = Regex("""#[\p{L}_][\p{L}\p{N}_]*""")
    /**
     * A credit: "Paul Kerbel Tutorial", "Evan Nagao Tutorials", "Tyler Severance Bite Sized
     * Tutorial". One to three capitalised words, then tutorial(s), or "bite sized" tricks.
     */
    private val credit = Regex("""^((?:\p{Lu}[\p{L}'.]*)(?: \p{Lu}[\p{L}'.]*){0,2})(?i:(?: bite[- ]sized)? (?:tutorials?|(?<=sized )tricks?))\.?$""")
    private val creditName = Regex("""^(\p{Lu}[\p{L}'.]*)(?: \p{Lu}[\p{L}'.]*){0,2}$""")
    private val teachingWords = Regex("""\b(tricks?|yo-?yos?|combo)\b""", RegexOption.IGNORE_CASE)
    /** Names that only say what kind of trick it is: different players' "tech combo"s aren't one trick. */
    private val generic = setOf("tech", "combo", "slack", "speed", "basic", "flow", "freestyle", "string", "trick")
    private val twoCapitals = Regex("""\p{Lu}{2}""")
    private val leadingArticle = Regex("""^(the|a|an)\b\s*""", RegexOption.IGNORE_CASE)
    private val numberWords = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")

    /** The trick a tutorial title teaches, or null if it doesn't name one clearly. */
    fun name(title: String, channelTitle: String = ""): Trick? {
        if (!teaches.containsMatchIn(title) || Classifier.isContestEntry(title)) return null
        val parts = title.replace(emoji, "").replace(hashtag, " ").trim().split(separators).map { it.trim() }.filter { it.isNotEmpty() }
        // Who made it, from "Jensen Kimmitt tutorial - …" or "… - Paul Kerbel Tutorial".
        val credits = parts.mapIndexedNotNull { i, part ->
            val m = credit.find(part) ?: return@mapIndexedNotNull null
            val who = m.groupValues[1]
            // "[YoYo Tutorial] Slack Combo" isn't by someone called YoYo.
            val byline = creditName.matches(who) && clean(who, channelTitle).isNotEmpty() &&
                channelTitle.split(' ').none { it.equals(who, ignoreCase = true) }
            // A credit at the end only counts after a part that clearly names a trick, so
            // "Mike Marshall - Upside Down Triangle Tutorial" keeps its trick.
            if (byline && parts.size > 1 && (i < parts.lastIndex || parts.take(i).any { teachingWords.containsMatchIn(it) })) i to who else null
        }
        val creditAt = credits.map { it.first }.toSet()
        val names = parts.withIndex().filter { it.index !in creditAt }
            .map { clean(it.value, channelTitle) }
            // Two capitals can be a whole name ("ZJ", like "GT"), as can two kana ("ポゴ");
            // other short leftovers are noise.
            .filter { (it.length > 2 || twoCapitals.matches(it) || it.none { c -> c.code < 0x80 }) && !it.all(Char::isDigit) && it.lowercase() !in setOf("and", "or", "with", "to") }
        if (names.isEmpty()) return null
        val isGeneric = { n: String -> normalize(n).split(' ').all { it in generic } }
        // "Learn Skin the Gerbil Yoyo Trick - Combo": the real name is earlier.
        val name = names.lastOrNull { !isGeneric(it) } ?: run {
            // "Tech Combo" alone could be anyone's: only a credited player makes it one trick.
            val who = credits.firstOrNull()?.second ?: return null
            "$who's ${names.last()}"
        }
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
