package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.reins.sessionModel

/**
 * A session as a short "report" (P3): a markdown document with the session's
 * title, project, machine, account, model and duration, the files it touched,
 * and its final assistant message. Unlike [sessionMarkdown] (the full
 * transcript export), this is a one-page summary.
 *
 * PURE and Compose-free so it can be unit-tested without a live channel: it
 * takes only the [summary] the store holds and the session [log].
 *
 * The "files touched" list is the distinct file-path basenames from Edit,
 * Write and MultiEdit tool blocks in the log, in first-seen order.
 *
 * NOTE: the P3 brief also calls for a "commits" field, which depends on git
 * state (F2); that is not built yet, so commits are omitted here. Add them
 * once F2 lands.
 */
fun sessionReport(summary: SessionSummary, log: List<Pair<Long, SessionEvent>>): String {
    val parts = mutableListOf<String>()
    parts += "# ${summary.title.ifBlank { "session" }}"

    val model = summary.sessionModel().ifBlank { null }?.let(::modelLabel)
    val header = buildList {
        summary.project.ifBlank { null }?.let { add("- **Project:** $it") }
        summary.host.ifBlank { null }?.let { add("- **Machine:** $it") }
        summary.account.ifBlank { null }?.let { add("- **Account:** $it") }
        model?.let { add("- **Model:** $it") }
        reportDuration(summary.created, summary.active)?.let { add("- **Duration:** $it") }
    }
    if (header.isNotEmpty()) parts += header.joinToString("\n")
    parts += "---"

    val touched = filesTouched(log)
    parts += "## Files touched"
    parts += if (touched.isEmpty()) "_none_" else touched.joinToString("\n") { "- $it" }

    parts += "## Final message"
    parts += finalAssistantText(log) ?: "_none_"

    return parts.joinToString("\n\n") + "\n"
}

/** `1:02:05`, `3:15`; null when the span is unknown (times missing or not after). */
private fun reportDuration(createdS: Long, activeS: Long): String? {
    if (createdS <= 0 || activeS <= createdS) return null
    return fmtElapsed((activeS - createdS) * 1000)
}

/** The distinct file-path basenames from Edit/Write/MultiEdit tool blocks, first-seen first. */
private fun filesTouched(log: List<Pair<Long, SessionEvent>>): List<String> {
    val seen = LinkedHashSet<String>()
    for ((_, e) in log) {
        val c = (e as? SessionEvent.Output)?.content
        val name = when (c) {
            is OutputContent.Tool -> c.name
            is OutputContent.ToolUse -> c.name
            else -> null
        } ?: continue
        if (name != "Edit" && name != "Write" && name != "MultiEdit") continue
        val input = when (c) {
            is OutputContent.Tool -> c.input
            is OutputContent.ToolUse -> c.input
            else -> ""
        }
        toolFilePath(input)?.let { seen += reportBasename(it) }
    }
    return seen.toList()
}

/** The final assistant text in the log (the last [OutputContent.Text]), trimmed; null if none. */
private fun finalAssistantText(log: List<Pair<Long, SessionEvent>>): String? {
    for ((_, e) in log.asReversed()) {
        val c = (e as? SessionEvent.Output)?.content
        if (c is OutputContent.Text) return c.text.trim().ifBlank { null }
    }
    return null
}

/** The `file_path` string field of a tool input JSON object, or null. */
private fun toolFilePath(input: String): String? {
    val o = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(input) as? kotlinx.serialization.json.JsonObject
    }.getOrNull() ?: return null
    val v = o["file_path"] as? kotlinx.serialization.json.JsonPrimitive ?: return null
    return v.takeIf { it.isString }?.content?.ifBlank { null }
}

/** The last `/`-separated part of a path, the path itself if it has none. */
private fun reportBasename(path: String): String = path.substringAfterLast('/').ifBlank { path }
