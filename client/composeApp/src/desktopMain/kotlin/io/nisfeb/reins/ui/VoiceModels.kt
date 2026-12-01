package io.nisfeb.reins.ui

import java.io.File

/**
 * The speech models the desktop build carries (the same as Android's:
 * Kroko for dictation under stt/, Piper's hfc_male under tts/), inside the
 * app's jar. sherpa-onnx reads models from files, so each is copied out to
 * a cache directory on first use, and again only when its size changed.
 */
internal object VoiceModels {
    private val FILES = mapOf(
        "stt" to listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt"),
        "tts" to listOf("voice.onnx", "tokens.txt", "lexicon.txt"),
    )

    private fun resource(path: String) = VoiceModels::class.java.classLoader?.getResource(path)

    /** Whether this build carries [kind]'s model ("stt" or "tts"). */
    fun present(kind: String): Boolean = FILES[kind].orEmpty().all { resource("$kind/$it") != null }

    /** Where [kind]'s files are copied out to. */
    fun cacheDir(os: String = System.getProperty("os.name").orEmpty(), env: (String) -> String? = System::getenv): File {
        val home = System.getProperty("user.home").orEmpty()
        val o = os.lowercase()
        val base = when {
            o.contains("win") -> env("LOCALAPPDATA")?.let { File(it, "reins") } ?: File(home, "AppData/Local/reins")
            o.contains("mac") -> File(home, "Library/Caches/reins")
            else -> File(env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.cache", "reins")
        }
        return File(base, "voice")
    }

    private val lock = Any()

    /** [kind]'s directory with every file in place, copying out what is missing; null when it can't be. */
    fun dir(kind: String): File? = synchronized(lock) {
        val names = FILES[kind] ?: return null
        val dir = File(cacheDir(), kind)
        runCatching {
            dir.mkdirs()
            for (name in names) {
                val url = resource("$kind/$name") ?: return null
                val conn = url.openConnection()
                val size = conn.contentLengthLong
                val out = File(dir, name)
                if (out.exists() && size >= 0 && out.length() == size) { runCatching { conn.getInputStream().close() }; continue }
                val part = File(dir, "$name.part")
                conn.getInputStream().use { i -> part.outputStream().use { i.copyTo(it, 1 shl 16) } }
                if (!part.renameTo(out)) { out.delete(); check(part.renameTo(out)) { "couldn't write $out" } }
            }
            dir
        }.onFailure { HeadsetLog.problem("voice: couldn't unpack the $kind model: ${it.message ?: it}") }.getOrNull()
    }
}
