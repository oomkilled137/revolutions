package dev.revolutions.data

import java.text.Normalizer

/**
 * The well-known yoyo elements and mounts (#13), found by name in a video's title, description
 * and chapters, on the device and without a model. A trick is built from these, so a video's
 * elements become labels, an element's page lists the tricks that use it, and a filter can hide
 * elements someone doesn't want to see.
 *
 * Matching is a word scan over normalised text: longest names first (so "plastic whip" is not
 * also a "whip"), plurals allowed, and a few everyday phrases ruled out ("hip hop", "wrap up").
 * Descriptions are trimmed to what describes the video first: links, hashtags, shop, social and
 * gear lines ("Yo-Yo: …", "Music: …") are dropped, because they name other things.
 *
 * Transcripts would add many more mentions with times, but YouTube offers no way to read other
 * people's captions; chapters are the only timed source for now.
 */
object Elements {
    /** Raise when the list or the rules change: stored videos are scanned again. */
    const val VERSION = 8 // 2: fingerspins and grinds. 3: "slackicide". 4: branding. 5: types and their elements. 6: combos and picture tricks. 7: a "trick ladder" is a series. 8: picture is a type; godspeed is rail

    /** The Elements view's sections, in this order. Combos are styles of combo (rail, tech). */
    enum class Kind { Mount, Combo, Element }

    data class Element(
        val key: String,
        val name: String,
        val kind: Kind,
        /** Names as they appear in English text, lower case; the last word may take an "s". */
        val names: List<String>,
        /** Katakana names, matched anywhere (Japanese titles have no spaces). */
        val japanese: List<String> = emptyList(),
        /** Phrases where a name means something else. */
        val notIn: List<String> = emptyList(),
        /**
         * The element type this belongs to (Beefhook is a kind of Hook), or null. A type is an
         * element too: a video that only says "hook" is labelled with the type. Types can hold
         * types: Picture holds Tower, which holds Eiffel Tower.
         */
        val type: String? = null,
    )

    private fun mount(key: String, name: String, vararg names: String, japanese: List<String> = emptyList()) =
        Element(key, name, Kind.Mount, names.toList(), japanese)

    private fun element(key: String, name: String, vararg names: String, japanese: List<String> = emptyList(), notIn: List<String> = emptyList()) =
        Element(key, name, Kind.Element, names.toList(), japanese, notIn)

    /** An element of a type; listed right after it, and in the same section. */
    private fun Element.with(vararg members: Element) = listOf(this) + members.map { it.copy(kind = kind, type = key) }

    /** Like [with], for members that are types themselves: each list is a member, then its own. */
    private fun Element.withTypes(vararg members: List<Element>) = listOf(this) + members.flatMap { group ->
        group.mapIndexed { i, e -> if (i == 0) e.copy(kind = kind, type = key) else e.copy(kind = kind) }
    }

    private fun of(key: String, name: String, vararg names: String, japanese: List<String> = emptyList()) =
        Element(key, name, Kind.Element, names.toList(), japanese)

