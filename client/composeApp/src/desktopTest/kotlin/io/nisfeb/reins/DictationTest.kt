package io.nisfeb.reins

import io.nisfeb.reins.ui.lineRecorderShouldStop
import io.nisfeb.reins.ui.CommandDictation
import io.nisfeb.reins.ui.CommandResult
import io.nisfeb.reins.ui.CommandRunner
import io.nisfeb.reins.ui.DictationDraft
import io.nisfeb.reins.ui.DictationState
import io.nisfeb.reins.ui.PauseDetector
import io.nisfeb.reins.ui.Recorder
import io.nisfeb.reins.ui.Recording
import io.nisfeb.reins.ui.appendDictation
import io.nisfeb.reins.ui.dictationArgv
import io.nisfeb.reins.ui.dictationInto
import io.nisfeb.reins.ui.dictationOutput
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun waitFor(what: String, ms: Long = 5_000, ok: () -> Boolean) {
    val end = System.nanoTime() + ms * 1_000_000
    while (!ok()) {
        if (System.nanoTime() > end) throw AssertionError("timed out waiting for $what")
        Thread.sleep(5)
    }
}

/** A microphone that records nothing real: [finish] writes a few bytes, or fails as told. */
private class FakeRecorder(
    private val records: Boolean = true,
    private val opens: Boolean = true,
    private val autoHear: Boolean = true,
) : Recorder {
    var pause: (() -> Unit)? = null
    var hearing: (() -> Unit)? = null
    var holdCheck: (() -> Boolean)? = null
    val started = CountDownLatch(1)
    @Volatile var discarded = 0
    @Volatile var finished = 0
    override fun start(onPause: () -> Unit, onHearing: () -> Unit, holdToTalk: () -> Boolean): Recording {
        if (!opens) throw IllegalStateException("no line")
        pause = onPause
        hearing = onHearing
        holdCheck = holdToTalk
        if (autoHear) onHearing()
        started.countDown()
        return object : Recording {
            override fun finish(file: File): Boolean { finished++; if (records) file.writeText("RIFF"); return records }
            override fun discard() { discarded++ }
        }
    }
}

class DictationTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    // the draft

    @Test
    fun partialsReplaceEachOtherAtTheCursorAndTheFinalStays() {
        var d = dictationInto("see  and tell", 4, 4)   // the cursor between the two spaces
        d = d.heard("the")
        assertEquals("see the and tell", d.text)
        d = d.heard("the quick fox")
        assertEquals("see the quick fox and tell", d.text)
        assertEquals("see the quick fox".length, d.cursor)
        d = d.heard("The quick brown fox.")
        assertEquals("see The quick brown fox. and tell", d.text)
    }

    @Test
    fun wordsGetASpaceWhereTheyWouldRunIntoText() {
        assertEquals("hello world", dictationInto("hello", 5, 5).heard("world").text)
        assertEquals("hello world", dictationInto("hello ", 6, 6).heard(" world ").text)
        assertEquals("say hi there", dictationInto("say there", 3, 3).heard("hi").text)
        assertEquals("well, yes.", dictationInto("well,.", 5, 5).heard("yes").text)   // no space before punctuation
        assertEquals("only", dictationInto("", 0, 0).heard("only").text)
        // nothing heard changes nothing
        assertEquals("hello", dictationInto("hello", 5, 5).heard("  ").text)
    }

    @Test
    fun aSelectionIsKeptAndTheWordsGoAfterIt() {
        val d = dictationInto("keep this text", 5, 9).heard("and more")
        assertEquals("keep this and more text", d.text)
    }

    @Test
    fun typingBesideTheWordsCarriesOnAndIntoThemEndsIt() {
        val d = dictationInto("ab cd", 3, 3).heard("one two")
        assertEquals("ab one two cd", d.text)
        // typed after the words: later partials still replace only the words
        val after = d.edited("ab one two cd!")!!
        assertEquals("ab one two three cd!", after.heard("one two three").text)
        // typed before them
        val before = d.edited("Xab one two cd")!!
        assertEquals("Xab uno cd", before.heard("uno").text)
        // deleted from the text before them
        assertEquals("b one cd", d.edited("b one two cd")!!.heard("one").text)
        // an edit inside the dictated words: they are the user's now
        assertNull(d.edited("ab one too cd"))
        assertNull(d.edited("ab cd"))
        // no change (a cursor move) is no edit
        assertEquals(d, d.edited(d.text))
    }

    @Test
    fun typingBeforeAnythingIsHeardStaysAheadOfTheWords() {
        val d = dictationInto("ab", 2, 2)
        val typed = d.edited("abc")!!
        assertEquals(DictationDraft("abc", ""), typed)
        assertEquals("abc said", typed.heard("said").text)
    }

    @Test
    fun appendDictationAddsAfterExistingDraft() {
        assertEquals("hello", appendDictation("", "hello"))
        assertEquals("hello", appendDictation("   ", " hello "))
        assertEquals("prefix hello", appendDictation("prefix", "hello"))
        assertEquals("prefix hello", appendDictation("prefix ", " hello "))
        assertEquals("fleet set reins: ~fus\n\nfix this", appendDictation("fleet set reins: ~fus\n\n", "fix this"))
        assertEquals("prefix", appendDictation("prefix", "   "))
    }

    // the command

    @Test
    fun theTemplateSplitsIntoArgvWithoutAShell() {
        assertEquals(listOf("whisper-cli", "-m", "/home/u/models/ggml-base.en.bin", "-nt", "-f", "/tmp/a b.wav"),
            dictationArgv("whisper-cli -m ~/models/ggml-base.en.bin -nt -f {file}", "/tmp/a b.wav", home = "/home/u").getOrThrow())
        // quotes keep spaces; the file is substituted inside an argument
        assertEquals(listOf("/opt/my tools/stt", "--in={file}".replace("{file}", "/t/x.wav"), "it's", "a \"b\""),
            dictationArgv("'/opt/my tools/stt' --in={file} \"it's\" \"a \\\"b\\\"\"", "/t/x.wav").getOrThrow())
        // escapes outside quotes; other backslashes are kept (a Windows path)
        assertEquals(listOf("C:\\tools\\stt.exe", "two words", "/t/x.wav"),
            dictationArgv("C:\\tools\\stt.exe two\\ words", "/t/x.wav").getOrThrow())
        // an empty quoted argument is an argument; runs of spaces are one separator
        assertEquals(listOf("stt", "", "/t/x.wav"), dictationArgv("  stt   ''  ", "/t/x.wav").getOrThrow())
        // ~ is home only at the start of an unquoted argument
        assertEquals(listOf("stt", "~/a", "b~/c", "/t/x.wav"), dictationArgv("stt '~/a' b~/c", "/t/x.wav", home = "/h").getOrThrow())
    }

    @Test
    fun nothingInTheTemplateOrThePathIsRunAsShell() {
        val path = "/tmp/x; rm -rf ~ \$(whoami) `id` 'q' \"q\".wav"
        val argv = dictationArgv("stt \$HOME *.wav | tee > out ; echo {file}", path, home = "/h").getOrThrow()
        assertEquals(listOf("stt", "\$HOME", "*.wav", "|", "tee", ">", "out", ";", "echo", path), argv)
    }

    @Test
    fun aBadTemplateIsAnErrorNotACrash() {
        assertTrue(dictationArgv("", "/t/x.wav").isFailure)
        assertTrue(dictationArgv("   ", "/t/x.wav").isFailure)
        assertTrue(dictationArgv("stt 'unclosed {file}", "/t/x.wav").isFailure)
        assertTrue(dictationArgv("stt \"unclosed", "/t/x.wav").isFailure)
    }

    @Test
    fun theToolsOutputBecomesOneLine() {
        assertEquals("Hello there. How are you?", dictationOutput("\n Hello there.\n How are you?\n\n"))
        assertEquals("", dictationOutput(" [BLANK_AUDIO]\n"))
    }

    @Test
    fun aPauseIsSilenceAfterSpeechNeverBefore() {
        fun samples(ms: Int, level: Int) = ByteArray(ms * 32) { i -> (if (i % 2 == 0) level and 0xff else level shr 8).toByte() }
        val quiet = samples(1_000, 20)
        val loud = samples(500, 6_000)
        val p = PauseDetector(quietMs = 2_000)
        repeat(5) { assertFalse(p.feed(quiet, quiet.size), "silence before speech is not a pause") }
        assertFalse(p.feed(loud, loud.size))
        assertFalse(p.feed(quiet, quiet.size))
        assertFalse(p.feed(loud, loud.size), "speech again restarts the wait")
        assertFalse(p.feed(quiet, quiet.size))
        assertTrue(p.feed(quiet, quiet.size))
        // negative samples are as loud as positive ones
        val neg = PauseDetector(quietMs = 1_000)
        val low = samples(100, -6_000 and 0xffff)
        assertFalse(neg.feed(low, low.size))
        assertTrue(neg.feed(quiet, quiet.size))
    }

    // the states

    private val files = Collections.synchronizedList(mutableListOf<File>())
    private fun temp() = File.createTempFile("reins-dictation-test", ".wav").also { files.add(it) }

    @Test
    fun aDictationGoesListeningWorkingIdleAndDeliversTheText() {
        val rec = FakeRecorder()
        val ran = Collections.synchronizedList(mutableListOf<List<String>>())
        val inCommand = CountDownLatch(1)
        val release = CountDownLatch(1)
        val d = CommandDictation({ "stt -f {file}" }, rec, CommandRunner { argv, _, _ ->
            ran.add(argv); assertTrue(File(argv.last()).exists(), "the recording is there while the command runs")
            inCommand.countDown(); release.await()
            CommandResult(0, " hello\n world \n", "")
        }, microphone = { true }, tempFile = ::temp)
        assertTrue(d.available)
        assertEquals(DictationState.Idle, d.state.value)
        val partials = mutableListOf<String>()
        val finals = Collections.synchronizedList(mutableListOf<String>())
        val stateAtFinal = Collections.synchronizedList(mutableListOf<DictationState>())
        d.start({ partials.add(it) }, { finals.add(it); stateAtFinal.add(d.state.value) })
        // stays Starting until the recorder confirms live audio
        // a second start while one runs is ignored
        d.start({}, { finals.add("second") })
        rec.started.await()
        waitFor("listening") { d.state.value == DictationState.Listening }
        d.stop()
        assertEquals(DictationState.Working, d.state.value)
        inCommand.await()
        assertEquals(DictationState.Working, d.state.value)
        release.countDown()
        waitFor("idle") { d.state.value == DictationState.Idle }
        assertEquals(listOf("hello world"), finals.toList())
        assertEquals(listOf<DictationState>(DictationState.Working), stateAtFinal.toList(), "the text comes before idle")
        assertEquals(emptyList(), partials)
        assertEquals(listOf(listOf("stt", "-f", files.single().absolutePath)), ran.toList())
        assertFalse(files.single().exists(), "the recording is deleted after")
        assertEquals(1, rec.finished)
    }

    @Test
    fun aPauseEndsTheListening() {
        val rec = FakeRecorder()
        val finals = Collections.synchronizedList(mutableListOf<String>())
        val d = CommandDictation({ "stt" }, rec, CommandRunner { _, _, _ -> CommandResult(0, "after a pause", "") },
            microphone = { true }, tempFile = ::temp)
        d.start({}, { finals.add(it) })
        rec.started.await()
        waitFor("the recording to be held") { rec.pause != null }
        rec.pause!!()
        waitFor("the text") { finals.toList() == listOf("after a pause") && d.state.value == DictationState.Idle }
        // a late pause from that recording changes nothing
        rec.pause!!()
        assertEquals(DictationState.Idle, d.state.value)
    }

    @Test
    fun aFailingCommandIsAnErrorWithItsLastLineAndNoText() {
        val finals = Collections.synchronizedList(mutableListOf<String>())
        val rec = FakeRecorder()
        val d = CommandDictation({ "stt {file}" }, rec,
            CommandRunner { _, _, _ -> CommandResult(2, "garbage", "loading\nmodel not found\n\n") },
            microphone = { true }, tempFile = ::temp)
        d.start({}, { finals.add(it) })
        rec.started.await(); d.stop()
        waitFor("the error") { d.state.value is DictationState.Error }
        assertEquals(DictationState.Error("The dictation command failed (2): model not found"), d.state.value)
        assertEquals(emptyList(), finals.toList())
        assertFalse(files.single().exists())
        // the next start clears the error and waits for live audio
        d.start({}, {})
        assertTrue(d.state.value == DictationState.Starting || d.state.value == DictationState.Listening)
        d.cancel()
    }

    @Test
    fun aTimeoutAMissingToolABadTemplateAndAnEmptyRecordingAreErrors() {
        fun errorOf(command: String, records: Boolean = true, runner: CommandRunner): String {
            val rec = FakeRecorder(records)
            val d = CommandDictation({ command }, rec, runner, microphone = { true }, timeoutMs = 7_000, tempFile = ::temp)
            d.start({}, { throw AssertionError("no text expected") })
            rec.started.await(); d.stop()
            waitFor("an error for $command") { d.state.value is DictationState.Error }
            return (d.state.value as DictationState.Error).text
        }
        assertEquals("The dictation command timed out after 7 s", errorOf("stt") { _, _, _ -> null })
        assertTrue(errorOf("stt") { _, _, _ -> throw java.io.IOException("Cannot run program \"stt\"") }.contains("Cannot run program"))
        assertEquals("the dictation command has an unclosed '", errorOf("stt 'x") { _, _, _ -> throw AssertionError("not run") })
        assertEquals("Nothing was recorded", errorOf("stt", records = false) { _, _, _ -> throw AssertionError("not run") })
        assertTrue(files.none { it.exists() }, "every recording is deleted")
    }

    @Test
    fun silenceIsIdleWithNoText() {
        val rec = FakeRecorder()
        val d = CommandDictation({ "stt" }, rec, CommandRunner { _, _, _ -> CommandResult(0, " [BLANK_AUDIO]\n", "") },
            microphone = { true }, tempFile = ::temp)
        d.start({}, { throw AssertionError("no text expected") })
        rec.started.await(); d.stop()
        waitFor("idle") { d.state.value == DictationState.Idle }
        assertFalse(files.single().exists())
    }

    @Test
    fun aMicrophoneThatWillNotOpenIsAnError() {
        val d = CommandDictation({ "stt" }, FakeRecorder(opens = false), CommandRunner { _, _, _ -> throw AssertionError("not run") },
            microphone = { true }, tempFile = ::temp)
        d.start({}, {})
        waitFor("the error") { d.state.value is DictationState.Error }
        assertTrue((d.state.value as DictationState.Error).text.startsWith("Couldn't open the microphone"))
        d.stop()   // nothing to stop: still the error
        assertTrue(d.state.value is DictationState.Error)
    }

    @Test
    fun cancelDropsTheRecordingOrKillsTheCommandAndDeliversNothing() {
        // while listening
        val rec = FakeRecorder()
        val d = CommandDictation({ "stt" }, rec, CommandRunner { _, _, _ -> throw AssertionError("not run") },
            microphone = { true }, tempFile = ::temp)
        d.start({}, { throw AssertionError("no text expected") })
        rec.started.await()
        waitFor("the recording to be held") { rec.pause != null }
        Thread.sleep(20)
        d.cancel()
        assertEquals(DictationState.Idle, d.state.value)
        waitFor("the recording to be dropped") { rec.discarded == 1 }
        assertEquals(0, rec.finished)

        // while the command runs
        val rec2 = FakeRecorder()
        val killed = CountDownLatch(1)
        val inCommand = CountDownLatch(1)
        val d2 = CommandDictation({ "stt" }, rec2, CommandRunner { _, _, kill ->
            kill { killed.countDown() }
            inCommand.countDown(); killed.await()
            CommandResult(0, "too late", "")
        }, microphone = { true }, tempFile = ::temp)
        d2.start({}, { throw AssertionError("no text expected") })
        rec2.started.await(); d2.stop(); inCommand.await()
        d2.cancel()
        killed.await()
        assertEquals(DictationState.Idle, d2.state.value)
        waitFor("the recording to be deleted") { files.none { it.exists() } }
        assertEquals(DictationState.Idle, d2.state.value)
    }

    @Test
    fun withoutACommandOrAMicrophoneThereIsNoDictation() {
        var command = ""
        var asked = 0
        val d = CommandDictation({ command }, FakeRecorder(), CommandRunner { _, _, _ -> null }, microphone = { asked++; true })
        assertFalse(d.available)
        assertEquals(0, asked, "the sound system is not asked until a command is set")
        d.start({}, {})
        assertEquals(DictationState.Error("Dictation is not set up"), d.state.value)
        command = "stt {file}"
        assertTrue(d.available)
        assertTrue(d.available)
        assertEquals(1, asked)
        assertFalse(CommandDictation({ "stt" }, FakeRecorder(), CommandRunner { _, _, _ -> null }, microphone = { false }).available)
    }

    @Test
    fun commandDictationStaysStartingUntilLiveAudioArrives() {
        val rec = FakeRecorder(autoHear = false)
        val d = CommandDictation({ "stt {file}" }, rec, CommandRunner { _, _, _ -> CommandResult(0, "ok", "") },
            microphone = { true }, tempFile = ::temp)
        d.start({}, {})
        rec.started.await()
        assertEquals(DictationState.Starting, d.state.value)
        // stop before live audio cancels cleanly without running the command
        d.stop()
        assertEquals(DictationState.Idle, d.state.value)

        // starting again and receiving live audio moves Starting -> Listening
        val rec2 = FakeRecorder(autoHear = false)
        val d2 = CommandDictation({ "stt {file}" }, rec2, CommandRunner { _, _, _ -> CommandResult(0, "hello", "") },
            microphone = { true }, tempFile = ::temp)
        d2.start({}, {})
        rec2.started.await()
        assertEquals(DictationState.Starting, d2.state.value)
        rec2.hearing!!()
        assertEquals(DictationState.Listening, d2.state.value)
        d2.cancel()
    }

    @Test
    fun commandDictationPropagatesHoldToTalkAndReleaseToTap() {
        val rec = FakeRecorder()
        val got = Collections.synchronizedList(mutableListOf<String>())
        val d = CommandDictation({ "stt {file}" }, rec, CommandRunner { _, _, _ -> CommandResult(0, "held text", "") },
            microphone = { true }, tempFile = ::temp)
        d.startHoldToTalk({}, { got.add(it) })
        rec.started.await()
        assertTrue(rec.holdCheck!!(), "holdToTalk starts true for push-to-talk")
        d.releaseHoldToTap()
        assertFalse(rec.holdCheck!!(), "releaseHoldToTap turns holdToTalk off")
        d.stop()
        waitFor("final text") { d.state.value == DictationState.Idle && got.size == 1 }
        assertEquals(listOf("held text"), got)
    }

    @Test
    fun lineRecorderSuppressesPauseWhileHeldButRespectsLimit() {
        assertFalse(lineRecorderShouldStop(bytes = 10_000, limitBytes = 100_000, holdToTalk = true, paused = true))
        assertTrue(lineRecorderShouldStop(bytes = 10_000, limitBytes = 100_000, holdToTalk = false, paused = true))
        assertFalse(lineRecorderShouldStop(bytes = 10_000, limitBytes = 100_000, holdToTalk = false, paused = false))
        assertTrue(lineRecorderShouldStop(bytes = 100_000, limitBytes = 100_000, holdToTalk = true, paused = false))
    }
}
