package dev.revolutions.core

/**
 * Where a video comes from (#61/#65). YouTube ids are left as they always were (11 characters);
 * Instagram ids are namespaced, so the two can never collide:
 *
 * - a post or reel is `ig:<shortcode>` (the code in instagram.com/p/<code>/ or /reel/<code>/;
 *   case matters),
 * - an Instagram account is `ig:@<username>` (lowercase, as Instagram treats usernames).
 */
enum class Source(val key: String) {
    YOUTUBE("youtube"),
    INSTAGRAM("instagram");

    companion object {
        /** The source of a video or channel id. */
        fun of(id: String): Source = if (id.startsWith(Instagram.PREFIX)) INSTAGRAM else YOUTUBE
    }
}

object Instagram {
    const val PREFIX = "ig:"

    /** Shortcodes are base64-ish; real ones are 11 characters, longer for some private posts. */
    private val SHORTCODE = Regex("""[A-Za-z0-9_-]{5,64}""")
    /** Instagram's rules: letters, digits, periods and underscores, at most 30. */
    private val USERNAME = Regex("""[A-Za-z0-9._]{1,30}""")

    private val POST_LINK = Regex("""instagram\.com/(?:[A-Za-z0-9._]+/)?(?:p|reels?|tv)/([A-Za-z0-9_-]{5,64})""", RegexOption.IGNORE_CASE)
    private val ACCOUNT_LINK = Regex("""instagram\.com/([A-Za-z0-9._]{1,30})/?(?:[?#].*)?$""", RegexOption.IGNORE_CASE)
    /** Paths on instagram.com that aren't accounts. */
    private val NOT_ACCOUNTS = setOf("p", "reel", "reels", "tv", "explore", "stories", "accounts", "direct", "about", "developer", "legal")

    fun videoId(shortcode: String) = PREFIX + shortcode
    fun channelId(username: String) = PREFIX + "@" + username.lowercase()

    fun isVideoId(id: String) = id.startsWith(PREFIX) && SHORTCODE.matches(id.removePrefix(PREFIX))
    fun isChannelId(id: String) = id.startsWith("$PREFIX@") && USERNAME.matches(id.removePrefix("$PREFIX@"))

    /** The shortcode of an `ig:` video id, or null for any other id. */
    fun shortcode(videoId: String): String? = videoId.takeIf(::isVideoId)?.removePrefix(PREFIX)

    /** The username of an `ig:@` channel id, or null for any other id. */
    fun username(channelId: String): String? = channelId.takeIf(::isChannelId)?.removePrefix("$PREFIX@")

    /**
     * The shortcode in a post or reel link (from the Instagram app's Share, or pasted), e.g.
     * `https://www.instagram.com/reel/Cq8ZsoTt9PB/?igsh=…`. Null if [text] holds none.
     */
    fun postShortcode(text: String): String? = POST_LINK.find(text)?.groupValues?.get(1)

    /**
     * The username an account reference names: `ig:@user`, `instagram.com/user`, or a link to
     * one of its pages. Null for post links and anything else.
     */
    fun accountUsername(text: String): String? {
        val q = text.trim()
        if (q.startsWith("$PREFIX@")) return q.removePrefix("$PREFIX@").takeIf { USERNAME.matches(it) }?.lowercase()
        if (postShortcode(q) != null) return null
        val user = ACCOUNT_LINK.find(q)?.groupValues?.get(1) ?: return null
        return user.lowercase().takeIf { it !in NOT_ACCOUNTS }
    }

    /** Links back to Instagram, for "Open in Instagram". */
    fun postUrl(shortcode: String) = "https://www.instagram.com/p/$shortcode/"
    fun accountUrl(username: String) = "https://www.instagram.com/$username/"

    /** Instagram's own embed page for a post: what the app's player drives. */
    fun embedUrl(shortcode: String) = "https://www.instagram.com/p/$shortcode/embed/"

    private const val TITLE_MAX = 100

    /**
     * A title for a post, which has only a caption: its first line that isn't just hashtags or
     * mentions, cut at a word near [TITLE_MAX] characters. The whole caption is the description,
     * so the trick namer, chapter parser and element scanner read it like a YouTube description.
     */
    fun title(caption: String?, username: String?): String {
        val line = caption.orEmpty().lineSequence()
            .map { it.trim() }
            .firstOrNull { l -> l.isNotEmpty() && !l.split(Regex("""\s+""")).all { it.startsWith("#") || it.startsWith("@") } }
            ?.replace(Regex("""\s+"""), " ")
        if (line.isNullOrEmpty()) return username?.let { "Instagram video by @$it" } ?: "Instagram video"
        if (line.length <= TITLE_MAX) return line
        val cut = line.take(TITLE_MAX).substringBeforeLast(' ').takeIf { it.length >= TITLE_MAX / 2 } ?: line.take(TITLE_MAX)
        return cut.trimEnd(',', '.', ';', ':', '-', ' ') + "…"
    }
}
