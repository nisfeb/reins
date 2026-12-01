// JDK 25 only: the desktop app's JVM flags (compact object headers) don't
// exist before it, so an older build JDK packages an app that cannot start.
check(JavaVersion.current() >= JavaVersion.VERSION_25) {
    "reins-client builds on JDK 25, not ${JavaVersion.current()}; set JAVA_HOME (e.g. ~/jdk-install/jdk-25)"
}

// Declares every plugin once, unapplied, so :composeApp and :androidApp
// share one classloader for AGP and Kotlin. Without it Gradle 9 loads
// them twice and AGP refuses to configure.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kover) apply false
}

// On-device speech recognition for Android dictation (sherpa-onnx and the
// Kroko English streaming model): Android phones without Google's speech
// services (GrapheneOS) have no recognizer for apps to use. The library
// and model are ~120 MB, so they are not in git: they are fetched once into
// third_party/speech, checked against these sums, and reused after.
val speechDir: File = layout.projectDirectory.dir("third_party/speech").asFile
val sherpaVersion = "2.0.3"
val sherpaAar = File(speechDir, "sherpa-onnx-$sherpaVersion.aar")
val speechModel = "sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06"

fun fetchChecked(url: String, sha256: String, dest: File) {
    fun sum(f: File) = java.security.MessageDigest.getInstance("SHA-256").let { md ->
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        md.digest().joinToString("") { "%02x".format(it) }
    }
    if (dest.exists() && sum(dest) == sha256) return
    dest.parentFile.mkdirs()
    logger.lifecycle("reins: fetching ${dest.name}")
    val part = File(dest.path + ".part")
    java.net.URI(url).toURL().openStream().use { i -> part.outputStream().use { i.copyTo(it) } }
    check(sum(part) == sha256) { "reins: ${dest.name} does not match its checksum; not using it" }
    part.renameTo(dest)
}

fetchChecked(
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar",
    "4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50", sherpaAar,
)
// the Kotlin API's classes, for :composeApp to compile against
val sherpaClasses = File(speechDir, "sherpa-onnx-$sherpaVersion-classes.jar")
if (!sherpaClasses.exists()) copy { from(zipTree(sherpaAar)) { include("classes.jar") }; into(speechDir); rename { sherpaClasses.name } }

val speechModelTar = File(speechDir, "$speechModel.tar.bz2")
fetchChecked(
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$speechModel.tar.bz2",
    "c8676e5ff9ac2a85296e53ee0fd4d5fb1db6770e7a7647166eeafe349ade6834", speechModelTar,
)
// the model as app assets, under stt/
val speechAssets = File(speechDir, "assets")
if (!File(speechAssets, "stt/encoder.onnx").exists()) copy {
    from(tarTree(resources.bzip2(speechModelTar))) {
        include("$speechModel/encoder.onnx", "$speechModel/decoder.onnx", "$speechModel/joiner.onnx", "$speechModel/tokens.txt")
        eachFile { path = "stt/$name" }
        includeEmptyDirs = false
    }
    into(speechAssets)
}

// Reins's own voice, for phones with no text-to-speech engine (GrapheneOS):
// Piper's hfc_male (medium) with sherpa-onnx's English pronunciation
// dictionary, as assets under tts/. The voice's dataset is CC BY-NC-SA 4.0.
val voiceModel = "vits-piper-en_US-hfc_male-medium"
val voiceTar = File(speechDir, "$voiceModel.tar.bz2")
fetchChecked(
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$voiceModel.tar.bz2",
    "76388f84acfca8ba5c0ed1636a26ada14c598abd52e76f110d4756fe326fc5f2", voiceTar,
)
val voiceLexicon = File(speechDir, "lexicon-en-us.txt")
fetchChecked(
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/lexicon-en-us.txt",
    "8b67ae549a465eee78f92ecb74644ad90c3c58ce65f19c68baf85878a10ef73a", voiceLexicon,
)
if (!File(speechAssets, "tts/lexicon.txt").exists()) {
    copy {
        from(tarTree(resources.bzip2(voiceTar))) {
            include("$voiceModel/en_US-hfc_male-medium.onnx", "$voiceModel/tokens.txt", "$voiceModel/MODEL_CARD")
            eachFile { path = "tts/" + (if (name.endsWith(".onnx")) "voice.onnx" else name) }
            includeEmptyDirs = false
        }
        into(speechAssets)
    }
    // the dictionary lacks two everyday words; without them they are skipped
    File(speechAssets, "tts/lexicon.txt").writeText(
        voiceLexicon.readText().trimEnd() + "\nor || ˈ ɔː ɹ\nher || hˈ ɜː\n",
    )
}

extra["sherpaAar"] = sherpaAar
extra["sherpaClasses"] = sherpaClasses
extra["speechAssets"] = speechAssets
