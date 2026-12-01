package io.nisfeb.reins

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import io.nisfeb.reins.ui.VoiceModels
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The desktop's own speech, end to end: the models come out of the jar,
 * sherpa-onnx's native library loads, the voice says a sentence and the
 * recognizer hears it back.
 */
class DesktopSpeechModelsTest {
    @Test fun theVoiceIsHeardBackByTheRecognizer() {
        assertTrue(VoiceModels.present("tts") && VoiceModels.present("stt"), "the desktop build carries both models")
        val tts = VoiceModels.dir("tts")!!
        val stt = VoiceModels.dir("stt")!!
        val voice = OfflineTts(
            OfflineTtsConfig.builder().setModel(
                OfflineTtsModelConfig.builder().setVits(
                    OfflineTtsVitsModelConfig.builder().setModel("$tts/voice.onnx").setLexicon("$tts/lexicon.txt").setTokens("$tts/tokens.txt").build(),
                ).setNumThreads(2).build(),
            ).build(),
        )
        val audio = voice.generate("The build is green and the tests pass.", 0, 1.0f)
        voice.release()
        val from = audio.sampleRate
        val said = audio.samples
        assertTrue(said.size > from / 2, "the voice made sound")
        // to the recognizer's 16 kHz
        val n = (said.size.toLong() * 16000 / from).toInt()
        val pcm = FloatArray(n) { i -> val x = i.toDouble() * from / 16000; val j = x.toInt().coerceAtMost(said.size - 2); (said[j] + (said[j + 1] - said[j]) * (x - j)).toFloat() }
        val rec = OnlineRecognizer(
            OnlineRecognizerConfig.builder()
                .setFeatureConfig(FeatureConfig.builder().setSampleRate(16000).setFeatureDim(80).build())
                .setOnlineModelConfig(
                    OnlineModelConfig.builder().setTransducer(
                        OnlineTransducerModelConfig.builder().setEncoder("$stt/encoder.onnx").setDecoder("$stt/decoder.onnx").setJoiner("$stt/joiner.onnx").build(),
                    ).setTokens("$stt/tokens.txt").setNumThreads(2).setDebug(false).build(),
                ).build(),
        )
        val s = rec.createStream()
        s.acceptWaveform(pcm, 16000)
        s.acceptWaveform(FloatArray(16000), 16000)
        s.inputFinished()
        while (rec.isReady(s)) rec.decode(s)
        val heard = rec.getResult(s).text.lowercase()
        s.release(); rec.release()
        assertTrue("build" in heard && "green" in heard, "heard \"$heard\"")
    }
}
