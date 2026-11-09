package io.nisfeb.reins.ui

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The desktop's own file dialogs on Linux, through kdialog or zenity. AWT's
 * FileDialog there is not the native one: without a GTK peer it is the old
 * X toolkit's, with no thumbnails, bookmarks or portal, and it blocks the
 * thread that shows it. Elsewhere (and with neither tool installed) AWT's
 * dialog is the native one, or the only one, and callers fall back to it.
 */
enum class DialogTool { PORTAL, KDIALOG, ZENITY }

/**
 * The tools to try, in order: the desktop portal first (the dialog every
 * sandboxed app gets, the desktop's own whatever the toolkit), then the
 * desktop's own command, then the other. Empty off Linux. One that turns out
 * not to work (no python or portal, a kdialog that cannot start) is passed
 * over for the next: see [pickWith].
 */
fun dialogTools(
    os: String = System.getProperty("os.name").orEmpty(),
    desktop: String = System.getenv("XDG_CURRENT_DESKTOP").orEmpty(),
    has: (String) -> Boolean = ::onPath,
): List<DialogTool> {
    if (!os.lowercase().contains("linux")) return emptyList()
    val kde = desktop.uppercase().split(':').any { it == "KDE" || it == "LXQT" }
    val own = if (kde) listOf(DialogTool.KDIALOG, DialogTool.ZENITY) else listOf(DialogTool.ZENITY, DialogTool.KDIALOG)
    return (listOf(DialogTool.PORTAL) + own).filter {
        has(when (it) { DialogTool.PORTAL -> "python3"; DialogTool.KDIALOG -> "kdialog"; DialogTool.ZENITY -> "zenity" })
    }
}

private fun onPath(name: String): Boolean =
    System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).any { it.isNotEmpty() && File(it, name).canExecute() }

// the portal has no command of its own: a short script speaks D-Bus to it
private val portalScript: String by lazy {
    object {}.javaClass.getResourceAsStream("/portal-dialog.py")?.bufferedReader()?.readText().orEmpty()
}

/** The command that asks for files to open: several, of [exts] (lower case, no dot), starting in [dir]. */
fun openCommand(tool: DialogTool, title: String, exts: Collection<String>, dir: String): List<String> {
    val globs = exts.flatMap { listOf("*.$it", "*.${it.uppercase()}") }.joinToString(" ")
    return when (tool) {
        DialogTool.PORTAL -> listOf("python3", "-c", portalScript, "open", title, dir) + exts
        DialogTool.KDIALOG -> listOf("kdialog", "--title", title, "--multiple", "--separate-output",
            "--getopenfilename", dir, "Images ($globs)")
        DialogTool.ZENITY -> listOf("zenity", "--file-selection", "--multiple", "--separator=\n", "--title=$title",
            "--filename=${dir.trimEnd('/')}/", "--file-filter=Images | $globs")
    }
}

/** The command that asks where to save, offering [path]. */
fun saveCommand(tool: DialogTool, title: String, path: String): List<String> = when (tool) {
    DialogTool.PORTAL -> listOf("python3", "-c", portalScript, "save", title, path)
    DialogTool.KDIALOG -> listOf("kdialog", "--title", title, "--getsavefilename", path)
    DialogTool.ZENITY -> listOf("zenity", "--file-selection", "--save", "--confirm-overwrite", "--title=$title", "--filename=$path")
}

/**
 * What a dialog's exit says: 0 with paths is a pick, 0 or 1 without is a
 * cancel (an empty list), and anything else is a tool that did not work
 * (null), so the next is tried: the portal script's 3 for no portal, a
 * kdialog that could not load its libraries, a command gone missing.
 */
fun pickedPaths(exit: Int, out: String): List<String>? = when (exit) {
    0 -> out.split('\n').map { it.trimEnd('\r') }.filter { it.isNotBlank() }
    1 -> emptyList()
    else -> null
}

/** Run one dialog command: what was picked, empty for a cancel, null when the tool did not work. Blocks: never on the UI thread. */
fun runDialog(command: List<String>): List<String>? = runCatching {
    val p = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    val out = p.inputStream.bufferedReader().readText()
    // a dialog left open an hour is given up on, as a cancel
    if (!p.waitFor(1, TimeUnit.HOURS)) { p.destroyForcibly(); return emptyList() }
    pickedPaths(p.exitValue(), out)
}.getOrNull()

/**
 * Ask with each of [tools] in turn until one works: its answer (empty for a
 * cancel), or null when none did and the caller falls back to AWT's dialog.
 */
fun pickWith(tools: List<DialogTool>, command: (DialogTool) -> List<String>, run: (List<String>) -> List<String>? = ::runDialog): List<String>? {
    for (t in tools) run(command(t))?.let { return it }
    return null
}