    val all: List<Element> = listOf(
        mount("trapeze", "Trapeze", "trapeze", "man on the flying trapeze", "flying trapeze", japanese = listOf("トラピーズ")),
        mount("double-or-nothing", "Double or Nothing", "double or nothing", japanese = listOf("ダブルオアナッシング")),
        mount("triple-or-nothing", "Triple or Nothing", "triple or nothing", japanese = listOf("トリプルオアナッシング")),
        mount("brain-twister", "Brain Twister", "brain twister", "braintwister", japanese = listOf("ブレインツイスター")),
        mount("split-bottom", "Split Bottom Mount", "split bottom mount", "split bottom"),
        mount("houdini-mount", "Houdini Mount", "houdini mount", "houdini"),
        mount("kamikaze", "Kamikaze", "kamikaze", japanese = listOf("カミカゼ")),
        mount("one-and-a-half", "1.5 Mount", "1 5 mount", "one and a half mount"),
        mount("wrist-mount", "Wrist Mount", "wrist mount"),
        mount("chopstick", "Chopstick", "chopstick mount", "chopstick", japanese = listOf("チョップスティック")),
        mount("figure-8", "Figure 8", "figure 8", "figure eight", "figure 8 mount"),
    ) + mount("triangle", "Triangle", "triangle", japanese = listOf("トライアングル")).with(
        // GT and green triangle are the same thing; its variations are elements of their own.
        of("green-triangle", "GT", "gt", "green triangle", japanese = listOf("グリーントライアングル")),
        of("reverse-gt", "Reverse GT", "reverse gt", "reverse green triangle"),
        of("one-and-a-half-gt", "1.5 GT", "1 5 gt", "1 5 green triangle"),
        of("flying-gt", "Flying GT", "flying gt", "flying green triangle"),
        of("double-gt", "Double GT", "double gt", "double green triangle"),
        of("red-triangle", "Red Triangle", "red triangle"),
        of("brent-stole", "Brent Stole", "brent stole", "reverse brent stole", "reverse brent"),
        of("ninja-vanish", "Ninja Vanish", "ninja vanish"),
    ) + element("whip", "Whip", "whip", japanese = listOf("ウィップ")).with(
        of("plastic-whip", "Plastic Whip", "plastic whip", japanese = listOf("プラスチックウィップ")),
        of("houdini-whip", "Houdini Whip", "houdini whip", "reverse houdini whip"),
        of("jade-whip", "Jade Whip", "jade whip"),
        of("flick-whip", "Flick Whip", "flick whip"),
        of("under-whip", "Under Whip", "under whip"),
        of("iron-whip", "Iron Whip", "iron whip"),
        of("open-whip", "Open Whip", "open whip"),
        of("slap-whip", "Slap Whip", "slap whip"),
    ) + element("slack", "Slack", "slack", japanese = listOf("スラック")).with(
        of("3d-slack", "3D Slack", "3d slack"),
        of("tension-slack", "Tension Slack", "tension slack"),
    ) + element("hook", "Hook", "hook", japanese = listOf("フック")).with(
        of("beefhook", "Beefhook", "beefhook", "beef hook", "throw hand hook"),
        of("tension-hook", "Tension Hook", "tension hook", "reverse tension hook"),
        of("hidemasa-hook", "Hidemasa Hook", "hidemasa hook"),
        of("one-and-a-half-hook", "1.5 Hook", "1 5 hook"),
        of("two-hook", "2.0 Hook", "2 0 hook"),
        of("front-hook", "Front Hook", "front hook"),
    ) + Element("hop", "Hop", Kind.Element, listOf("hop"), notIn = listOf("hip hop")).with(
        of("eli-hop", "Eli Hop", "eli hop"),
        of("black-hop", "Black Hop", "black hop"),
        of("arm-hop", "Arm Hop", "arm hop"),
    ) + element("bind", "Bind", "bind", japanese = listOf("バインド")).with(
        of("ghost-bind", "Ghost Bind", "ghost bind"),
    ) + element("roll", "Roll", "roll", notIn = listOf("rock and roll", "rock n roll")).with(
        of("barrel-roll", "Barrel Roll", "barrel roll"),
    ) + Element("tech", "Tech", Kind.Combo, listOf("tech")).with(
    ) + Element("rail", "Rail", Kind.Combo, listOf("rail", "godspeed")).with(
        of("speed-rail", "Speed Rail", "speed rail"),
        of("bounce-rail", "Bounce Rail", "bounce rail"),
        of("zig-zag-rail", "Zig-Zag Rail", "zig zag rail", "zigzag rail"),
    ) + element("picture", "Picture", "picture").withTypes(
        of("tower", "Tower", "tower").with(
            of("eiffel-tower", "Eiffel Tower", "eiffel tower", "eiffel"),
            of("double-tower", "Double Tower", "double tower"),
            of("reverse-tower", "Reverse Tower", "reverse tower"),
        ),
        of("star", "Star", "star").copy(notIn = listOf("rock star", "all star", "star wars")).with(
            of("one-handed-star", "One-Handed Star", "one handed star"),
            of("two-handed-star", "Two-Handed Star", "two handed star"),
        ),
        listOf(of("ladder", "Ladder", "ladder").copy(notIn = listOf("sport ladder", "trick ladder", "learning ladder", "skill ladder"))),
        listOf(of("rock-the-baby", "Rock the Baby", "rock the baby")),
        listOf(of("meteor", "Meteor", "meteor")),
        listOf(of("pacman", "Pac-Man", "pacman", "pac man")),
    ) + listOf(
        element("laceration", "Laceration", "laceration"),
        element("stole", "Stole", "stole"),
        element("stall", "Stall", "stall"),
        // Shown as Slackicide everywhere in the app; titles that say "suicide" still match.
        // The key stays "suicide" so stored matches and hide lists carry over.
        element("suicide", "Slackicide", "slackicide", "suicide", japanese = listOf("スーサイド")),
        element("wrap", "Wrap", "wrap", notIn = listOf("wrap up", "wraps up", "a wrap", "wrap the string", "wrap it", "wrap around")),
        element("mach-5", "Mach 5", "mach 5", "mach five"),
        element("kwyjibo", "Kwyjibo", "kwyjibo"),
        element("fingerspin", "Fingerspin", "fingerspin", "finger spin", japanese = listOf("フィンガースピン")),
        element("grind", "Grind", "grind", japanese = listOf("グラインド")),
        // Only "branding": "brand" alone is all over shop links and gear lines.
        element("branding", "Branding", "branding", japanese = listOf("ブランディング")),
        element("boingy-boing", "Boingy Boing", "boingy boing", "boingy boingy", "boingy"),
        element("magic-knot", "Magic Knot", "magic knot"),
        element("rejection", "Rejection", "rejection"),
        element("gyroscopic-flop", "Gyroscopic Flop", "gyroscopic flop", "gyro flop"),
        element("ripcord", "Ripcord", "ripcord", "rip cord"),
        element("regen", "Regen", "regen", "regeneration"),
    )

    private val byKey = all.associateBy { it.key }
    fun get(key: String) = byKey[key]

