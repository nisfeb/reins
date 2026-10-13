package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** A machine's Claude cost caps and today's spend, from its claude-code agent's meta; null caps are unset. */
data class ClaudeCaps(
    val perDayUsd: Double?, val perSessionUsd: Double?, val perDayTokens: Double?, val perSessionTokens: Double?,
    val todayUsd: Double, val todayTokens: Double, val day: String,
)

/** The caps in a machine's agents, `{"caps":{...}}` on claude-code's meta; null when it has none. */
fun claudeCaps(agents: List<AgentDesc>?): ClaudeCaps? {
    val meta = agents?.firstOrNull { it.id == "claude-code" }?.meta ?: return null
    val c = runCatching { (Json.parseToJsonElement(meta) as? JsonObject)?.get("caps") as? JsonObject }.getOrNull() ?: return null
    fun num(k: String) = (c[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
    return ClaudeCaps(num("perDayUsd"), num("perSessionUsd"), num("perDayTokens"), num("perSessionTokens"),
        num("todayUsd") ?: 0.0, num("todayTokens") ?: 0.0, c["day"].asStr() ?: "")
}

private fun dollars(x: Double): String {
    val cents = Math.round(x * 100)
    return "$" + (cents / 100) + "." + (cents % 100).toString().padStart(2, '0')
}

private fun k(x: Double): String {
    val t = Math.round(x / 100.0)   // tenths of a thousand
    return "${t / 10}.${t % 10}k"
}

/** "$1.23 of $5.00 today" (or tokens when only a token cap is set); null without a daily cap. */
fun capsLine(c: ClaudeCaps?): String? = when {
    c == null -> null
    c.perDayUsd != null -> "${dollars(c.todayUsd)} of ${dollars(c.perDayUsd)} today"
    c.perDayTokens != null -> "${k(c.todayTokens)} of ${k(c.perDayTokens)} tokens today"
    else -> null
}
