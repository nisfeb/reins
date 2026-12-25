package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.DiffLine
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.diffLineKind

/** What a tool call does, as the folded lines count it. */
private enum class ToolKind { Read, Change, Run, Search, Look, Agent, Other }

private fun toolKind(name: String): ToolKind = when (name) {
    "Read", "NotebookRead" -> ToolKind.Read
    "Edit", "Write", "MultiEdit", "NotebookEdit" -> ToolKind.Change
    "Bash" -> ToolKind.Run
    "Grep", "Glob", "WebSearch" -> ToolKind.Search
    "WebFetch" -> ToolKind.Look
    "Task", "Agent" -> ToolKind.Agent
    else -> ToolKind.Other
}

private const val TOOL_ARG_MAX = 80

/** One line, at most [TOOL_ARG_MAX] characters. */
private fun short(s: String): String =
    s.trim().replace('\n', ' ').let { if (it.length > TOOL_ARG_MAX) it.take(TOOL_ARG_MAX - 1) + "…" else it }

/** One call in words: `Ran a command: ls`, `Read a.kt`, `Searched for TODO`. */
fun toolSentence(name: String, input: String): String {
    val m = toolInputMap(input)
    fun arg(vararg keys: String) = keys.firstNotNullOfOrNull { k -> m[k]?.takeIf { it.isNotBlank() } }?.let(::short)
    val file = arg("file_path", "notebook_path", "path")
    // a call from an old log has its input as bare words
    val bare = input.takeIf { m.isEmpty() && it.isNotBlank() && !it.trimStart().startsWith("{") }?.let(::short)
    val any = arg("file_path", "notebook_path", "path", "command", "pattern", "url", "query", "description")
    fun said(verb: String, what: String?, none: String) = if (what == null) none else "$verb $what"
    return when (toolKind(name)) {
        ToolKind.Read -> said("Read", file ?: bare, "Read a file")
        ToolKind.Change -> said("Changed", file ?: bare, "Changed a file")
        ToolKind.Run -> said("Ran a command:", arg("command") ?: bare, "Ran a command")
        ToolKind.Search -> said("Searched for", arg("pattern", "query") ?: bare, "Searched")
        ToolKind.Look -> said("Looked at", arg("url") ?: bare, "Looked at a page")
        ToolKind.Agent -> said("Started an agent:", arg("description") ?: bare, "Started an agent")
        ToolKind.Other -> "Used ${humanizeMcp(name)}" + ((any ?: bare)?.let { ": $it" } ?: "")
    }
}

private fun times(n: Int): String = when (n) { 1 -> "once"; 2 -> "twice"; else -> "$n times" }

/** A run of calls in one line, in the order each kind first came: `Read 6 files, searched twice`. */
fun toolsSummary(calls: List<Pair<String, String>>): String {
    calls.singleOrNull()?.let { return toolSentence(it.first, it.second) }
    val byKind = calls.groupBy { toolKind(it.first) }
    var filesNamed = false
    return byKind.entries.joinToString(", ") { (kind, of) ->
        // the same file read or edited twice is one file; a call that names none counts itself
        fun files() = of.mapIndexed { i, (_, input) ->
            toolInputMap(input).let { it["file_path"] ?: it["notebook_path"] } ?: "#$i"
        }.toSet().size
        fun counted(n: Int, verb: String): String {
            val noun = if (filesNamed) "" else if (n == 1) " file" else " files"
            filesNamed = true
            return "$verb $n$noun"
        }
        when (kind) {
            ToolKind.Read -> counted(files(), "read")
            ToolKind.Change -> counted(files(), "changed")
            ToolKind.Run -> if (of.size == 1) "ran a command" else "ran ${of.size} commands"
            ToolKind.Search -> "searched ${times(of.size)}"
            ToolKind.Look -> if (of.size == 1) "looked at a page" else "looked at ${of.size} pages"
            ToolKind.Agent -> if (of.size == 1) "started an agent" else "started ${of.size} agents"
            ToolKind.Other -> if (of.size == 1) "used ${humanizeMcp(of[0].first)}" else "used ${of.size} other tools"
        }
    }.replaceFirstChar { it.uppercase() }
}

/** Lines a session added and removed. */
data class DiffCount(val added: Int, val removed: Int) {
    val isEmpty get() = added == 0 && removed == 0
}

/** What [diff] adds and removes. */
fun diffCount(diff: String): DiffCount = diffLines(diff).map(::diffLineKind).let { kinds ->
    DiffCount(kinds.count { it == DiffLine.Added }, kinds.count { it == DiffLine.Removed })
}

/**
 * What the session's own edits add up to, from the diffs in its log.
 * ponytail: a line edited twice counts twice, and work done through the
 * shell is not seen; the Changes panel has git's word for both.
 */
fun sessionDiffCount(log: List<Pair<Long, SessionEvent>>): DiffCount {
    val results = toolResults(log)
    var added = 0; var removed = 0
    for ((_, e) in log) {
        val tool = (e as? SessionEvent.Output)?.content as? OutputContent.Tool ?: continue
        val result = results[tool.id]
        if (result?.ok == false) continue
        val c = diffCount(result?.diff ?: tool.diff ?: continue)
        added += c.added; removed += c.removed
    }
    return DiffCount(added, removed)
}
