package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asBool
import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder

/** Origin of a unified board card (protocol 23). */
enum class TaskSource(val wire: String) {
    Manual("manual"),
    Request("request"),
    Sheet("sheet"),
}

/**
 * Additive per-card metadata from `/x/tasks` (protocol 23). Holds workstream
 * sheet attribution, explicit human readiness, frozen execution spec,
 * post-start spec-edit flags, and archival/hidden state.
 */
data class TaskMeta(
    val source: TaskSource = TaskSource.Manual,
    val sheetId: String? = null,
    val sheetName: String? = null,
    val shortId: String = "",
    val title: String = "",
    val priority: Long = 100L,
    val rowOrder: Long = 0L,
    val draft: Boolean = false,
    val ready: Boolean = false,
    val started: Boolean = false,
    val frozenSpec: String? = null,
    val sheetSpec: String? = null,
    val specEdited: Boolean = false,
    val specEditAcked: Boolean = false,
    val removedFromSheet: Boolean = false,
    val hidden: Boolean = false,
    val idConfirmed: Boolean = true,
    val ownerParked: Boolean = false,
    val opts: String = "",
    val queuedAt: Long? = null,
    val note: String = "",
)

/** Lifecycle status of a collaborative Lattice workstream sheet (protocol 23). */
enum class SheetStatus(val wire: String) {
    Creating("creating"),
    Active("active"),
    Error("error"),
    Archived("archived"),
}

/** Execution defaults owned by Reins for a collaborative workstream sheet. */
data class SheetDefaults(
    val project: String? = null,
    val host: String? = null,
    val agent: String = "claude-code",
    val model: String = "",
    val mode: String = DEFAULT_PERMISSION_MODE,
    val account: String? = null,
)

/** Live card counts for a workstream sheet. */
data class SheetCounts(
    val active: Int = 0,
    val queued: Int = 0,
    val drafts: Int = 0,
    val done: Int = 0,
)

/** One collaborative Lattice workstream sheet from `/x/sheets` (protocol 23). */
data class WorkstreamSheet(
    val id: String,
    val name: String,
    val page: String,
    val status: SheetStatus,
    val concurrency: Int = 1,
    val defaults: SheetDefaults = SheetDefaults(),
    val rev: Long = 0L,
    val created: Long = 0L,
    val lastSync: Long? = null,
    val lastError: String = "",
    val archived: Long? = null,
    val counts: SheetCounts = SheetCounts(),
)

/** Response from `/x/sheets` (protocol 23). */
data class SheetsResponse(
    val latticeConnected: Boolean = false,
    val sheets: List<WorkstreamSheet> = emptyList(),
)

/**
 * Slug derived from a sheet [name] for `boards/<slug>` preview. Matches
 * `++sheet-slug` in `desk/lib/reins.hoon` byte-for-byte: ASCII `a-z0-9` kept
 * (uppercase folded to lowercase), `' '`, `'-'`, `'_'`, `'.'`, `'/'` mapped to
 * `'-'` with consecutive dashes collapsed, other characters dropped, leading and
 * trailing `'-'` trimmed, truncated to 48 bytes with trailing `'-'` trimmed
 * again, falling back to `"sheet"` if empty.
 */
fun sheetSlug(name: String): String {
    val out = StringBuilder()
    var dash = false
    for (c in name) {
        when {
            c in 'a'..'z' || c in '0'..'9' -> {
                out.append(c)
                dash = false
            }
            c in 'A'..'Z' -> {
                out.append(c + 32)
                dash = false
            }
            c == ' ' || c == '-' || c == '_' || c == '.' || c == '/' -> {
                if (!dash) {
                    out.append('-')
                    dash = true
                }
            }
        }
    }
    val trimmed = out.toString().trim('-').take(48).trimEnd('-')
    return trimmed.ifEmpty { "sheet" }
}

/** Live Lattice page path preview (`boards/<slug>`) for a sheet [name]. */
fun sheetPagePreview(name: String): String = "boards/${sheetSlug(name)}"

/** Direct Lattice web URL for opening and sharing [page] on [shipBaseUrl]. */
fun latticeSheetUrl(shipBaseUrl: String?, page: String): String? {
    val base = shipBaseUrl?.trimEnd('/')?.takeIf { it.isNotBlank() } ?: return null
    val p = page.trim().takeIf { it.isNotEmpty() } ?: return null
    val encoded = URLEncoder.encode(p, "UTF-8").replace("+", "%20")
    return "$base/apps/lattice/app?name=$encoded"
}

