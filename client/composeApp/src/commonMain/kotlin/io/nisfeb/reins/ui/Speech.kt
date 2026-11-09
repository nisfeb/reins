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
}

/** The app's speech, if this platform has any; null or unavailable hides the item. */
val LocalSpeech = staticCompositionLocalOf<Speech?> { null }

/** This platform's speech, released when it leaves composition; null when there is none. */
@Composable
expect fun rememberSpeech(): Speech?

private val TERMINAL = setOf('.', '!', '?', ':', ';')
private val UNDERSCORE_EMPHASIS = Regex("""(?<![\w])_(\S(?:[^_]*\S)?)_(?![\w])""")

/**
 * A message's markdown as words to say: code blocks left out, inline
 * markup dropped, a heading or list item ended as a sentence, all on one
 * line.
 */
fun speechText(md: String): String {
    val parts = parseMarkdownBlocks(md).mapNotNull { b ->
        when (b) {
            is MdBlock.Code -> null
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
