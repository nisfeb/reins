package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.PERMISSION_MODES
import io.nisfeb.reins.reins.SessionCommand
import io.nisfeb.reins.reins.SessionEvent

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

/**
 * One line of the slash menu: the [command] with its slash, what it does,
 * and [own] when it is one of ours (run here) rather than the session's
 * (put in the composer to send).
 */
data class SlashItem(val command: String, val help: String, val own: Slash? = null)

/** Our commands first, then the session's, less any that repeat ours. */
fun slashItems(own: List<Slash>, session: List<SessionCommand>): List<SlashItem> {
    val ours = own.map { SlashItem(it.command, it.help, it) }
    val taken = Slash.entries.map { it.command }.toSet()
    return ours + session.map { SlashItem("/${it.name}", it.description) }.filter { it.command !in taken }
}

/**
 * The session's commands from its log: the newest commands block, each
 * with the latest description any block gave it.
 */
fun sessionCommands(log: List<Pair<Long, SessionEvent>>): List<SessionCommand> {
    val blocks = log.mapNotNull { ((it.second as? SessionEvent.Output)?.content as? OutputContent.Commands)?.commands }
    val latest = blocks.lastOrNull() ?: return emptyList()
    val described = blocks.flatten().filter { it.description.isNotBlank() }.associate { it.name to it.description }
    return latest.map { c -> c.copy(description = c.description.ifBlank { described[c.name] ?: "" }) }
}

/**
 * The menu for what is typed: open while a lone first word starting "/" is
 * typed, matched fuzzily on the name (or a part of it after ':' or '-'),
 * ours before the session's.
 */
fun slashMenu(text: String, available: List<SlashItem>): List<SlashItem> {
    val t = text.trimStart()
    if (!t.startsWith("/") || t.any { it.isWhitespace() }) return emptyList()
    val q = t.drop(1)
    fun match(items: List<SlashItem>) = fuzzyFilterBy(items, q) { item ->
        val name = item.command.drop(1)
        listOf(name) + name.split(':', '-').drop(1)
    }
    val (ours, theirs) = available.partition { it.own != null }
    return match(ours) + match(theirs)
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
