package io.nisfeb.reins.reins

/** This client's version; kept equal to gradle.properties' reins.versionName (a test checks). */
const val CLIENT_VERSION = "0.2.29"

/** The desk protocol this client speaks: desk/lib/reins.hoon's ++protocol (a test checks). */
const val CLIENT_PROTOCOL = 11L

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

/** Whether [ship]'s harness can update itself: it reports a version (v0.2.0 on). */
fun canUpdateHarness(ship: String, our: String, info: DeviceInfo?): Boolean = when {
    info == null -> false
    ship == our -> info.selfHarness != null
    else -> info.devices.firstOrNull { it.ship == ship }?.harnessVersion != null
}
