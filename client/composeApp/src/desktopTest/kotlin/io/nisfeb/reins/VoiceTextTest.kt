package io.nisfeb.reins

import io.nisfeb.reins.ui.numberWords
import io.nisfeb.reins.ui.voiceText
import kotlin.test.Test
import kotlin.test.assertEquals

class VoiceTextTest {
    private val dict = setOf(
        "the", "build", "is", "green", "session", "sessions", "needs", "you", "git", "push", "origin", "master",
        "file", "read", "fix", "test", "a", "b", "c", "n", "s", "f", "e", "i", "o", "x", "y", "z", "open",
        "voice", "mode", "foo", "bar", "user", "name", "src", "main", "it's", "of", "percent",
    )
    private fun say(s: String) = voiceText(s) { it in dict }

    @Test fun numbers() {
        assertEquals("zero", numberWords(0))
        assertEquals("forty two", numberWords(42))
        assertEquals("one hundred five", numberWords(105))
        assertEquals("one thousand two hundred thirty four", numberWords(1234))
        assertEquals("three million", numberWords(3_000_000))
    }

    @Test fun knownWordsAndPunctuationStay() {
        assertEquals("The build is green.", say("The build is green."))
        assertEquals("It's green, the build.", say("It's green, the build."))
    }

    @Test fun numbersInText() {
        assertEquals("three sessions", say("3 sessions"))
        assertEquals("zero point two point sixty eight", say("0.2.68"))
        assertEquals("fifty percent", say("50%"))
        assertEquals("the first test", say("the 1st test"))
        assertEquals("the twenty second test", say("the 22nd test"))
        assertEquals("number twelve", say("#12"))
        assertEquals("zero zero seven", say("007"))
    }

    @Test fun codeNamesSplit() {
        assertEquals("open user name", say("open userName"))
        assertEquals("foo bar", say("foo_bar"))
        assertEquals("src main voice", say("src/main/voice"))
        assertEquals("voice mode", say("VoiceMode"))
        assertEquals("test two", say("test2"))
    }

    @Test fun possessives() {
        assertEquals("the sessions build", say("the session's build"))
    }

    @Test fun unknownWordsJoinOrSpell() {
        assertEquals("foo bar", say("foobar"))
        assertEquals("n i s f e b", say("nisfeb"))
        assertEquals("x y z.", say("XYZ."))
    }

    @Test fun spelledWordsAreReported() {
        val spelled = mutableListOf<String>()
        voiceText("open nisfeb and XYZ", spelled = { spelled.add(it) }) { it in dict }
        assertEquals(listOf("nisfeb"), spelled, "an initialism is spelled on purpose, not reported")
    }

    @Test fun nothingIsDropped() {
        val heard = say("Run `npm ci` in reins-voice, then check PR #42's status at 9:30.")
        for (w in listOf("n p m", "c i", "r e i n s", "voice", "number", "forty two", "nine", "thirty")) {
            assert(w in heard) { "\"$w\" missing from \"$heard\"" }
        }
    }
}
