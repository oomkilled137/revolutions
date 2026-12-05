package dev.revolutions.core

/**
 * Groups videos by the trick they teach (F15), for any kind of video row: the app's Room rows,
 * the server's catalog rows, or a test's plain objects. The app's `TrickIndex` wraps this.
 */
object TrickGrouping {
    data class Group<T>(val key: String, val name: String, val style: String, val items: List<T>)

    data class Result<T>(val groups: List<Group<T>>, val unmatched: List<T>)

    /**
     * The trick a video teaches: the user's own trick if set ("" = none), else the name from its
     * title, renamed by any alias the user made for that name's key (alias key → new name).
     */
    fun trickOf(title: String, channelTitle: String, userTrick: String?, aliases: Map<String, String>): TrickNamer.Trick? =
        when (userTrick) {
            "" -> null
            null -> TrickNamer.name(title, channelTitle)?.let { t -> aliases[t.key]?.let { t.copy(name = it) } ?: t }
            else -> TrickNamer.Trick(TrickNamer.styleOf(title), userTrick)
        }

    /** Groups [items] by trick, sorted by name; videos with no trick are [Result.unmatched]. */
    fun <T> group(
        items: List<T>,
        aliases: Map<String, String>,
        title: (T) -> String,
        channelTitle: (T) -> String,
        userTrick: (T) -> String?,
    ): Result<T> {
        val unmatched = mutableListOf<T>()
        val byKey = LinkedHashMap<String, MutableList<Pair<TrickNamer.Trick, T>>>()
        for (item in items) {
            val trick = trickOf(title(item), channelTitle(item), userTrick(item), aliases)
            if (trick == null) unmatched += item else byKey.getOrPut(trick.key) { mutableListOf() } += trick to item
        }
        val groups = byKey.map { (key, found) ->
            Group(key, displayName(found.map { it.first.name }), found.first().first.style, found.map { it.second })
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        return Result(groups, unmatched)
    }

    /** The most common spelling, preferring one with capitals ("Eli Hops" over "eli hops"). */
    fun displayName(names: List<String>): String {
        val best = names.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { e -> e.key.any(Char::isUpperCase) }.thenByDescending { it.value })
            .first().key
        return if (best.none(Char::isUpperCase)) best.split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) } else best
    }
}
