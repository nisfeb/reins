package io.nisfeb.reins.urbit

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/** Desktop [Prefs] in prefs.properties under the reins config dir. */
class FilePrefs(dir: File = FileSessionStore.defaultDir()) : Prefs {
    private val file = File(dir, "prefs.properties")

    private fun load(): Properties = Properties().also { p ->
        runCatching { file.inputStream().use { p.load(it) } }
    }

    override fun get(key: String): String? = load().getProperty(key)

    override fun put(key: String, value: String) {
        runCatching {
            file.parentFile?.mkdirs()
            val p = load()
            p.setProperty(key, value)
            // write a temp file and rename it over, so a crash mid-write
            // never leaves a truncated prefs file
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.outputStream().use { p.store(it, null) }
            Files.move(tmp.toPath(), file.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }
}
