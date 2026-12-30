package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A tool call as a person reads it: a [title], then whichever of a
 * monospace [code] block, a [note], `key: value` [lines], a [diff] and a
 * collapsed [preview] fit the tool. Never a raw JSON blob.
 */
data class ToolPrompt(
    val title: String,
    val code: String? = null,
    val note: String? = null,
    val lines: List<String> = emptyList(),
    val diff: String? = null,
    val preview: String? = null,
    /** [diff] is only the start of the change. */
    val diffTruncated: Boolean = false,
)

private const val VALUE_MAX = 200
private const val TEXT_MAX = 2000

/** Keys the harness adds to a request's shown input (an edit's diff); never tool fields. */
private const val RESERVED = "__reins_"

private fun clipText(s: String): String = if (s.length > TEXT_MAX) s.take(TEXT_MAX) + "…" else s
private const val CRUDE_DIFF_MAX_LINES = 200

/** [path] relative to [cwd] when inside it, else as given. */
fun relPath(path: String, cwd: String): String {
    val base = cwd.trimEnd('/')
    return if (base.isNotEmpty() && path.startsWith("$base/")) path.removePrefix("$base/") else path
}

private fun clipValue(s: String): String = if (s.length > VALUE_MAX) s.take(VALUE_MAX - 1) + "…" else s

/** One line per top-level field: strings unquoted, the rest compact JSON, all clipped to one line. */
fun kvLines(o: JsonObject): List<String> = o.filterKeys { !it.startsWith(RESERVED) }.map { (k, v) ->
    val shown = if (v is JsonPrimitive && v.isString) v.content else v.toString()
    "$k: ${clipValue(shown.replace('\n', ' '))}"
}

/** Old lines then new lines, for an edit the harness sent no diff for. */
private fun crudeDiff(edits: List<Pair<String, String>>): String =
    edits.flatMap { (old, new) ->
        old.lines().filter { old.isNotEmpty() }.map { "-$it" } + new.lines().filter { new.isNotEmpty() }.map { "+$it" }
    }.take(CRUDE_DIFF_MAX_LINES).joinToString("\n")

private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * How a pending request for [tool] with raw JSON [input] reads. [cwd]
 * shortens paths inside it. An edit's diff is the one the harness sent
 * with this very request (`__reins_diff` in its input); without one, the
 * request's own old and new strings stand in. Never another call's diff.
 */
fun toolPrompt(tool: String, input: String, cwd: String = ""): ToolPrompt {
    val o = runCatching { Json.parseToJsonElement(input) as? JsonObject }.getOrNull()
        ?: return ToolPrompt(tool, lines = listOf(clipValue(input.replace('\n', ' '))))
    val diff = o.str("${RESERVED}diff")
    val cut = (o["${RESERVED}diffTruncated"] as? JsonPrimitive)?.content == "true"
    return clipped(describe(tool, o, input, cwd, diff)).copy(diffTruncated = cut)
}

private fun clipped(p: ToolPrompt) = p.copy(title = clipText(p.title), code = p.code?.let(::clipText), note = p.note?.let(::clipText))

