package dev.revolutions.data

/**
 * Sorts videos into the library's views: [TUTORIAL] for Tricks, [CONTEST] for Contests (contest
 * and showdown footage, which advanced players slow down and loop like a tutorial), and [OTHER]
 * for the rest. Videos are never deleted: anything [OTHER] is still listed under its channel,
 * and the user can override any of it.
 *
 * Shorts are kept on purpose (many are quick trick tutorials); they're judged by title like
 * everything else.
 */
object Classifier {
    const val TUTORIAL = "tutorial"
    const val CONTEST = "contest"
    const val OTHER = "other"

    /**
     * Bump whenever the rules change: stored videos are then re-classified on the next
     * launch, offline, from their saved title, duration, livestream flag and channel.
     */
    const val VERSION = 5

    /** Premieres also report live details, so only long broadcasts count as livestreams. */
    private const val LIVESTREAM_MIN_SEC = 15 * 60

    /** Never footage to learn from, on any channel. */
    private val notFootage = Regex(
        """\b(vlogs?|q ?& ?a|podcasts?|updates?|news|sales?|unboxing|giveaways?|announcements?|""" +
            """reveal|reviews?|interviews?|behind the scenes|haul|""" +
            // Channel-specific series that aren't tutorials: Jacob Gross's weekly MMYY updates.
            """mmyy)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Streams and recaps: not tutorials, but on a contest's own channel they're its footage. */
    private val streamOrRecap = Regex("""\b(live ?streams?|streams?|live|recap)\b""", RegexOption.IGNORE_CASE)

    /**
     * Contest and showdown footage: rounds, divisions' finals, battles ("Adam Schultz vs Andrew
     * Maider"), named contests.
     */
    private val contest = Regex(
        """\b(contests?|championships?|nationals|showdowns?|battles?|finals?|semi[- ]?finals?|prelims?|""" +
            """preliminary|qualifiers?|freestyles?|worlds|compulsor(y|ies)|vs\.?|versus|""" +
            // Contest names: WYYC2026, NYYC, APYYC…
            """[a-z]*yyc\d*)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val tutorial = Regex(
        """\b(tutorials?|how to|learn|lessons?|beginners?|intermediate|advanced|tricks?|combos?|""" +
            """breakdown|step[- ]by[- ]step|slow[- ]?mo(tion)?|explained|tips?|technique|""" +
            """terminology|basics)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Words that only a lesson uses. On a contest channel they make an upload a tutorial; a
     * division name or "trick" doesn't ("Compulsory Trick Basic #03" is a contest round).
     */
    private val teaching = Regex(
        """\b(tutorials?|how to|learn|lessons?|breakdown|step[- ]by[- ]step|explained|tips?|technique)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A placing, e.g. "YYMCR 2016 1A ADVANCED - 2nd Eliska Chylikova" or "OpenA 22nd": contest
     * results name a division ("advanced") that otherwise looks like a tutorial level.
     */
    private val placing = Regex("""\b\d+(st|nd|rd|th)\b""", RegexOption.IGNORE_CASE)

    /** A contest result by its placing ("13th"), and not a lesson; [TrickNamer] skips these. */
    fun isContestEntry(title: String) = placing.containsMatchIn(title) && !tutorial.containsMatchIn(title.replace(level, ""))

    /** Division names, which contests share with tutorials. */
    private val level = Regex("""\b(beginners?|intermediate|advanced)\b""", RegexOption.IGNORE_CASE)

    /**
     * Contest or showdown footage by its title, on any channel. A title that also reads like a
     * lesson ("Battle Axe - yoyo trick", "Final Destination Tutorial") stays a lesson; division
     * names don't count as lesson words here ("1A Advanced Final").
     */
    fun isContest(title: String) =
        (contest.containsMatchIn(title) || placing.containsMatchIn(title)) && !tutorial.containsMatchIn(title.replace(level, ""))

    /**
     * [contestChannel]: the channel is a contest's own (a built-in marked as one), so its uploads
     * are contest footage unless they're plainly something else: whole-contest livestreams and
     * recaps count, vlogs and sales don't, and a lesson is still a tutorial.
     */
    fun classify(title: String, durationSec: Int?, wasLive: Boolean, contestChannel: Boolean = false): String {
        val longLive = wasLive && (durationSec ?: Int.MAX_VALUE) >= LIVESTREAM_MIN_SEC
        return when {
            notFootage.containsMatchIn(title) -> OTHER
            contestChannel -> if (!longLive && teaching.containsMatchIn(title)) TUTORIAL else CONTEST
            longLive || streamOrRecap.containsMatchIn(title) -> OTHER
            isContest(title) -> CONTEST
            tutorial.containsMatchIn(title) -> TUTORIAL
            else -> OTHER
        }
    }

    /** Parses YouTube's ISO 8601 durations, e.g. "PT1H2M3S" or "P1DT2H". */
    fun parseDuration(iso: String?): Int? {
        val m = Regex("""P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?""").matchEntire(iso ?: return null)
            ?: return null
        val (d, h, min, s) = m.destructured
        return listOf(d to 86400, h to 3600, min to 60, s to 1).sumOf { (v, mul) -> (v.toIntOrNull() ?: 0) * mul }
    }
}
