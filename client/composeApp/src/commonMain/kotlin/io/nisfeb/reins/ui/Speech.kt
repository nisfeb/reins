package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.StateFlow

/** Reading a message aloud. [available] false hides "Read aloud". */
interface Speech {
    val available: Boolean
    /** True while something is being read. */
    val speaking: StateFlow<Boolean>
    /** Read [text] (plain, already from [speechText]), replacing anything being read. */
    fun speak(text: String)
    /** Read [text] after whatever is being read or waiting; a [stop] or [speak] drops what waits. */
    fun enqueue(text: String)
    fun stop()
    /** Whether its pace follows the voice speed setting. */
    val paced: Boolean get() = false
    /** Sound [cue]'s short tone, where the platform has tones. */
    fun cue(cue: Cue) {}
}

/** The short tones hands-free sounds instead of words. */
enum class Cue {
    /** The microphone is live: speak now. */
    Listening,
    /** A dictated message went. */
    Sent,
    /** The agent's turn is over. */
    Done,
    /** Something needs an answer (a permission). */
    NeedsYou,
    /** The microphone or the voice failed. */
    Error,
}

/** The app's speech, if this platform has any; null or unavailable hides the item. */
val LocalSpeech = staticCompositionLocalOf<Speech?> { null }

/** This platform's speech, released when it leaves composition; null when there is none. */
@Composable
expect fun rememberSpeech(voice: VoiceSettings? = null): Speech?

private val TERMINAL = setOf('.', '!', '?', ':', ';')
private val UNDERSCORE_EMPHASIS = Regex("""(?<![\w])_(\S(?:[^_]*\S)?)_(?![\w])""")

/**
 * A message's markdown as words to say: code blocks left out (or with
 * [codeSaid], named by their size and language), inline markup dropped,
 * a heading or list item ended as a sentence, all on one line.
 */
fun speechText(md: String, codeSaid: Boolean = false): String {
    val parts = parseMarkdownBlocks(md).mapNotNull { b ->
        when (b) {
            is MdBlock.Code -> if (codeSaid) codeMention(b) else null
            is MdBlock.Heading -> sentence(inlinePlain(b.text))
            is MdBlock.Bullet -> sentence(inlinePlain(b.text))
            is MdBlock.Ordered -> sentence(inlinePlain(b.text))
            is MdBlock.Paragraph -> inlinePlain(b.text)
            is MdBlock.Table -> (listOf(b.header) + b.rows).joinToString(" ") { row -> sentence(row.joinToString(", ") { inlinePlain(it) }) }
        }
    }
    return UNDERSCORE_EMPHASIS.replace(parts.joinToString(" ")) { it.groupValues[1] }
        .replace(Regex("\\s+"), " ").trim()
}

private val LANGUAGES = mapOf(
    "kt" to "Kotlin", "kotlin" to "Kotlin", "kts" to "Kotlin", "ts" to "TypeScript", "typescript" to "TypeScript",
    "tsx" to "TypeScript", "js" to "JavaScript", "javascript" to "JavaScript", "py" to "Python", "python" to "Python",
    "sh" to "shell", "bash" to "shell", "shell" to "shell", "zsh" to "shell", "console" to "shell",
    "hoon" to "Hoon", "json" to "JSON", "yaml" to "YAML", "yml" to "YAML", "go" to "Go", "rust" to "Rust", "rs" to "Rust",
    "diff" to "diff", "sql" to "SQL", "html" to "HTML", "css" to "CSS", "java" to "Java", "c" to "C", "cpp" to "C plus plus",
    "toml" to "TOML", "xml" to "XML", "md" to "markdown", "markdown" to "markdown", "text" to "text", "txt" to "text",
)

/** A code block as said aloud: "A 20 line Kotlin block." */
internal fun codeMention(code: MdBlock.Code): String {
    val n = code.text.lines().size
    val lang = code.lang.lowercase().let { LANGUAGES[it] ?: it.takeIf { l -> l.isNotEmpty() && l.all { c -> c.isLetter() } } } ?: "code"
    return if (n == 1) "A one line $lang block." else "A $n line $lang block."
}

private fun sentence(s: String): String {
    val t = s.trim()
    return if (t.isEmpty() || t.last() in TERMINAL) t else "$t."
}

/**
 * [text] in pieces of at most [max] characters for a speech engine:
 * whole sentences where they fit, else whole words, and a word longer
 * than [max] cut.
 */
fun speechChunks(text: String, max: Int): List<String> {
    val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.flatMap { it.chunked(max) }
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    for (w in words) {
        if (cur.isNotEmpty() && cur.length + 1 + w.length > max) { out.add(cur.toString()); cur.clear() }
        if (cur.isNotEmpty()) cur.append(' ')
        cur.append(w)
        // a sentence end closes the piece, so pieces break at sentences when they can
        if (w.last() in setOf('.', '!', '?')) { out.add(cur.toString()); cur.clear() }
    }
    if (cur.isNotEmpty()) out.add(cur.toString())
    return out
}