    /** The elements directly in a type (Beefhook, Tension Hook… for Hook); empty for anything else. */
    fun members(type: String): List<Element> = all.filter { it.type == type }

    /** Every element under a type, at any depth (Picture: Tower, Eiffel Tower, Star…). */
    fun descendants(type: String): List<Element> = members(type).flatMap { listOf(it) + descendants(it.key) }

    /** The types an element is in, nearest first (Eiffel Tower: Tower, Picture). */
    fun ancestors(key: String): List<String> = generateSequence(get(key)?.type) { get(it)?.type }.toList()

    /** The outermost type, or the element when it has no type: what the Elements view lists. */
    fun top(key: String): String = ancestors(key).lastOrNull() ?: key

    /** Hidden keys with everything under a hidden type added. */
    fun expand(keys: Set<String>): Set<String> =
        if (keys.isEmpty()) keys else keys + keys.flatMap { k -> descendants(k).map { it.key } }

    /** Every English name as words, longest first, so the scan prefers "plastic whip" to "whip". */
    private val names: List<Pair<List<String>, Element>> = all
        .flatMap { e -> e.names.map { it.split(' ') to e } }
        .sortedByDescending { it.first.size }
    private val japanese: List<Pair<String, Element>> = all
        .flatMap { e -> e.japanese.map { it to e } }
        .sortedByDescending { it.first.length }

    /** Lower case, full-width folded, punctuation as spaces: "Split-Bottom Mount!" → "split bottom mount". */
    fun words(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
            .replace("'", "").replace("’", "")
            .split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }

    /** The elements named in [text], one key per mention, in order. */
    fun find(text: String): List<String> {
        val w = words(text)
        val found = mutableListOf<Pair<Int, String>>()
        // Everyday phrases: their words can't be a mention.
        val blocked = BooleanArray(w.size)
        for (e in all) for (phrase in e.notIn) {
            val p = phrase.split(' ')
            for (i in 0..w.size - p.size) if (matches(w, i, p)) for (j in i until i + p.size) blocked[j] = true
        }
        var i = 0
        while (i < w.size) {
            val hit = names.firstOrNull { (p, e) -> matches(w, i, p) && (i until i + p.size).none { blocked[it] && e.notIn.isNotEmpty() } }
            if (hit != null) {
                found += i to hit.second.key
                i += hit.first.size
            } else i++
        }
        // Katakana, anywhere in the unspaced text; longest first, each stretch counted once.
        var jp = Normalizer.normalize(text, Normalizer.Form.NFKC).replace(Regex("""[\s・･]"""), "")
        for ((name, e) in japanese) {
            while (true) {
                val at = jp.indexOf(name)
                if (at < 0) break
                found += (w.size + at) to e.key
                jp = jp.replaceRange(at, at + name.length, "□".repeat(name.length))
            }
        }
        return found.sortedBy { it.first }.map { it.second }
    }

    /** The words at [at] are [phrase]; the last may be plural ("slacks", "lacerations"). */
    private fun matches(w: List<String>, at: Int, phrase: List<String>): Boolean {
        if (at + phrase.size > w.size) return false
        for (k in phrase.indices) {
            val word = w[at + k]
            val want = phrase[k]
            val ok = word == want || (k == phrase.lastIndex && (word == want + "s" || word == want + "es"))
            if (!ok) return false
        }
        return true
    }

    /** One mention of an element in a video; [sec] is set when it comes from a chapter. */
    data class Mention(val element: String, val sec: Float?)

    private val timestamp = Regex("""(?<![\d:])(?:\d{1,2}:)?\d{1,2}:\d{2}(?![\d:])""")
    private val link = Regex("""https?://|www\.|\.com\b|\.net\b|\.jp\b|linktr\.ee|discord\.gg|\bamzn\.""", RegexOption.IGNORE_CASE)
    private val hashtag = Regex("""#\S+""")
    /** Lines about gear, music, people, shops and socials: they name things that aren't the trick. */
    private val notAboutTheTrick = Regex(
        """^\W*(yo-?yos?|strings?|music|song|player|special (thanks|guest)|filmed|edited|camera|sponsor(ed)?|artist|source)\b""" +
            """|\b(subscribe|instagram|facebook|twitter|tiktok|patreon|twitch|discord|reddit|shop|store|shipping|discount|code|merch|follow)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The elements a video teaches, from its title, its description and its chapters.
     * Chapter mentions carry their start time. Each element appears once without a time, plus
     * once per chapter that names it.
     */
    fun scan(title: String, description: String): List<Mention> {
        val timed = ChapterParser.parse(description).flatMap { c -> find(c.label).map { Mention(it, c.start) } }
        val text = buildString {
            appendLine(title)
            description.lineSequence()
                .filterNot { timestamp.containsMatchIn(it) || link.containsMatchIn(it) || notAboutTheTrick.containsMatchIn(it) }
                .forEach { appendLine(it.replace(hashtag, " ")) }
        }
        val untimed = find(text).distinct().filter { key -> timed.none { it.element == key } }.map { Mention(it, null) }
        return (untimed + timed).distinct()
    }
}
