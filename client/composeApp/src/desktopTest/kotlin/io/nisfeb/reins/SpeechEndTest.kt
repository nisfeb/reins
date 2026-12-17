package io.nisfeb.reins

import io.nisfeb.reins.ui.SpeechEnd
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeechEndTest {
    private val rate = 100   // samples a second, to keep the sums short

    /** Feed [seconds] of sound, a tenth at a time, with [text] heard; true when it ended. */
    private fun SpeechEnd.feed(seconds: Float, text: String): Boolean {
        repeat((seconds * 10).toInt()) { if (heard(rate / 10, text)) return true }
        return false
    }

    @Test fun nothingSaidEndsAfterTheNoSpeechTime() {
        val e = SpeechEnd(rate, noSpeechS = 6f, pauseS = 2f, longestS = 120f)
        assertFalse(e.feed(5.9f, ""))
        assertTrue(e.feed(0.2f, ""))
    }

    @Test fun aPauseAfterWordsEndsIt() {
        val e = SpeechEnd(rate, noSpeechS = 6f, pauseS = 2f, longestS = 120f)
        assertFalse(e.feed(1f, ""))
        assertFalse(e.feed(0.1f, "Hello"))
        assertFalse(e.feed(1.8f, "Hello"))
        assertTrue(e.feed(0.3f, "Hello"))
    }

    @Test fun newWordsKeepItGoing() {
        val e = SpeechEnd(rate, noSpeechS = 6f, pauseS = 2f, longestS = 120f)
        var text = ""
        repeat(30) { i -> text += " w$i"; assertFalse(e.feed(1.5f, text)) }
    }

    @Test fun itNeverRunsPastTheLongest() {
        val e = SpeechEnd(rate, noSpeechS = 6f, pauseS = 2f, longestS = 10f)
        var text = ""
        var ended = false
        for (i in 0 until 20) { text += " w$i"; if (e.feed(1f, text)) { ended = true; break } }
        assertTrue(ended)
    }

    @Test fun aTappedDictationWaitsOutAPauseToThink() {
        val tapped = SpeechEnd.tapped(rate)
        val handsFree = SpeechEnd.handsFree(rate)
        tapped.feed(0.5f, "So"); handsFree.feed(0.5f, "So")
        assertFalse(tapped.feed(2.5f, "So"))
        assertTrue(handsFree.feed(2.5f, "So"))
        assertFalse(SpeechEnd.tapped(rate).feed(9f, ""))
    }

    @Test fun holdToTalkNeverEndsOnSilenceOrLongPauses() {
        val e = SpeechEnd.tapped(rate)
        // 30s of initial silence before speaking: still listening
        repeat(300) { assertFalse(e.heard(rate / 10, "", holdToTalk = true)) }
        // speak a phrase, then pause for 60s to think: still listening
        assertFalse(e.heard(rate / 10, "First part", holdToTalk = true))
        repeat(600) { assertFalse(e.heard(rate / 10, "First part", holdToTalk = true)) }
        // continue speaking well past the normal 120s tapped limit: still listening
        repeat(400) { assertFalse(e.heard(rate / 10, "First part and second part", holdToTalk = true)) }
    }

    @Test fun releasingHoldToTapRestoresNormalPauseEnding() {
        val e = SpeechEnd.tapped(rate)
        assertFalse(e.heard(rate / 10, "Hello", holdToTalk = true))
        // release to tap mode: a 3.5s pause now ends it
        assertFalse(e.feed(3.0f, "Hello"))
        assertTrue(e.feed(0.6f, "Hello"))
    }

    @Test fun holdToTalkStillRespectsSafetyCap() {
        val e = SpeechEnd(rate, noSpeechS = 6f, pauseS = 2f, longestS = 10f, holdLongestS = 20f)
        repeat(190) { assertFalse(e.heard(rate / 10, "still holding", holdToTalk = true)) }
        var ended = false
        repeat(20) { if (e.heard(rate / 10, "still holding", holdToTalk = true)) ended = true }
        assertTrue(ended)
    }
}
