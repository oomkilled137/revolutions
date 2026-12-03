package dev.revolutions.data

/** Videos grouped by the trick they teach (F15): one entry in the Tricks view. */
data class TrickGroup(
    val key: String,
    val name: String,
    val style: String,
    val videos: List<VideoWithChannel>,
) {
    val channelCount = videos.map { it.video.channelId }.distinct().size
}

data class TrickIndex(val groups: List<TrickGroup>, val unmatched: List<VideoWithChannel>) {
    private val byKey = groups.associateBy { it.key }
    private val byVideo = groups.flatMap { g -> g.videos.map { it.video.id to g } }.toMap()

    fun group(key: String) = byKey[key]
    fun trickOf(videoId: String) = byVideo[videoId]

    companion object {
        const val UNMATCHED_KEY = "_unmatched"

        /**
         * Groups videos by trick. Per video: the user's own trick if set ("" = none), else the
         * name from its title, renamed by any alias the user made for that name's key.
         */
        fun build(videos: List<VideoWithChannel>, aliases: List<TrickAlias>): TrickIndex {
            val alias = aliases.associate { it.key to it.name }
            val unmatched = mutableListOf<VideoWithChannel>()
            val byKey = LinkedHashMap<String, MutableList<Pair<TrickNamer.Trick, VideoWithChannel>>>()
            for (vc in videos) {
                val v = vc.video
                val trick = when (v.userTrick) {
                    "" -> null
                    null -> TrickNamer.name(v.title, vc.channelTitle)?.let { t -> alias[t.key]?.let { t.copy(name = it) } ?: t }
                    else -> TrickNamer.Trick(TrickNamer.styleOf(v.title), v.userTrick)
                }
                if (trick == null) unmatched += vc else byKey.getOrPut(trick.key) { mutableListOf() } += trick to vc
            }
            val groups = byKey.map { (key, items) ->
                TrickGroup(key, displayName(items.map { it.first.name }), items.first().first.style, items.map { it.second })
            }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            return TrickIndex(groups, unmatched)
        }

        /** The most common spelling, preferring one with capitals ("Eli Hops" over "eli hops"). */
        private fun displayName(names: List<String>): String {
            val best = names.groupingBy { it }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { e -> e.key.any(Char::isUpperCase) }.thenByDescending { it.value })
                .first().key
            return if (best.none(Char::isUpperCase)) best.split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) } else best
        }
    }
}

/**
 * Which known elements (#13) each video and trick has, from the stored mentions. Labels,
 * element pages and the hide filter all read this.
 */
class ElementIndex(private val byVideo: Map<String, List<VideoElement>>) {
    private val order = Elements.all.withIndex().associate { (i, e) -> e.key to i }
    private val keysByVideo = byVideo.mapValues { (_, rows) -> rows.map { it.element }.distinct().sortedBy { order[it] ?: Int.MAX_VALUE } }

    /** A video's elements, in the library's order (mounts first). */
    fun of(videoId: String): List<String> = keysByVideo[videoId].orEmpty()

    /** A video's mentions that came from chapters, with their times. */
    fun timed(videoId: String): List<VideoElement> = byVideo[videoId].orEmpty().filter { it.sec != null }.sortedBy { it.sec }

    /** A trick's elements, each with how many of its videos name it; most named first. */
    fun of(g: TrickGroup): List<Pair<String, Int>> =
        g.videos.flatMap { of(it.video.id) }.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { order[it.key] ?: Int.MAX_VALUE })
            .map { it.key to it.value }

    // Hiding a type hides its elements; the lists ask once per video, so keep the last expansion.
    private var hiddenIn: Set<String> = emptySet()
    private var hiddenOut: Set<String> = emptySet()
    private fun expanded(hidden: Set<String>): Set<String> {
        if (hidden !== hiddenIn) { hiddenIn = hidden; hiddenOut = Elements.expand(hidden) }
        return hiddenOut
    }

    /** True if the video names any of [hidden], or an element of a hidden type. */
    fun hides(videoId: String, hidden: Set<String>) = hidden.isNotEmpty() && expanded(hidden).let { h -> of(videoId).any { it in h } }

    /** True if any of the trick's videos names any of [hidden]. */
    fun hides(g: TrickGroup, hidden: Set<String>) = hidden.isNotEmpty() && g.videos.any { hides(it.video.id, hidden) }

    /**
     * Every element that appears anywhere, with the tricks and the other videos that name it.
     * A type counts its elements too, unless [exact] (then only videos naming the type itself).
     */
    fun summary(index: TrickIndex, exact: Boolean = false): List<ElementSummary> {
        val tricksByElement = index.groups.flatMap { g -> of(g).map { (k, _) -> k to g } }.groupBy({ it.first }, { it.second })
        val loose = index.unmatched.flatMap { vc -> of(vc.video.id).map { it to vc } }.groupBy({ it.first }, { it.second })
        val position = index.groups.withIndex().associate { (i, g) -> g.key to i }
        val found = { k: String -> k in tricksByElement || k in loose }
        return Elements.all.mapNotNull { e ->
            val under = if (exact) emptyList() else Elements.descendants(e.key).map { it.key }
            val keys = listOf(e.key) + under
            // Members that turn up, themselves or through their own elements.
            val members = if (exact) emptyList() else Elements.members(e.key).filter { m ->
                found(m.key) || Elements.descendants(m.key).any { found(it.key) }
            }
            val tricks = keys.flatMap { tricksByElement[it].orEmpty() }.distinctBy { it.key }.sortedBy { position[it.key] }
            val videos = keys.flatMap { loose[it].orEmpty() }.distinctBy { it.video.id }
            if (tricks.isEmpty() && videos.isEmpty()) null else ElementSummary(e, tricks, videos, members.size)
        }
    }
}

/** One element's page: the tricks that include it, and tutorials not matched to a trick. */
data class ElementSummary(
    val element: Elements.Element,
    val tricks: List<TrickGroup>,
    val videos: List<VideoWithChannel>,
    /** For a type: how many of its elements turn up. */
    val variants: Int = 0,
) {
    /** "5 elements · 12 tricks · 3 other videos". */
    val counts get() = listOfNotNull(
        variants.takeIf { it > 0 }?.let { if (it == 1) "1 element" else "$it elements" },
        tricks.size.takeIf { it > 0 }?.let { if (it == 1) "1 trick" else "$it tricks" },
        videos.size.takeIf { it > 0 }?.let { if (it == 1) "1 other video" else "$it other videos" },
    ).joinToString("  ·  ")
}
