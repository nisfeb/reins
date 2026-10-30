package io.nisfeb.reins.reins

/*
 * A ship's refusal (a poke's or a watch's nack) carries its whole tang:
 * the reason, and a source span for each frame it crashed through
 * (`/app/reins/hoon:<[2.398 14].[2.398 78]>`). People see the reason
 * alone; the error log keeps the whole text.
 */

// `/app/reins/hoon:<[2.398 14].[2.398 78]>` and the like, from any file
private val SPAN = Regex("""^/\S*:<\[[\d.]+ [\d.]+]\.\[[\d.]+ [\d.]+]>$""")

// the files a frame's line names, when it is not a span
private val SOURCE = Regex("""^/(app|sys|lib|sur|mar|gen|ted|tests)/\S*$""")

// what a crash says besides its reason
private val NOISE = setOf("crash", "bail: exit", "bail: fail", "bail: evil", "bail: meme", "mint-vain", "nest-fail", "mull-grow")

// a tang leaf as it may be written: `[%leaf "x"]`, `leaf+"x"`, `"x"`
private val LEAF = Regex("""^(?:\[%leaf\s+|leaf\+)?"(.*?)"]?$""")

/** The prefixes a reason carries from the desk, for whoever reads the tang. */
private val PREFIXES = listOf("reins-queue: ", "reins: ")

/** Each line of [raw] that says something: its spans, file names and crash noise gone, leaves unwrapped. */
private fun meaningful(raw: String): List<String> =
    raw.split('\n').asSequence()
        .map { it.trim() }
        .map { l -> LEAF.matchEntire(l)?.groupValues?.get(1)?.trim() ?: l }
        .filter { it.isNotEmpty() && !SPAN.matches(it) && !SOURCE.matches(it) && it !in NOISE }
        .filterNot { it.startsWith("/") && ":<[" in it }
        .toList()

/**
 * [raw], a ship's error text, reduced to its reason: the first line that
 * is not a source span or crash noise, without a desk prefix
 * (`reins-queue: `); null when no line says anything.
 */
fun shipMessage(raw: String?): String? {
    val line = meaningful(raw ?: return null).firstOrNull() ?: return null
    return PREFIXES.fold(line) { l, p -> l.removePrefix(p) }.trim().ifEmpty { null }
}

/** The reason in a refusal from our ship's queue ("reins-queue: …"), if it is one. */
fun queueRefusal(e: PokeRefused): String? =
    meaningful(e.message.orEmpty()).firstNotNullOfOrNull { l ->
        l.substringAfter("reins-queue: ", "").trim().ifEmpty { null }
    }

/** The queue's refusal of an edit or delete of a message no longer in it. */
const val QUEUE_GONE = "that message is not queued (sent already?)"

/** The queue's refusal of an edit or delete of the message being handed over. */
const val QUEUE_SENDING = "that message is being sent"

/** A queue refusal people read as a sentence of its own; null when it reads well as it is. */
fun friendlyRefusal(reason: String): String? = when (reason) {
    QUEUE_GONE -> "That message was already sent."
    QUEUE_SENDING -> "That message is being sent and can't be changed now."
    else -> null
}
