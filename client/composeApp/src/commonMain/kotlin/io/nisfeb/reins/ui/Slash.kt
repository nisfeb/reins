package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.PERMISSION_MODES

/** The composer's slash commands, in menu order. */
enum class Slash(val command: String, val help: String) {
    Model("/model", "switch model"),
    Mode("/mode", "permission mode"),
    Clear("/clear", "new session, same project"),
    Compact("/compact", "summarize the conversation"),
}

/**
 * The commands a session offers. Model, mode and compact need Claude Code
 * (the agent that reports a permission mode); clear needs a known start.
 */
fun slashCommands(claude: Boolean, canClear: Boolean): List<Slash> = Slash.entries.filter {
    when (it) {
        Slash.Model, Slash.Mode, Slash.Compact -> claude
        Slash.Clear -> canClear
    }
}

/** The menu for what is typed: open while a lone first word starting "/" is typed. */
fun slashMenu(text: String, available: List<Slash>): List<Slash> {
    val t = text.trimStart()
    if (!t.startsWith("/") || t.any { it.isWhitespace() }) return emptyList()
    return available.filter { it.command.startsWith(t) }
}

sealed interface SlashAction {
    data object PickModel : SlashAction
    data object PickMode : SlashAction
    data class SetMode(val mode: String) : SlashAction
    data object Clear : SlashAction
}

/**
 * What a submitted line asks the client to do itself, or null to send it
 * as a turn: "/model <alias>" goes to the harness, which switches the
 * model, and "/compact" goes to Claude Code as its own command.
 */
fun parseSlash(text: String): SlashAction? {
    val words = text.trim().split(Regex("\\s+"))
    return when (words.first()) {
        "/model" -> if (words.size == 1) SlashAction.PickModel else null
        "/mode" -> words.getOrNull(1)?.takeIf { w -> PERMISSION_MODES.any { it.first == w } }
            ?.let { SlashAction.SetMode(it) } ?: SlashAction.PickMode
        "/clear" -> if (words.size == 1) SlashAction.Clear else null
        else -> null
    }
}
