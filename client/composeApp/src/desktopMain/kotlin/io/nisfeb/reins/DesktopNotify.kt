package io.nisfeb.reins

/** [s] as a GVariant text string literal, for gdbus arguments. */
fun gvariantString(s: String): String =
    "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'"

/** The gdbus call that shows [title] and [body] through the freedesktop notification service. */
fun freedesktopNotifyCommand(title: String, body: String): List<String> = listOf(
    "gdbus", "call", "--session",
    "--dest", "org.freedesktop.Notifications",
    "--object-path", "/org/freedesktop/Notifications",
    "--method", "org.freedesktop.Notifications.Notify",
    "reins", "0", "''", gvariantString(title), gvariantString(body), "[]", "{}", "8000",
)

val isLinux: Boolean = System.getProperty("os.name").orEmpty().lowercase().startsWith("linux")

/**
 * Show a notification through the desktop's own notifier. On Linux, AWT's
 * tray falls back to Java's own balloon, so it is never used there: no
 * notifier means no popup.
 */
fun nativeNotify(title: String, body: String) {
    try {
        ProcessBuilder(freedesktopNotifyCommand(title, body))
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    } catch (_: Exception) {
        // ponytail: no gdbus or no notification service, so no popup
    }
}
