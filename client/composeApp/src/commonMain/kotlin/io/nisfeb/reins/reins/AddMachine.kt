package io.nisfeb.reins.reins

/*
 * Add machine: the command the Machines screen shows for scripts/add-machine.sh,
 * and which machines appeared since its dialog opened. Pure, so it is tested
 * without a screen.
 */

const val ADD_MACHINE_SCRIPT = "scripts/add-machine.sh"
const val ADD_MACHINE_TARGET_HINT = "user@host"
const val ADD_MACHINE_NAME_HINT = "NAME"

/** Names the fleet registry keeps for itself. */
private val RESERVED_MACHINE_NAMES = setOf("all", "fus", "controller")

private fun hasSpaceOrControl(s: String) = s.any { it.isWhitespace() || it.code < 32 || it.code == 127 }

/**
 * What is wrong with an ssh target as the script takes it (user@host or a host
 * alias: no whitespace, no leading dash), or null when it is fine. An empty
 * target is an error too: the command cannot run without one.
 */
fun addMachineTargetError(target: String): String? {
    val t = target.trim()
    return when {
        t.isEmpty() -> "Type the ssh target, such as user@host"
        t.startsWith("-") -> "The ssh target cannot start with a dash"
        hasSpaceOrControl(t) -> "The ssh target cannot hold spaces"
        t == "local" -> "The main machine is already in the fleet"
        else -> null
    }
}

/**
 * What is wrong with a machine name (lowercase letters, digits and dashes,
 * starting with a letter; not a reserved word), or null. An empty name is
 * fine: the script then names the machine after its host.
 */
fun addMachineNameError(name: String): String? {
    val n = name.trim()
    return when {
        n.isEmpty() -> null
        !Regex("[a-z][a-z0-9-]*").matches(n) -> "A name is lowercase letters, digits and dashes, starting with a letter"
        n in RESERVED_MACHINE_NAMES -> "The name $n is reserved"
        else -> null
    }
}

/** What is wrong with an ssh port (1 to 65535), or null. Empty means the default, 22. */
fun addMachinePortError(port: String): String? {
    val p = port.trim()
    if (p.isEmpty()) return null
    val n = if (p.all { it in '0'..'9' } && p.length <= 5) p.toInt() else return "The port is a number from 1 to 65535"
    return if (n in 1..65535) null else "The port is a number from 1 to 65535"
}

/** The first thing wrong with the three fields, or null when the command may be copied. */
fun addMachineError(target: String, name: String, port: String): String? =
    addMachineTargetError(target) ?: addMachineNameError(name) ?: addMachinePortError(port)

/**
 * [s] as one word of a POSIX shell command line: as it is when every
 * character is plainly safe, else in single quotes with each single quote
 * written as `'\''`.
 */
fun shellQuote(s: String): String =
    if (s.isNotEmpty() && s.all { it.isLetterOrDigit() && it.code < 128 || it in "@%+=:,./_-" }) s
    else "'" + s.replace("'", "'\\''") + "'"

/**
 * The command to run on the main machine: `scripts/add-machine.sh TARGET
 * [--name NAME] [--port N]`. An empty target shows `user@host`; an empty name
 * leaves `--name` out; the port is given only when it is not 22. A value that
 * starts with a dash would be read as an option whatever its quoting, so its
 * placeholder is shown in its place (the field's error says why), and a port
 * that is not a port is left out.
 */
fun addMachineCommand(target: String, name: String, port: String = ""): String {
    val t = target.trim()
    val n = name.trim()
    val p = port.trim()
    return buildString {
        append(ADD_MACHINE_SCRIPT).append(' ')
        append(if (t.isEmpty() || t.startsWith("-")) ADD_MACHINE_TARGET_HINT else shellQuote(t))
        if (n.isNotEmpty()) append(" --name ").append(if (n.startsWith("-")) ADD_MACHINE_NAME_HINT else shellQuote(n))
        if (p.isNotEmpty() && addMachinePortError(p) == null && p.toInt() != 22) append(" --port ").append(p.toInt())
    }
}

/** How far a machine that just appeared has come. */
enum class NewMachineState { Offline, WaitingForHarness, Unhealthy, Healthy }

/** A machine that appeared since the dialog opened, and what to say of it. */
data class NewMachine(val ship: String, val state: NewMachineState, val label: String)

/**
 * The devices of [now] whose ships are not in [before] (the ships listed when
 * the dialog opened), in [now]'s order, each once, with where it stands: not
 * answering yet, its harness not reporting yet, unhealthy with the reasons the
 * Machines list gives, or healthy. [nowS] is unix seconds.
 */
fun newMachinesSince(before: Set<String>, now: List<Device>, nowS: Long): List<NewMachine> =
    now.filter { it.ship !in before }.distinctBy { it.ship }.map { d ->
        val status = healthStatus(d.online, d.harness, d.health, nowS)
        when {
            !d.online -> NewMachine(d.ship, NewMachineState.Offline, "not answering yet")
            d.harness != "up" || d.health == null ->
                NewMachine(d.ship, NewMachineState.WaitingForHarness, "waiting for its harness")
            status.level == HealthLevel.Green -> NewMachine(d.ship, NewMachineState.Healthy, "healthy")
            else -> NewMachine(d.ship, NewMachineState.Unhealthy, status.reasons.joinToString(" · ").ifEmpty { "not healthy" })
        }
    }