private fun describe(tool: String, o: JsonObject, input: String, cwd: String, diff: String?): ToolPrompt {
    fun path(k: String = "file_path") = o.str(k)?.let { relPath(it, cwd) }
    return when (tool) {
        "Bash" -> ToolPrompt("Run a command", code = o.str("command") ?: "", note = o.str("description"))
        "Edit" -> ToolPrompt("Edit ${path() ?: "a file"}",
            diff = diff ?: crudeDiff(listOf((o.str("old_string") ?: "") to (o.str("new_string") ?: ""))))
        "MultiEdit" -> {
            val edits = (o["edits"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .map { (it.str("old_string") ?: "") to (it.str("new_string") ?: "") }
            ToolPrompt("Edit ${path() ?: "a file"} (${edits.size} edit${if (edits.size == 1) "" else "s"})",
                diff = diff ?: crudeDiff(edits))
        }
        "Write" -> {
            val content = o.str("content") ?: ""
            val n = content.lines().let { if (content.endsWith("\n")) it.size - 1 else it.size }
            // over a file already there, the harness says so and sends the change
            // against it, or says it could not read it
            val replaces = o.str("${RESERVED}replaces")
            ToolPrompt("Write ${path() ?: "a file"} ($n line${if (n == 1) "" else "s"})", preview = content,
                diff = diff.takeIf { replaces == "diff" },
                note = when (replaces) {
                    "diff" -> if (diff.isNullOrEmpty()) "Replaces the file already there. No line changes." else "Replaces the file already there."
                    "unread" -> "Replaces the file already there. Its current content could not be shown."
                    else -> null
                })
        }
        "Read" -> ToolPrompt("Read ${path() ?: "a file"}")
        "LS" -> ToolPrompt("List ${path("path") ?: "."}")
        "Glob", "Grep" -> ToolPrompt("Search for ${o.str("pattern") ?: ""}" + (path("path")?.let { " in $it" } ?: ""))
        "WebFetch" -> ToolPrompt("Fetch ${o.str("url") ?: ""}", note = o.str("prompt"))
        "WebSearch" -> ToolPrompt("Search the web for ${o.str("query") ?: ""}")
        "Task", "Agent" -> ToolPrompt("Run an agent: ${o.str("description") ?: o.str("subagent_type") ?: ""}",
            preview = o.str("prompt"))
        "AskUserQuestion" -> {
            val qs = parseQuestions(input).orEmpty()
            ToolPrompt("Ask you: ${qs.firstOrNull()?.question ?: ""}",
                lines = qs.flatMap { q -> q.options.map { "${q.header}: ${it.label}" } })
        }
        else -> {
            val mcp = Regex("^mcp__(.+?)__(.+)$").find(tool)
            ToolPrompt(mcp?.let { "${it.groupValues[1]} · ${it.groupValues[2]}" } ?: tool, lines = kvLines(o))
        }
    }
}

// ---------------------------------------------------------------------------
// AskUserQuestion
// ---------------------------------------------------------------------------

data class QuestionOption(val label: String, val description: String)
data class Question(val question: String, val header: String, val options: List<QuestionOption>, val multiSelect: Boolean)

/** AskUserQuestion's questions, or null when [input] has none. */
fun parseQuestions(input: String): List<Question>? {
    val o = runCatching { Json.parseToJsonElement(input) as? JsonObject }.getOrNull() ?: return null
    val qs = (o["questions"] as? JsonArray).orEmpty().mapNotNull { el ->
        val q = el as? JsonObject ?: return@mapNotNull null
        val text = q.str("question") ?: return@mapNotNull null
        Question(
            clipText(text), q.str("header") ?: "",
            (q["options"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { op ->
                op.str("label")?.let { l -> QuestionOption(l, op.str("description") ?: "") }
            } },
            (q["multiSelect"] as? JsonPrimitive)?.content == "true",
        )
    }
    return qs.ifEmpty { null }
}

/**
 * The answer string the SDK expects for [q]: the picked labels in option
 * order, comma-separated; for a single choice, [other] text replaces the
 * pick, and for a multi-select it is added. Null when nothing is given.
 */
fun answerFor(q: Question, picked: Set<String>, other: String): String? {
    val extra = other.trim()
    val labels = q.options.map { it.label }.filter { it in picked }
    val parts = if (q.multiSelect) labels + listOfNotNull(extra.ifEmpty { null })
        else listOfNotNull(extra.ifEmpty { null } ?: labels.firstOrNull())
    return parts.joinToString(", ").ifEmpty { null }
}

private const val ANSWERS_OFFER = "answers"
private const val ANSWERS_ANSWER = ":answers:"
private const val ANSWERS_MAX_BYTES = 8192

/** The offers a harness marked on a reqId, `perm-3+always+answers` → {always, answers}. */
fun reqOffers(reqId: String): Set<String> = reqId.split('+').drop(1).toSet()

/** The harness takes AskUserQuestion answers on this request (an older one never offers). */
fun canAnswer(reqId: String): Boolean = ANSWERS_OFFER in reqOffers(reqId)

/** The reqId that carries [answers] to the harness, or null over the 8 KB cap. */
@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
fun answersReqId(reqId: String, answers: Map<String, String>): String? {
    val json = JsonObject(answers.mapValues { JsonPrimitive(it.value) }).toString().encodeToByteArray()
    if (json.size > ANSWERS_MAX_BYTES) return null
    return reqId + ANSWERS_ANSWER + kotlin.io.encoding.Base64.UrlSafe.encode(json)
}