/** Whether [task] is a sheet/manual draft waiting for human readiness in Parked. */
fun Task.isDraft(): Boolean = meta?.draft == true

/** Whether [task] has an unacknowledged post-start spec edit from its sheet. */
fun Task.hasUnackedSpecEdit(): Boolean =
    meta?.specEdited == true && meta.specEditAcked == false

/** Whether [task] was removed from its source sheet after execution began. */
fun Task.isRemovedFromSheet(): Boolean = meta?.removedFromSheet == true

/** Whether [task] is hidden by default (archived sheet or deleted unstarted row). */
fun Task.isHidden(): Boolean = meta?.hidden == true

/** Whether [task] is a newly ingested sheet card waiting for its ID write-back to confirm. */
fun Task.isSyncingId(): Boolean =
    meta?.source == TaskSource.Sheet && meta.idConfirmed == false

/** Display headline for [task]: explicit title if set, otherwise its item/spec. */
fun Task.displayHeadline(): String =
    meta?.title?.trim()?.takeIf { it.isNotEmpty() } ?: item

/** Effective execution spec: frozen spec once started, otherwise current item. */
fun Task.effectiveSpec(): String =
    meta?.frozenSpec?.takeIf { it.isNotEmpty() } ?: item

// ---------------------------------------------------------------------------
// Parsers — total, never throw
// ---------------------------------------------------------------------------

private fun parseTimestamp(el: JsonElement?): Long? =
    el.asLong() ?: daToUnix(el.asStr())

private fun parseTaskSource(s: String?): TaskSource = when (s) {
    "request" -> TaskSource.Request
    "sheet" -> TaskSource.Sheet
    else -> TaskSource.Manual
}

private fun parseSheetStatus(s: String?): SheetStatus = when (s) {
    "creating" -> SheetStatus.Creating
    "active" -> SheetStatus.Active
    "error" -> SheetStatus.Error
    "archived" -> SheetStatus.Archived
    else -> SheetStatus.Active
}

/** Parse additive `meta` object on a `/x/tasks` item; null when absent or malformed. */
fun parseTaskMeta(el: JsonElement?): TaskMeta? {
    val o = el as? JsonObject ?: return null
    return TaskMeta(
        source = parseTaskSource(o["source"].asStr()),
        sheetId = (o["sheetId"].asStr() ?: o["sheet"].asStr())?.takeIf { it.isNotBlank() },
        sheetName = o["sheetName"].asStr()?.takeIf { it.isNotBlank() },
        shortId = o["shortId"].asStr().orEmpty(),
        title = o["title"].asStr().orEmpty(),
        priority = o["priority"].asLong() ?: 100L,
        rowOrder = o["rowOrder"].asLong() ?: 0L,
        draft = o["draft"].asBool() == true,
        ready = o["ready"].asBool() == true,
        started = o["started"].asBool() == true,
        frozenSpec = o["frozenSpec"].asStr(),
        sheetSpec = o["sheetSpec"].asStr(),
        specEdited = o["specEdited"].asBool() == true,
        specEditAcked = o["specEditAcked"].asBool() == true,
        removedFromSheet = o["removedFromSheet"].asBool() == true,
        hidden = o["hidden"].asBool() == true,
        idConfirmed = o["idConfirmed"].asBool() ?: true,
        ownerParked = o["ownerParked"].asBool() == true,
        opts = o["opts"].asStr().orEmpty(),
        queuedAt = parseTimestamp(o["queuedAt"]),
        note = o["note"].asStr().orEmpty(),
    )
}

/** Parse `/x/sheets`: `{"latticeConnected":bool,"sheets":[...]}`. */
fun parseSheetsResponse(el: JsonElement): SheetsResponse {
    val o = el as? JsonObject ?: return SheetsResponse()
    val connected = o["latticeConnected"].asBool() == true
    val sheets = (o["sheets"] as? JsonArray).orEmpty().mapNotNull(::parseWorkstreamSheet)
    return SheetsResponse(connected, sheets)
}

