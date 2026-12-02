package dev.revolutions.data

/** Videos grouped by the trick they teach (F15): one entry in the "By trick" list. */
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
