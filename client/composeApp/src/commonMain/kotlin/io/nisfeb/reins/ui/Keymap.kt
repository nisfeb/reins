package io.nisfeb.reins.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.KeyEventType

/**
 * The global/navigation desktop actions a user can rebind. Contextual composer
 * keys (text size, Enter-to-send, history, allow/deny) are deliberately out of
 * scope and stay hardcoded in [SessionScreen]. Ctrl+1..9 focus-pane-N is a fixed
 * family, also not here.
 */
enum class KeyCommand(val label: String) {
    NewSession("New session"),
    NewProject("New project"),
    NewTab("New tab"),
    ClosePane("Close pane"),
    NextPane("Next pane"),
    PrevPane("Previous pane"),
    NextTab("Next tab"),
    PrevTab("Previous tab"),
    JumpWaiting("Jump to next waiting session"),
    FocusComposer("Focus composer"),
    OpenSearch("Open search"),
    StopTurn("Stop turn / interrupt"),
    ToggleSessions("Show / hide the session list"),
    SessionPicker("Switch session"),
    CommandPalette("Command palette"),
}

/**
 * A single keyboard chord: a [key] plus whichever of Ctrl, Shift and Alt are
 * held. The app treats Cmd as Ctrl (via [KeyEvent.isMetaPressed]), so [ctrl]
 * stands for "Ctrl or Cmd". [label] is the human form, e.g. "Ctrl+Shift+N".
 */
data class KeyChord(
    val key: Key,
    val ctrl: Boolean = false,
    val shift: Boolean = false,
    val alt: Boolean = false,
) {
    val label: String
        get() = buildList {
            if (ctrl) add("Ctrl")
            if (shift) add("Shift")
            if (alt) add("Alt")
            add(keyLabel(key))
        }.joinToString("+")

    /** Stable text form for prefs: "<ctrl><shift><alt>:<keyCode>", flags as 1/0. */
    fun serialize(): String =
        "${if (ctrl) 1 else 0}${if (shift) 1 else 0}${if (alt) 1 else 0}:${key.keyCode}"

    companion object {
        fun parse(s: String): KeyChord? {
            val parts = s.split(":")
            if (parts.size != 2 || parts[0].length != 3) return null
            val code = parts[1].toLongOrNull() ?: return null
            return KeyChord(
                key = Key(code),
                ctrl = parts[0][0] == '1',
                shift = parts[0][1] == '1',
                alt = parts[0][2] == '1',
            )
        }

        /** The chord an event represents (Ctrl==Cmd), or null if not a key-down. */
        fun of(ev: KeyEvent): KeyChord? {
            if (ev.type != KeyEventType.KeyDown) return null
            return KeyChord(
                key = ev.key,
                ctrl = ev.isCtrlPressed || ev.isMetaPressed,
                shift = ev.isShiftPressed,
                alt = ev.isAltPressed,
            )
        }
    }
}

/**
 * The editable binding of each [KeyCommand] to a [KeyChord]. Pure and
 * serializable: [defaults] seed it, [rebind]/[reset] produce new maps,
 * [serialize]/[parse] round-trip through a prefs string, [match] resolves an
 * incoming chord, and [conflicts]/[conflictWith] flag chords bound twice.
 */
data class Keymap(val bindings: Map<KeyCommand, KeyChord>) {

    fun chordFor(cmd: KeyCommand): KeyChord? = bindings[cmd]

    fun rebind(cmd: KeyCommand, chord: KeyChord): Keymap = copy(bindings = bindings + (cmd to chord))

    fun reset(cmd: KeyCommand): Keymap = copy(bindings = bindings + (cmd to DEFAULTS.getValue(cmd)))

    /** The command bound to [chord], or null. */
    fun match(chord: KeyChord): KeyCommand? = bindings.entries.firstOrNull { it.value == chord }?.key

    /** The command bound to this event's chord, or null (also null for key-ups). */
    fun match(ev: KeyEvent): KeyCommand? = KeyChord.of(ev)?.let(::match)