/** Parse a single workstream sheet object from `/x/sheets`. Null if malformed. */
fun parseWorkstreamSheet(el: JsonElement?): WorkstreamSheet? {
    val o = el as? JsonObject ?: return null
    val id = o["id"].asStr()?.takeIf { it.isNotBlank() } ?: return null
    val name = o["name"].asStr()?.takeIf { it.isNotBlank() } ?: return null
    val page = o["page"].asStr().orEmpty()
    val defObj = o["defaults"] as? JsonObject
    val defaults = SheetDefaults(
        project = defObj?.get("project").asStr()?.takeIf { it.isNotBlank() },
        host = defObj?.get("host").asStr()?.takeIf { it.isNotBlank() },
        agent = defObj?.get("agent").asStr()?.takeIf { it.isNotBlank() } ?: "claude-code",
        model = defObj?.get("model").asStr().orEmpty(),
        mode = defObj?.get("mode").asStr()?.takeIf { it.isNotBlank() } ?: DEFAULT_PERMISSION_MODE,
        account = defObj?.get("account").asStr()?.takeIf { it.isNotBlank() },
    )
    val cObj = o["counts"] as? JsonObject
    val counts = SheetCounts(
        active = ((cObj?.get("active") ?: o["active"]).asLong() ?: 0L).toInt().coerceAtLeast(0),
        queued = ((cObj?.get("queued") ?: o["queued"]).asLong() ?: 0L).toInt().coerceAtLeast(0),
        drafts = ((cObj?.get("drafts") ?: o["drafts"]).asLong() ?: 0L).toInt().coerceAtLeast(0),
        done = ((cObj?.get("done") ?: o["done"]).asLong() ?: 0L).toInt().coerceAtLeast(0),
    )
    return WorkstreamSheet(
        id = id,
        name = name,
        page = page,
        status = parseSheetStatus(o["status"].asStr()),
        concurrency = (o["concurrency"].asLong() ?: 1L).toInt().coerceAtLeast(1),
        defaults = defaults,
        rev = o["rev"].asLong() ?: 0L,
        created = parseTimestamp(o["created"]) ?: 0L,
        lastSync = parseTimestamp(o["lastSync"]),
        lastError = o["lastError"].asStr().orEmpty(),
        archived = parseTimestamp(o["archived"]),
        counts = counts,
    )
}

// ---------------------------------------------------------------------------
// Builders — reins-sheet
// ---------------------------------------------------------------------------

private fun sheetDefaultsObject(d: SheetDefaults): JsonObject = buildJsonObject {
    put("project", d.project?.trim()?.takeIf { it.isNotEmpty() }?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: JsonNull)
    put("host", d.host?.trim()?.takeIf { it.isNotEmpty() }?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: JsonNull)
    put("agent", d.agent.trim().ifBlank { "claude-code" })
    put("model", d.model.trim())
    put("mode", d.mode.trim().ifBlank { DEFAULT_PERMISSION_MODE })
    put("account", d.account?.trim()?.takeIf { it.isNotEmpty() }?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: JsonNull)
}

/** `{"action":"create","name":…,"concurrency":N,"defaults":{…}}`. */
fun sheetCreate(name: String, concurrency: Int, defaults: SheetDefaults): JsonObject = buildJsonObject {
    put("action", "create")
    put("name", name.trim())
    put("concurrency", concurrency.coerceAtLeast(1))
    put("defaults", sheetDefaultsObject(defaults))
}

/** `{"action":"update","id":…,"name":…,"concurrency":N,"defaults":{…}}`. */
fun sheetUpdate(id: String, name: String, concurrency: Int, defaults: SheetDefaults): JsonObject = buildJsonObject {
    put("action", "update")
    put("id", id)
    put("name", name.trim())
    put("concurrency", concurrency.coerceAtLeast(1))
    put("defaults", sheetDefaultsObject(defaults))
}

/** `{"action":"sync","id":…}`. */
fun sheetSync(id: String): JsonObject = buildJsonObject {
    put("action", "sync")
    put("id", id)
}

/** `{"action":"archive","id":…}`. */
fun sheetArchive(id: String): JsonObject = buildJsonObject {
    put("action", "archive")
    put("id", id)
}

/** `{"action":"ack-spec-edit","task":…,"spawn":true|false}`. */
fun sheetAckSpecEdit(taskId: String, spawn: Boolean): JsonObject = buildJsonObject {
    put("action", "ack-spec-edit")
    put("task", taskId)
    put("spawn", spawn)
}
