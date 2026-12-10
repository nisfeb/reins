package io.nisfeb.reins.reins

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Who may do what on a machine (protocol 21). Owners can log in an account,
 * add a connection, change the harness settings, force an update and
 * change the owners. Members only run sessions. The machine's own ship is
 * always an owner and cannot be removed.
 */
data class Ownership(val owners: List<String>, val members: List<String>)

/** `{"owners":[~ship…],"members":[~ship…]}`; null when missing, null or malformed. */
fun parseOwnership(el: JsonElement?): Ownership? {
    val o = el as? JsonObject ?: return null
    fun ships(x: JsonElement?) = (x as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val owners = ships(o["owners"]) ?: return null
    return Ownership(owners, ships(o["members"]).orEmpty())
}

/** Why a member cannot do an owner-only thing, shown beside the disabled control. */
const val OWNER_ONLY_REASON = "Only an owner of this machine can do this."

/**
 * Whether [ours] owns [machine]. Our own machine is ours. A machine that has
 * not reported its owners, or runs an older desk with no owners, is treated
 * as ours to act on, as it was before, and it refuses what it must.
 */
fun weOwn(ours: String, machine: String, ownership: Ownership?): Boolean =
    machine == ours || ownership == null || ours in ownership.owners

/** The reason [ours] cannot do an owner-only thing on [machine], or null when it can. */
fun ownerOnlyReason(ours: String, machine: String, ownership: Ownership?): String? =
    if (weOwn(ours, machine, ownership)) null else OWNER_ONLY_REASON

/** What [DeviceInfo] knows of [machine]'s ownership. */
fun DeviceInfo.ownershipOf(ours: String, machine: String): Ownership? =
    if (machine == ours) selfOwners else devices.firstOrNull { it.ship == machine }?.owners

/** The owner-only reason for [machine] from what the fleet reports; null when we own it. */
fun DeviceInfo?.ownerReasonFor(ours: String, machine: String): String? =
    ownerOnlyReason(ours, machine, this?.ownershipOf(ours, machine))

/** "Owners ~a, ~b" or "Members ~c"; null for an empty list. */
fun ownersLine(label: String, ships: List<String>): String? =
    if (ships.isEmpty()) null else "$label ${ships.joinToString(", ")}"

/** The owners [ours] may remove from [machine]: never the machine's own ship. */
fun removableOwners(machine: String, ownership: Ownership?): List<String> =
    ownership?.owners.orEmpty().filter { it != machine }

/** Whether [text] can be added as an owner: a ship name, and not one already an owner. */
fun canAddOwner(text: String, ownership: Ownership?): Boolean {
    val t = text.trim()
    return t.startsWith("~") && t.length > 1 && t.drop(1).all { it.isLetterOrDigit() || it == '-' } && t !in ownership?.owners.orEmpty()
}
