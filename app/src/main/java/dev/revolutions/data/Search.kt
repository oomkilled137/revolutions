package dev.revolutions.data

/**
 * The app's search boxes: a query matches text that contains every one of its words, in any
 * order ("rejection tower" finds "String Rejection to Tower"). Text containing the whole query
 * as typed ranks first.
 */
class Search(query: String) {
    val phrase = query.trim().replace(Regex("""\s+"""), " ")
    val words = phrase.split(' ').filter { it.isNotEmpty() }.distinct()
    val isEmpty get() = words.isEmpty()

    /** The longest word: a cheap SQL `LIKE` prefilter that every match has to pass. */
    val longestWord get() = words.maxByOrNull { it.length }.orEmpty()

    fun matches(text: String) = words.all { text.contains(it, ignoreCase = true) }

    /** 0 for the exact phrase, 1 for the words apart; lower ranks first. */
    fun rank(text: String) = if (text.contains(phrase, ignoreCase = true)) 0 else 1

    /** The items whose [text] matches, exact phrases first, otherwise in their given order. */
    fun <T> filter(items: List<T>, text: (T) -> String): List<T> =
        if (isEmpty) items else items.filter { matches(text(it)) }.sortedBy { rank(text(it)) }
}
