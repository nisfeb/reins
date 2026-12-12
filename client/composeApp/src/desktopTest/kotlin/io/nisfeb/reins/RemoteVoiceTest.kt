package io.nisfeb.reins

import io.nisfeb.reins.ui.DEFAULT_REMOTE_VOICE
import io.nisfeb.reins.ui.RemoteVoiceApi
import io.nisfeb.reins.ui.VoiceSettings
import io.nisfeb.reins.urbit.Prefs
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer

class RemoteVoiceTest {
    private lateinit var server: MockWebServer

    @BeforeTest
    fun setUp() {
        RemoteVoiceApi.resetCooldown()
        server = MockWebServer()
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
        RemoteVoiceApi.resetCooldown()
    }

    @Test
    fun wavEncodeAndParseRoundTrip() {
        val input = FloatArray(1600) { i -> kotlin.math.sin(i * 0.1).toFloat() * 0.5f }
        val wav = RemoteVoiceApi.encodePcm16Wav(input, 24000)
        val parsed = RemoteVoiceApi.parsePcm16Wav(wav)
        assertNotNull(parsed)
        assertEquals(24000, parsed.sampleRate)
        assertEquals(input.size, parsed.samples.size)
        for (i in input.indices) {
            assertTrue(abs(input[i] - parsed.samples[i]) < 0.001f, "sample $i mismatch")
        }
    }

    @Test
    fun synthesizeCallsOpenAiSpeechEndpointAndDecodesWav() {
        val wav = RemoteVoiceApi.encodePcm16Wav(FloatArray(4800) { 0.25f }, 24000)
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/wav").setBody(Buffer().write(wav)))

        val base = server.url("").toString().trimEnd('/')
        val out = RemoteVoiceApi.synthesize(base, "Hello from Reins.", voice = "af_heart", speed = 1.15f)
        assertNotNull(out)
        assertEquals(24000, out.sampleRate)
        assertEquals(4800, out.samples.size)

        val req = server.takeRequest()
        assertEquals("/v1/audio/speech", req.path)
        val body = req.body.readUtf8()
        assertTrue("\"input\":\"Hello from Reins.\"" in body)
        assertTrue("\"voice\":\"af_heart\"" in body)
        assertTrue("\"response_format\":\"wav\"" in body)
    }

    @Test
    fun transcribeCallsOpenAiTranscriptionsEndpoint() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"Check the Urbit desk."}"""))

        val base = server.url("").toString().trimEnd('/')
        val samples = FloatArray(16000) { 0.1f }
        val text = RemoteVoiceApi.transcribe(base, samples, 16000)
        assertEquals("Check the Urbit desk.", text)

        val req = server.takeRequest()
        assertEquals("/v1/audio/transcriptions", req.path)
        assertEquals("audio/wav", req.getHeader("Content-Type"))
        assertNotNull(req.getHeader("X-Initial-Prompt"))
    }

    @Test
    fun failureTriggersCooldownAndResetClearsIt() {
        server.enqueue(MockResponse().setResponseCode(502))
        val base = server.url("").toString().trimEnd('/')
        assertNull(RemoteVoiceApi.synthesize(base, "Hi"))
        // Cooldown prevents a second network call right away
        assertNull(RemoteVoiceApi.synthesize(base, "Hi again"))
        assertEquals(1, server.requestCount)

        RemoteVoiceApi.resetCooldown()
        val wav = RemoteVoiceApi.encodePcm16Wav(FloatArray(1600) { 0.1f }, 24000)
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(wav)))
        assertNotNull(RemoteVoiceApi.synthesize(base, "Back online"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun voiceSettingsPersistsRemoteServerAndVoice() {
        val store = mutableMapOf<String, String>()
        val prefs = object : Prefs {
            override fun get(key: String): String? = store[key]
            override fun put(key: String, value: String) { store[key] = value }
        }
        val vs = VoiceSettings(prefs)
        assertEquals("", vs.voiceServerUrl)
        assertEquals(DEFAULT_REMOTE_VOICE, vs.voiceServerVoice)

        vs.voiceServerUrl = "http://100.64.0.1:10205"
        vs.voiceServerVoice = "af_heart"

        val reloaded = VoiceSettings(prefs)
        assertEquals("http://100.64.0.1:10205", reloaded.voiceServerUrl)
        assertEquals("af_heart", reloaded.voiceServerVoice)
    }

    @Test
    fun normalizeBaseUrlTrimsSchemeSlashesAndTrailingV1() {
        assertNull(RemoteVoiceApi.normalizeBaseUrl(""))
        assertNull(RemoteVoiceApi.normalizeBaseUrl("   "))
        assertEquals("http://100.64.0.1:10205", RemoteVoiceApi.normalizeBaseUrl("100.64.0.1:10205/"))
        assertEquals("http://100.64.0.1:10205", RemoteVoiceApi.normalizeBaseUrl("http://100.64.0.1:10205/v1/"))
        assertEquals("https://voice.example.ts.net", RemoteVoiceApi.normalizeBaseUrl("https://voice.example.ts.net/v1"))
    }

    @Test
    fun malformedUrlReturnsNullInsteadOfThrowing() {
        val samples = FloatArray(16000) { 0.1f }
        for (bad in listOf("http://", "http://100.64.0.1:", "http://bad host:10205")) {
            RemoteVoiceApi.resetCooldown()
            assertNull(RemoteVoiceApi.synthesize(bad, "Hello"))
            RemoteVoiceApi.resetCooldown()
            assertNull(RemoteVoiceApi.transcribe(bad, samples, 16000))
        }
    }
}
