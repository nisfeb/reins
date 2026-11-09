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
enum class DialogTool { KDIALOG, ZENITY }

/** Which tool to use: the desktop's own first, then whichever is installed; null for none (or not Linux). */
fun dialogTool(
    os: String = System.getProperty("os.name").orEmpty(),
    desktop: String = System.getenv("XDG_CURRENT_DESKTOP").orEmpty(),
    has: (String) -> Boolean = ::onPath,
): DialogTool? {
    if (!os.lowercase().contains("linux")) return null
    val kde = desktop.uppercase().split(':').any { it == "KDE" || it == "LXQT" }
    val order = if (kde) listOf(DialogTool.KDIALOG, DialogTool.ZENITY) else listOf(DialogTool.ZENITY, DialogTool.KDIALOG)
    return order.firstOrNull { has(if (it == DialogTool.KDIALOG) "kdialog" else "zenity") }
}

private fun onPath(name: String): Boolean =
    System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).any { it.isNotEmpty() && File(it, name).canExecute() }

/** The command that asks for files to open: several, of [exts] (lower case, no dot), starting in [dir]. */
fun openCommand(tool: DialogTool, title: String, exts: Collection<String>, dir: String): List<String> {
    val globs = exts.flatMap { listOf("*.$it", "*.${it.uppercase()}") }.joinToString(" ")
    return when (tool) {
        DialogTool.KDIALOG -> listOf("kdialog", "--title", title, "--multiple", "--separate-output",
            "--getopenfilename", dir, "Images ($globs)")
        DialogTool.ZENITY -> listOf("zenity", "--file-selection", "--multiple", "--separator=\n", "--title=$title",
            "--filename=${dir.trimEnd('/')}/", "--file-filter=Images | $globs")
    }
}

/** The command that asks where to save, offering [path]. */
fun saveCommand(tool: DialogTool, title: String, path: String): List<String> = when (tool) {
    DialogTool.KDIALOG -> listOf("kdialog", "--title", title, "--getsavefilename", path)
    DialogTool.ZENITY -> listOf("zenity", "--file-selection", "--save", "--confirm-overwrite", "--title=$title", "--filename=$path")
}

/** The paths a dialog printed, one a line; a cancel (nothing printed, or a failure) is none. */
fun pickedPaths(exit: Int, out: String): List<String> =
    if (exit != 0) emptyList() else out.split('\n').map { it.trimEnd('\r') }.filter { it.isNotBlank() }

/**
 * Run a dialog command and return what was picked. Blocks until the dialog
 * closes, so never on the UI thread. A dialog left open an hour is given up on.
 */
fun runDialog(command: List<String>): List<String> = runCatching {
    val p = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    val out = p.inputStream.bufferedReader().readText()
    if (!p.waitFor(1, TimeUnit.HOURS)) { p.destroyForcibly(); return emptyList() }
    pickedPaths(p.exitValue(), out)
}.getOrDefault(emptyList())
