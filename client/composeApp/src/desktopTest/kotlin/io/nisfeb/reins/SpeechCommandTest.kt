package io.nisfeb.reins

import io.nisfeb.reins.ui.CommandSpeech
import io.nisfeb.reins.ui.speechCommand
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Waits for [ok] on the speech worker's thread, failing after [ms] rather than racing a fixed sleep. */
private fun waitUntil(what: String, ms: Long = 5_000, ok: () -> Boolean) {
    val end = System.nanoTime() + ms * 1_000_000
    while (!ok()) {
        if (System.nanoTime() > end) throw AssertionError("timed out waiting for $what")
        Thread.sleep(5)
    }
}

class SpeechCommandTest {
    private val evil = "hello\"; Remove-Item -Recurse C:\\ ; \$(rm -rf ~) `whoami`"

    @Test
    fun everyPlatformsCommandIsFixedAndTheTextGoesOnStdin() {
        for ((os, tools) in listOf(
            "Windows 11" to setOf<String>(), "Mac OS X" to setOf("say"),
            "Linux" to setOf("espeak-ng", "spd-say"), "Linux" to setOf("espeak"), "Linux" to setOf("spd-say"),
        )) {
            val cmd = speechCommand(os) { it in tools }!!
            val started = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
            val stdin = StringBuilder()
            val speech = CommandSpeech(cmd) { argv -> started.add(argv); FakeProc(stdin) }
            speech.speak(evil)
            waitUntil("$os to take the text") { started.isNotEmpty() && synchronized(stdin) { stdin.toString() } == evil }
            assertTrue(started.isNotEmpty(), os)
            assertTrue(started.all { argv -> argv.none { a -> a.contains("hello") || a.contains("rm -rf") } }, "$os: ${started}")
            assertEquals(evil, stdin.toString(), os)
        }
    }

    @Test
    fun windowsReadsTheTextFromStdinNotItsArguments() {
        val argv = speechCommand("Windows 10") { false }!!.argv
        assertTrue(argv.last().contains("[Console]::In.ReadToEnd()"))
        assertTrue(argv.none { it.contains("\$args") })
    }

    @Test
    fun espeakIsPreferredOverSpeechDispatcherAndNothingMeansNoSpeech() {
        assertEquals("espeak-ng", speechCommand("Linux") { it == "espeak-ng" || it == "spd-say" }!!.argv[0])
        assertNull(speechCommand("Linux") { false })
    }

    @Test
    fun stoppingSpeechDispatcherAlsoCancelsItsQueue() {
        val cmd = speechCommand("Linux") { it == "spd-say" }!!
        val started = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
        val speech = CommandSpeech(cmd) { argv -> started.add(argv); FakeProc(StringBuilder()) }
        speech.speak("hi")
        speech.stop()
        waitUntil("spd-say -S") { started.toList().any { it == listOf("spd-say", "-S") } }
        assertTrue(started.any { it == listOf("spd-say", "-S") }, started.toString())
    }

    @Test
    fun aStopWhileTheProcessIsStartingCancelsIt() {
        val cmd = speechCommand("Linux") { it == "espeak-ng" }!!
        val starting = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val procs = java.util.Collections.synchronizedList(mutableListOf<FakeProc>())
        val speech = CommandSpeech(cmd) { _ ->
            starting.countDown(); release.await()
            FakeProc(StringBuilder(), hold = true).also { procs.add(it) }
        }
        speech.speak("one")
        starting.await()
        // the worker is inside start(); proc is not set yet
        speech.stop()
        release.countDown()
        waitUntil("the raced process to be killed") { procs.size == 1 && procs[0].destroyed && !speech.speaking.value }
        assertEquals(1, procs.size)
        assertTrue(procs[0].destroyed, "the process a stop raced must be killed")
        assertEquals(false, speech.speaking.value)
    }

    @Test
    fun speechDispatcherIsSilencedBeforeTheNextSpeechStarts() {
        val cmd = speechCommand("Linux") { it == "spd-say" }!!
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val speech = CommandSpeech(cmd) { argv ->
            val name = if (argv == listOf("spd-say", "-S")) "S" else "e"
            log.add("start $name")
            FakeProc(StringBuilder(), hold = name == "e", slowWait = name == "S", onWaited = { log.add("done $name") })
                // spd-say -S reads nothing and exits by itself
                .also { if (name == "S") it.outputStream.close() }
        }
        speech.speak("one")
        waitUntil("the first speech to start") { "start e" in log.toList() }
        speech.speak("two")
        waitUntil("the second speech to start") { log.toList().let { l -> l.lastIndexOf("start e") > l.indexOf("start e") } }
        val s = log.indexOf("start S")
        val doneS = log.indexOf("done S")
        val second = log.lastIndexOf("start e")
        assertTrue(s >= 0 && doneS > s && second > doneS, log.toString())
    }
}

/** A process that takes stdin into [sink] and exits when stdin closes. */
/**
 * [hold]: it runs until destroyed. [slowWait]: it takes 100 ms to exit.
 * [onWaited] runs when a wait on it returns.
 */
private class FakeProc(
    private val sink: StringBuilder,
    private val hold: Boolean = false,
    private val slowWait: Boolean = false,
    private val onWaited: () -> Unit = {},
) : Process() {
    private val done = java.util.concurrent.CountDownLatch(1)
    @Volatile var destroyed = false
    override fun getOutputStream() = object : java.io.OutputStream() {
        override fun write(b: Int) { synchronized(sink) { sink.append(b.toChar()) } }
        override fun write(b: ByteArray, off: Int, len: Int) { synchronized(sink) { sink.append(String(b, off, len)) } }
        override fun close() { if (!hold) done.countDown() }
    }
    override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
    override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
    override fun waitFor(): Int { done.await(); if (slowWait) Thread.sleep(100); onWaited(); return 0 }
    override fun exitValue(): Int = 0
    override fun destroy() { destroyed = true; done.countDown() }
}
