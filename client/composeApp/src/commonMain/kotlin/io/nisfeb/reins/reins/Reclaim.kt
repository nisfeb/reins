package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Free up space on a machine: the harness's reclaim pseudo-agent lists what
 * it could delete and lose nothing (a scan), then deletes the listed things
 * we name (a clean). Each is one short session. The harness decides what is
 * safe, and scans again before it deletes; the app only chooses among what
 * it was offered.
 */
const val RECLAIM_AGENT = "reclaim"
const val RECLAIM_SCAN_OPTS = """{"action":"scan"}"""

/** Whether a machine's harness can free space: only one that lists the agent. */
fun canReclaim(agents: List<AgentDesc>?): Boolean = agents.orEmpty().any { it.id == RECLAIM_AGENT }

data class ReclaimItem(val id: String, val kind: String, val path: String, val bytes: Long, val why: String)
data class ReclaimKept(val path: String, val why: String)

/** What a scan offers. */
data class ReclaimScan(val items: List<ReclaimItem>, val totalBytes: Long)

/** What a clean did: the things removed, the ones kept and why, and the space freed. */
data class ReclaimResult(val items: List<ReclaimItem>, val kept: List<ReclaimKept>, val bytes: Long)

/** A reclaim session as the dialog shows it: still going (and what it says), its scan or result, or why it could not. */
data class ReclaimView(
    val loading: Boolean,
    val scan: ReclaimScan? = null,
    val result: ReclaimResult? = null,
    val error: String? = null,
    /** The harness's own words while it works ("looking for space to free"). */
    val progress: String? = null,
)

private fun parseItems(a: JsonArray?): List<ReclaimItem> = a.orEmpty().mapNotNull { e ->
    val o = e as? JsonObject ?: return@mapNotNull null
    ReclaimItem(
        o["id"].asStr() ?: return@mapNotNull null, o["kind"].asStr() ?: "", o["path"].asStr() ?: return@mapNotNull null,
        (o["bytes"].asLong() ?: 0L).coerceAtLeast(0L), o["why"].asStr() ?: "",
    )
}

/** A session output's scan block, or null when it is not one. */
fun parseReclaimScan(raw: String): ReclaimScan? {
    val o = (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)?.get("reclaim") as? JsonObject ?: return null
    val items = parseItems(o["items"] as? JsonArray)
    return ReclaimScan(items, o["totalBytes"].asLong() ?: items.sumOf { it.bytes })
}

/** A session output's clean block, or null when it is not one. */
fun parseReclaimResult(raw: String): ReclaimResult? {
    val o = (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)?.get("reclaimed") as? JsonObject ?: return null
    val items = parseItems(o["items"] as? JsonArray)
    val kept = (o["kept"] as? JsonArray).orEmpty().mapNotNull { e ->
        val k = e as? JsonObject ?: return@mapNotNull null
        ReclaimKept(k["path"].asStr() ?: return@mapNotNull null, k["why"].asStr() ?: "")
    }
    return ReclaimResult(items, kept, o["bytes"].asLong() ?: items.sumOf { it.bytes })
}

fun reclaimView(st: SessionUiState?): ReclaimView {
    val log = st?.log.orEmpty()
    val raws = log.asReversed().mapNotNull { (_, e) -> ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json }
    raws.firstNotNullOfOrNull { parseReclaimResult(it) }?.let { return ReclaimView(false, result = it) }
    raws.firstNotNullOfOrNull { parseReclaimScan(it) }?.let { return ReclaimView(false, scan = it) }
    val detail = latestStatus(log)?.detail?.ifBlank { null }
    val why = listOfNotNull(st?.error, detail).joinToString(" ")
    return when {
        "unknown agent" in why -> ReclaimView(false, error = "The harness there is too old to free space. Update it first.")
        // a remote host's nack reaches us only as this
        st?.status == "unreachable" && detail == "command rejected by host" ->
            ReclaimView(false, error = "That machine refused: this ship may not start sessions there.")
        st?.status in setOf("failed", "unreachable", "killed", "lost") || st?.error != null ->
            ReclaimView(false, error = detail ?: st?.error ?: "free up space failed")
        // done with nothing sent: an output the mirror lost
        st?.status == "done" -> ReclaimView(false, error = detail ?: "the machine sent nothing back")
        else -> ReclaimView(loading = true, progress = detail)
    }
}

/** The clean request for the chosen [ids]. */
fun reclaimCleanOpts(ids: Collection<String>): String = buildJsonObject {
    put("action", "clean")
    putJsonArray("ids") { ids.forEach { add(it) } }
}.toString()

/** "5.8 GB", "36 MB", "4 kB", "512 B": decimal units, one decimal under ten. */
fun humanBytes(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L)
    if (b < 1000) return "$b B"
    val units = listOf("kB", "MB", "GB", "TB")
    var v = b / 1000.0
    var u = 0
    while (v >= 999.95 && u < units.lastIndex) { v /= 1000.0; u++ }
    // tenths, rounded half up, with no formatter (common code has none)
    val tenths = kotlin.math.round(v * 10).toLong()
    return if (tenths < 100 && tenths % 10 != 0L) "${tenths / 10}.${tenths % 10} ${units[u]}"
    else "${kotlin.math.round(v).toLong()} ${units[u]}"
}

/** A kind as the dialog heads its group. */
fun reclaimKindLabel(kind: String): String = when (kind) {
    "worktree" -> "Finished git worktrees"
    "rust-target" -> "Rust build output"
    "tmp" -> "Old temp files"
    "checkpoints" -> "File checkpoints of old sessions"
    else -> kind.ifBlank { "Other" }
}

private val KIND_ORDER = listOf("worktree", "rust-target", "tmp", "checkpoints")

data class ReclaimGroup(val kind: String, val label: String, val items: List<ReclaimItem>, val bytes: Long)

/** The items by kind: the known kinds in a fixed order, then any other, each largest first. */
fun reclaimGroups(items: List<ReclaimItem>): List<ReclaimGroup> =
    items.groupBy { it.kind }.entries
        .sortedWith(compareBy({ KIND_ORDER.indexOf(it.key).let { i -> if (i < 0) KIND_ORDER.size else i } }, { it.key }))
        .map { (kind, xs) -> ReclaimGroup(kind, reclaimKindLabel(kind), xs.sortedByDescending { it.bytes }, xs.sumOf { it.bytes }) }

/** The space the chosen items hold. */
fun reclaimChosenBytes(items: List<ReclaimItem>, chosen: Set<String>): Long = items.filter { it.id in chosen }.sumOf { it.bytes }

/** The confirm button: "Free 5.8 GB", or "Nothing chosen". */
fun reclaimConfirmLabel(items: List<ReclaimItem>, chosen: Set<String>): String =
    if (items.none { it.id in chosen }) "Nothing chosen" else "Free ${humanBytes(reclaimChosenBytes(items, chosen))}"

/** A clean in a line: "Freed 5.8 GB: 3 removed, 1 kept". */
fun reclaimSummary(r: ReclaimResult): String =
    "Freed ${humanBytes(r.bytes)}: ${r.items.size} removed" + if (r.kept.isEmpty()) "" else ", ${r.kept.size} kept"
