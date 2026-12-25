package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asStr

/** This client's version; kept equal to gradle.properties' reins.versionName (a test checks). */
const val CLIENT_VERSION = "0.2.115"

/** The desk protocol this client speaks: desk/lib/reins.hoon's ++protocol (a test checks). */
const val CLIENT_PROTOCOL = 23L

/** What a harness says of itself: package version, checkout sha, and the desk protocol it expects. */
data class HarnessVersion(val version: String, val sha: String, val protocol: Long)

/**
 * Each mismatch with what this client expects, as a line for the "update
 * needed" banner: the ship's desk protocol, each online device's, and each
 * reporting harness's. An older desk reports no protocol at all; a device
 * whose harness is up but says nothing of its version runs an older harness.
 */
fun versionWarnings(our: String, info: DeviceInfo): List<String> = buildList {
    val p = info.protocol
    if (p == null) add("$our: desk too old to report its protocol — update needed")
    else if (p != CLIENT_PROTOCOL) add("$our: desk protocol $p, client expects $CLIENT_PROTOCOL — update needed")
    info.selfHarness?.let { harnessWarning(our, it)?.let(::add) }
    info.devices.filter { it.online }.forEach { d ->
        val dp = d.protocol
        when {
            dp == null -> add("${d.ship}: desk too old to report its protocol — update needed")
            dp != CLIENT_PROTOCOL -> add("${d.ship}: desk protocol $dp, client expects $CLIENT_PROTOCOL — update needed")
        }
        val hv = d.harnessVersion
        if (hv != null) harnessWarning(d.ship, hv)?.let(::add)
        else if (dp != null && d.harness == "up") add("${d.ship}: harness too old to report its version — update needed")
    }
}

private fun harnessWarning(ship: String, h: HarnessVersion): String? =
    if (h.protocol == CLIENT_PROTOCOL) null
    else "$ship: harness ${h.version} (${h.sha}) expects protocol ${h.protocol}, client $CLIENT_PROTOCOL — update needed"

/** Whether [ship]'s harness can update itself: it reports a version (v0.2.0 on) and is not a watcher. */
fun canUpdateHarness(ship: String, our: String, info: DeviceInfo?): Boolean = when {
    info == null -> false
    ship == our -> info.selfHarness != null
    else -> info.devices.firstOrNull { it.ship == ship }?.let { !it.isWatcher && it.harnessVersion != null } == true
}

/** The commit a harness runs and the one its checkout is at now (short shas). */
data class HarnessCheckout(val running: String, val checkout: String)

/**
 * What a machine's harness says of its own checkout, `{"harness":{"running",
 * "checkout"}}` on its changes agent's meta (the desk passes an agent's meta
 * through as it is); null from an older harness or a machine with no inventory.
 */
fun harnessCheckout(agents: List<AgentDesc>?): HarnessCheckout? {
    val meta = agents?.firstOrNull { it.id == CHANGES_AGENT }?.meta ?: return null
    val h = runCatching {
        (kotlinx.serialization.json.Json.parseToJsonElement(meta) as? kotlinx.serialization.json.JsonObject)
            ?.get("harness") as? kotlinx.serialization.json.JsonObject
    }.getOrNull() ?: return null
    val running = h["running"].asStr()?.takeIf { it.isNotBlank() } ?: return null
    val checkout = h["checkout"].asStr()?.takeIf { it.isNotBlank() } ?: return null
    return HarnessCheckout(running, checkout)
}

/**
 * A machine whose harness checkout moved (an update merged) while the
 * process still runs the old code: "Restart pending: running 3678efb,
 * checkout d78c7f3". Null when they agree or the harness does not say.
 */
fun restartPending(agents: List<AgentDesc>?): String? {
    val c = harnessCheckout(agents) ?: return null
    if (c.running.startsWith(c.checkout) || c.checkout.startsWith(c.running)) return null
    return "Restart pending: running ${c.running}, checkout ${c.checkout}"
}

/**
 * A harness older than the newest release this client knows of ([newest]:
 * a newer release the update check found, else this client's own):
 * "Behind release: running 0.2.50, newest 0.2.57". Null when current or
 * when either version will not parse.
 */
fun behindRelease(h: HarnessVersion?, newest: String): String? {
    val v = h?.version?.takeIf { it.isNotBlank() } ?: return null
    if (!versionNewer(newest, v)) return null
    return "Behind release: running $v, newest ${newest.removePrefix("v")}"
}

/** A machine's harness notes for the Machines screen: a restart pending, then a release it is behind. */
fun harnessNotes(agents: List<AgentDesc>?, h: HarnessVersion?, newest: String): List<String> =
    listOfNotNull(restartPending(agents), behindRelease(h, newest)) + hostsDown(agents)

/**
 * A machine's project hosts that are down, one line each: `{"hosts":[{root,
 * ssh,up,why}]}` on claude-code's meta. A host not yet asked after (no
 * `up`) and an older harness (no `hosts`) say nothing.
 */
fun hostsDown(agents: List<AgentDesc>?): List<String> {
    val meta = agents?.firstOrNull { it.id == "claude-code" }?.meta ?: return emptyList()
    val hosts = runCatching {
        (kotlinx.serialization.json.Json.parseToJsonElement(meta) as? kotlinx.serialization.json.JsonObject)
            ?.get("hosts") as? kotlinx.serialization.json.JsonArray
    }.getOrNull() ?: return emptyList()
    return hosts.mapNotNull { e ->
        val o = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
        fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        val up = (o["up"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { !it.isString }?.content
        if (up != "false") null
        else str("why")?.takeIf { it.isNotBlank() } ?: "${str("root") ?: "a project host"} is down (${str("ssh") ?: "?"})"
    }
}

/**
 * What a machine's harness does with a Claude session beyond the plain
 * protocol (`{"features":[...]}` on claude-code's meta, harness v0.2.63):
 * "rollover", "stop-task", "rewind" and so on. Empty for an older harness,
 * so the app offers none of them there: an old harness would pass a control
 * turn on to the model as a message, or start a rollover as a plain session.
 */
fun harnessFeatures(agents: List<AgentDesc>?): Set<String> {
    val meta = agents?.firstOrNull { it.id == "claude-code" }?.meta ?: return emptySet()
    val arr = runCatching {
        (kotlinx.serialization.json.Json.parseToJsonElement(meta) as? kotlinx.serialization.json.JsonObject)
            ?.get("features") as? kotlinx.serialization.json.JsonArray
    }.getOrNull() ?: return emptySet()
    return arr.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content }.toSet()
}
