package dev.revolutions.core

/** A channel offered on the Sources screen. Nothing is imported until the user ticks it. */
data class BuiltInChannel(val handle: String, val name: String)

/**
 * Built-in channels, by @handle, shared by the app (its Sources screen) and the server (which
 * keeps them imported, so they're ready for every new user, #24).
 */
val BUILT_IN_CHANNELS = listOf(
    BuiltInChannel("@yoyostorerewind", "Yo-Yo Store REWIND"),
    BuiltInChannel("@g2jake", "Jacob Gross"),
    BuiltInChannel("@yotricks", "YoTricks"),
    BuiltInChannel("@mrmatio", "mrmatio"),
    BuiltInChannel("@offsetyoyo", "OFFSET yoyo"),
    BuiltInChannel("@noel_vermillion", "Noel Vermillion"),
    BuiltInChannel("@Junyilin", "Junyi Lin"),
    BuiltInChannel("@docpop", "Doc Pop"),
    BuiltInChannel("@slusnynet", "SLUSNY yoyoshop"),
    BuiltInChannel("@yoyorecreation", "Yoyorecreation"),
)

/** The channel the first-run tutorial adds: the smallest built-in (about 100 videos), mostly tutorials. */
val STARTER_CHANNEL = BUILT_IN_CHANNELS.first { it.handle == "@Junyilin" }

/**
 * Which version of the processing rules a stored video was processed with. The server re-runs
 * core over its stored titles and descriptions when this changes (#24).
 */
object Processing {
    val VERSION = "classifier-${Classifier.VERSION}.elements-${Elements.VERSION}.tricks-${TrickNamer.VERSION}.chapters-${ChapterParser.VERSION}"
}
