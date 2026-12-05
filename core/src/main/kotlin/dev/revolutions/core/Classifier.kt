package dev.revolutions.core

/**
 * Decides whether a video belongs in the Tricks view. Videos are never deleted: anything
 * classified [OTHER] is still listed under its channel, and the user can override either way.
 *
 * Shorts are kept on purpose (many are quick trick tutorials); they're judged by title like
 * everything else.
 */
object Classifier {
    const val TUTORIAL = "tutorial"
    const val OTHER = "other"

    /**
     * Bump whenever the rules change: stored videos are then re-classified on the next
     * launch, offline, from their saved title, duration and livestream flag.
     */
    const val VERSION = 3

    /** Premieres also report live details, so only long broadcasts count as livestreams. */
    private const val LIVESTREAM_MIN_SEC = 15 * 60

    private val notTutorial = Regex(
        """\b(vlogs?|live ?streams?|streams?|live|q ?& ?a|podcasts?|updates?|news|sales?|recap|""" +
            """unboxing|giveaways?|announcements?|reveal|reviews?|showdown|contests?|championships?|""" +
            """nationals|battles?|finals?|interviews?|behind the scenes|haul|""" +
            // Channel-specific series that aren't tutorials: Jacob Gross's weekly MMYY updates.
            """mmyy)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val tutorial = Regex(
        """\b(tutorials?|how to|learn|lessons?|beginners?|intermediate|advanced|tricks?|combos?|""" +
            """breakdown|step[- ]by[- ]step|slow[- ]?mo(tion)?|explained|tips?|technique|""" +
            """terminology|basics)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Contest results, e.g. "YYMCR 2016 1A ADVANCED - 2nd Eliska Chylikova": a placing such as
     * 2nd or 13th. They name a division ("advanced") that otherwise looks like a tutorial level.
     */
    private val placing = Regex("""\b\d+(st|nd|rd|th)\b""", RegexOption.IGNORE_CASE)

    fun isContestEntry(title: String) = placing.containsMatchIn(title) && !tutorial.containsMatchIn(title.replace(level, ""))

    /** Division names, which contests share with tutorials. */
    private val level = Regex("""\b(beginners?|intermediate|advanced)\b""", RegexOption.IGNORE_CASE)

    fun classify(title: String, durationSec: Int?, wasLive: Boolean): String = when {
        wasLive && (durationSec ?: Int.MAX_VALUE) >= LIVESTREAM_MIN_SEC -> OTHER
        notTutorial.containsMatchIn(title) -> OTHER
        isContestEntry(title) -> OTHER
        tutorial.containsMatchIn(title) -> TUTORIAL
        else -> OTHER
    }

    /** Parses YouTube's ISO 8601 durations, e.g. "PT1H2M3S" or "P1DT2H". */
    fun parseDuration(iso: String?): Int? {
        val m = Regex("""P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?""").matchEntire(iso ?: return null)
            ?: return null
        val (d, h, min, s) = m.destructured
        return listOf(d to 86400, h to 3600, min to 60, s to 1).sumOf { (v, mul) -> (v.toIntOrNull() ?: 0) * mul }
    }
}
