package io.nisfeb.reins.ui

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Audio returned by a remote OpenAI-compatible TTS endpoint. */
internal class RemoteAudio(val samples: FloatArray, val sampleRate: Int)

/** Default Kokoro voice when a remote voice server is set. */
const val DEFAULT_REMOTE_VOICE = "am_michael"

/** Example URL shown in Voice settings (Tailscale CGNAT placeholder). */
const val REMOTE_VOICE_EXAMPLE = "http://100.64.0.1:10205"

/** Voices offered for a remote Kokoro-compatible speech server. */
val REMOTE_VOICE_OPTIONS = listOf(
    "am_michael" to "Michael (US male)",
    "af_heart" to "Heart (US female)",
    "af_bella" to "Bella (US female)",
    "am_adam" to "Adam (US male)",
    "bf_emma" to "Emma (UK female)",
)

/**
 * OpenAI-compatible remote speech client (`/v1/audio/speech` for TTS and
 * `/v1/audio/transcriptions` for STT). Used when the user configures a
 * remote voice server (e.g. a local GPU machine over Tailscale), falling
 * back cleanly to on-device sherpa-onnx whenever the server is unreachable.
 */
internal object RemoteVoiceApi {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val WAV_MEDIA = "audio/wav".toMediaType()
    private val json = Json { ignoreUnknownKeys = true }

    private const val COOLDOWN_MS = 30_000L
    private const val DEFAULT_STT_PROMPT =
        "Reins, Urbit, Hoon, Talon, Orrery, Lattice, Grubbery, Claude, Codex, Antigravity, Hermes."

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    @Volatile private var downUrl: String = ""
    @Volatile private var downUntil: Long = 0L

    /** Reset offline cooldown (e.g. after the user edits the server URL). */
    fun resetCooldown() {
        downUrl = ""
        downUntil = 0L
    }

    /** Trim and normalize a configured base URL, or null when blank. */
    fun normalizeBaseUrl(raw: String): String? {
        val t = raw.trim().trimEnd('/')
        if (t.isEmpty()) return null
        val withScheme = if (t.startsWith("http://") || t.startsWith("https://")) t else "http://$t"
        val schemeEnd = withScheme.indexOf("://") + 3
        return if (withScheme.endsWith("/v1") && withScheme.length - 3 > schemeEnd) {
            withScheme.dropLast(3).trimEnd('/')
        } else {
            withScheme
        }
    }

    private fun isCoolingDown(base: String): Boolean =
        base == downUrl && System.currentTimeMillis() < downUntil

    private fun noteFailure(base: String, tag: String, detail: String) {
        downUrl = base
        downUntil = System.currentTimeMillis() + COOLDOWN_MS
        HeadsetLog.problem("$tag: remote unavailable ($detail), using built-in")
    }

