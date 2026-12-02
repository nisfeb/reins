package io.nisfeb.reins.ui

import androidx.compose.runtime.staticCompositionLocalOf

// The camera on a pair of Meta glasses (Android, through Meta AI's
// toolkit): a picture taken on the glasses goes into a turn like any
// other image. The composer's glasses button attaches one, and hands-free
// takes one when asked to look.

/** The glasses' camera, where this device has one. */
interface GlassesCamera {
    /** Whether Meta AI, which the glasses are reached through, is on this device. */
    val available: Boolean

    /**
     * Take a picture on the glasses: encoded image bytes, or a failure
     * whose message can be shown or said. When [interactive], the first
     * use connects reins to Meta AI and asks for the camera, which takes
     * the user to Meta AI and back; otherwise that setup is refused.
     */
    suspend fun capture(interactive: Boolean): Result<ByteArray>
}

val LocalGlassesCamera = staticCompositionLocalOf<GlassesCamera?> { null }

/** What a bare request to look sends with its picture. */
const val LOOK_DEFAULT = "What am I looking at?"

private val LOOK_PICTURE = Regex("""^(?:take|snap|grab) (?:a |another )?(?:picture|photo|pic|shot)\b(.*)$""")
private val LOOK_HEAD = Regex("""^(?:take a look|have a look|look at this|look at that|look here|look|what am i looking at|what's in front of me|what is in front of me)\b(.*)$""")
// what may follow a bare look straight away: a question about what is seen
private val LOOK_ASK = setOf("what", "what's", "whats", "who", "who's", "which", "where", "how", "is", "are", "does", "do",
    "can", "could", "tell", "read", "describe", "identify", "translate", "summarize", "explain")

/**
 * The text to send with a picture from the glasses when [heard] asks for
 * one, or null when it is an ordinary message. "Look", "take a picture"
 * and "what am I looking at" send [LOOK_DEFAULT]; a question after them
 * ("look, what plant is this", "take a picture and read the sign") sends
 * what was said. "Look into the bug" and "look at this function" are
 * messages: after a look, only "and", "then" or a question word counts.
 */
fun lookVoiceTurn(heard: String): String? {
    val s = heard.lowercase().replace(Regex("[^a-z0-9' ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
        .joinToString(" ").removePrefix("please ").removePrefix("hey ").removeSuffix(" please")
    val pic = LOOK_PICTURE.matchEntire(s)
    val rest = (pic ?: LOOK_HEAD.matchEntire(s) ?: return null).groupValues[1].trim()
    if (rest.isEmpty()) return LOOK_DEFAULT
    val ask = rest.removePrefix("and then ").removePrefix("and ").removePrefix("then ")
    if (pic == null && ask == rest && rest.substringBefore(' ') !in LOOK_ASK) return null
    if (ask.isBlank()) return LOOK_DEFAULT
    return heard.trim()
}