    /** Chords bound by more than one command, mapped to the clashing commands. */
    fun conflicts(): Map<KeyChord, Set<KeyCommand>> =
        bindings.entries.groupBy({ it.value }, { it.key })
            .filterValues { it.size > 1 }
            .mapValues { it.value.toSet() }

    /**
     * If binding [cmd] to [chord] would clash, the other command already on
     * that chord; null if the chord is free (or already [cmd]'s own).
     */
    fun conflictWith(cmd: KeyCommand, chord: KeyChord): KeyCommand? =
        bindings.entries.firstOrNull { it.value == chord && it.key != cmd }?.key

    /** Prefs form: one "command=chord" per line, over the default-seeded map. */
    fun serialize(): String = bindings.entries
        .sortedBy { it.key.ordinal }
        .joinToString("\n") { "${it.key.name}=${it.value.serialize()}" }

    companion object {
        private val DEFAULTS: Map<KeyCommand, KeyChord> = mapOf(
            KeyCommand.NewSession to KeyChord(Key.N, ctrl = true),
            KeyCommand.NewProject to KeyChord(Key.N, ctrl = true, shift = true),
            KeyCommand.NewTab to KeyChord(Key.T, ctrl = true),
            KeyCommand.ClosePane to KeyChord(Key.W, ctrl = true),
            KeyCommand.NextPane to KeyChord(Key.RightBracket, ctrl = true),
            KeyCommand.PrevPane to KeyChord(Key.LeftBracket, ctrl = true),
            KeyCommand.NextTab to KeyChord(Key.RightBracket, ctrl = true, shift = true),
            KeyCommand.PrevTab to KeyChord(Key.LeftBracket, ctrl = true, shift = true),
            KeyCommand.JumpWaiting to KeyChord(Key.J, ctrl = true),
            KeyCommand.FocusComposer to KeyChord(Key.L, ctrl = true),
            KeyCommand.OpenSearch to KeyChord(Key.F, ctrl = true),
            KeyCommand.StopTurn to KeyChord(Key.Period, ctrl = true),
            KeyCommand.ToggleSessions to KeyChord(Key.B, ctrl = true),
            KeyCommand.SessionPicker to KeyChord(Key.K, ctrl = true),
            KeyCommand.CommandPalette to KeyChord(Key.P, ctrl = true, shift = true),
        )

        fun defaults(): Keymap = Keymap(DEFAULTS)

        /** Parse a stored string, falling back to defaults for anything missing/unreadable. */
        fun parse(s: String?): Keymap {
            if (s.isNullOrBlank()) return defaults()
            val stored = s.lineSequence()
                .mapNotNull { line ->
                    val i = line.indexOf('=')
                    if (i <= 0) return@mapNotNull null
                    val cmd = runCatching { KeyCommand.valueOf(line.substring(0, i)) }.getOrNull() ?: return@mapNotNull null
                    val chord = KeyChord.parse(line.substring(i + 1)) ?: return@mapNotNull null
                    cmd to chord
                }
                .toMap()
            return Keymap(DEFAULTS + stored)
        }
    }
}

/** A readable name for the keys the keymap uses; falls back to a trimmed toString. */
private fun keyLabel(key: Key): String = when (key) {
    Key.RightBracket -> "]"
    Key.LeftBracket -> "["
    Key.Period -> "."
    Key.Comma -> ","
    Key.Slash -> "/"
    Key.Backslash -> "\\"
    Key.Semicolon -> ";"
    Key.Apostrophe -> "'"
    Key.Grave -> "`"
    Key.Minus -> "-"
    Key.Equals -> "="
    Key.Spacebar -> "Space"
    Key.Enter -> "Enter"
    Key.Tab -> "Tab"
    Key.Escape -> "Esc"
    Key.Zero -> "0"; Key.One -> "1"; Key.Two -> "2"; Key.Three -> "3"; Key.Four -> "4"
    Key.Five -> "5"; Key.Six -> "6"; Key.Seven -> "7"; Key.Eight -> "8"; Key.Nine -> "9"
    else -> {
        // Compose renders letters as "Key: A"; take the readable tail.
        val raw = key.toString()
        raw.substringAfterLast(": ").removeSuffix(")").ifBlank { raw }
    }
}