    /** Synthesize [text] via `POST <baseUrl>/v1/audio/speech`; null on failure or offline cooldown. */
    fun synthesize(
        rawBaseUrl: String,
        text: String,
        voice: String = DEFAULT_REMOTE_VOICE,
        speed: Float = 1.0f,
    ): RemoteAudio? {
        val base = normalizeBaseUrl(rawBaseUrl) ?: return null
        if (text.isBlank() || isCoolingDown(base)) return null
        val bodyStr = buildJsonObject {
            put("model", "kokoro")
            put("input", text)
            put("voice", voice.ifBlank { DEFAULT_REMOTE_VOICE })
            put("speed", speed.coerceIn(0.5f, 2.0f).toDouble())
            put("response_format", "wav")
        }.toString()
        return try {
            val req = Request.Builder()
                .url("$base/v1/audio/speech")
                .post(bodyStr.toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    noteFailure(base, "voice", "HTTP ${resp.code}")
                    return null
                }
                val bytes = resp.body?.bytes() ?: return null
                parsePcm16Wav(bytes).also {
                    if (it == null) noteFailure(base, "voice", "bad WAV response")
                    else { downUrl = ""; downUntil = 0L }
                }
            }
        } catch (e: Exception) {
            noteFailure(base, "voice", e.message ?: e::class.simpleName.orEmpty())
            null
        }
    }

    /** Transcribe 16-bit mono float [samples] via `POST <baseUrl>/v1/audio/transcriptions`; null on failure. */
    fun transcribe(
        rawBaseUrl: String,
        samples: FloatArray,
        sampleRate: Int = 16000,
        prompt: String = DEFAULT_STT_PROMPT,
    ): String? {
        val base = normalizeBaseUrl(rawBaseUrl) ?: return null
        if (samples.size < sampleRate / 5 || isCoolingDown(base)) return null
        val wav = encodePcm16Wav(samples, sampleRate)
        return try {
            val reqBuilder = Request.Builder()
                .url("$base/v1/audio/transcriptions")
                .post(wav.toRequestBody(WAV_MEDIA))
            if (prompt.isNotBlank()) reqBuilder.header("X-Initial-Prompt", prompt)
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    noteFailure(base, "mic", "HTTP ${resp.code}")
                    return null
                }
                val body = resp.body?.string().orEmpty()
                val text = runCatching {
                    json.parseToJsonElement(body).jsonObject["text"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()?.trim()
                if (text == null) {
                    noteFailure(base, "mic", "bad JSON response")
                    null
                } else {
                    downUrl = ""
                    downUntil = 0L
                    text
                }
            }
        } catch (e: Exception) {
            noteFailure(base, "mic", e.message ?: e::class.simpleName.orEmpty())
            null
        }
    }

    /** Encode mono float samples (-1..1) as a 16-bit little-endian PCM RIFF WAV. */
    internal fun encodePcm16Wav(samples: FloatArray, sampleRate: Int): ByteArray {
        val dataSize = samples.size * 2
        val out = ByteArrayOutputStream(44 + dataSize)
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
        hdr.putInt(36 + dataSize)
        hdr.put("WAVE".toByteArray(Charsets.US_ASCII))
        hdr.put("fmt ".toByteArray(Charsets.US_ASCII))
        hdr.putInt(16)                // PCM fmt chunk size
        hdr.putShort(1)               // PCM format
        hdr.putShort(1)               // mono
        hdr.putInt(sampleRate)
        hdr.putInt(sampleRate * 2)    // byte rate
        hdr.putShort(2)               // block align
        hdr.putShort(16)              // bits per sample
        hdr.put("data".toByteArray(Charsets.US_ASCII))
        hdr.putInt(dataSize)
        out.write(hdr.array())
        val pcm = ByteArray(dataSize)
        for (i in samples.indices) {
            val v = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            pcm[2 * i] = v.toByte()
            pcm[2 * i + 1] = (v shr 8).toByte()
        }
        out.write(pcm)
        return out.toByteArray()
    }

    /** Parse a 16-bit PCM RIFF WAV into mono float samples + sample rate (handles extra RIFF chunks). */
    internal fun parsePcm16Wav(bytes: ByteArray): RemoteAudio? {
        if (bytes.size < 44) return null
        if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte() ||
            bytes[8] != 'W'.code.toByte() || bytes[9] != 'A'.code.toByte() ||
            bytes[10] != 'V'.code.toByte() || bytes[11] != 'E'.code.toByte()
        ) return null

        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var channels = 1
        var sampleRate = 24000
        var bitsPerSample = 16
        var dataStart = -1
        var dataLen = 0

        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = bb.getInt(pos + 4)
            val chunkStart = pos + 8
            if (size < 0 || chunkStart > bytes.size) break
            val safeSize = minOf(size, bytes.size - chunkStart)
            when (id) {
                "fmt " -> if (safeSize >= 16) {
                    val audioFmt = bb.getShort(chunkStart).toInt() and 0xffff
                    if (audioFmt != 1) return null
                    channels = bb.getShort(chunkStart + 2).toInt() and 0xffff
                    sampleRate = bb.getInt(chunkStart + 4)
                    bitsPerSample = bb.getShort(chunkStart + 14).toInt() and 0xffff
                }
                "data" -> {
                    dataStart = chunkStart
                    dataLen = safeSize
                    break
                }
            }
            pos = chunkStart + safeSize + (safeSize and 1)
        }

        if (dataStart < 0 || bitsPerSample != 16 || channels < 1 || sampleRate <= 0) return null
        val frameBytes = channels * 2
        val frames = dataLen / frameBytes
        if (frames <= 0) return null
        val out = FloatArray(frames)
        for (i in 0 until frames) {
            val base = dataStart + i * frameBytes
            if (channels == 1) {
                val lo = bytes[base].toInt() and 0xff
                val hi = bytes[base + 1].toInt()
                out[i] = ((hi shl 8) or lo) / 32768f
            } else {
                var sum = 0f
                for (c in 0 until channels) {
                    val o = base + c * 2
                    val lo = bytes[o].toInt() and 0xff
                    val hi = bytes[o + 1].toInt()
                    sum += ((hi shl 8) or lo) / 32768f
                }
                out[i] = sum / channels
            }
        }
        return RemoteAudio(out, sampleRate)
    }
}
