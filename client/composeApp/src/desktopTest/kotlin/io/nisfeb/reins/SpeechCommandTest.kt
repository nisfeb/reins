package io.nisfeb.reins

import io.nisfeb.reins.ui.CommandSpeech
import io.nisfeb.reins.ui.speechCommand
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeechCommandTest {
    private val evil = "hello\"; Remove-Item -Recurse C:\\ ; \$(rm -rf ~) `whoami`"

    @Test
    fun everyPlatformsCommandIsFixedAndTheTextGoesOnStdin() {
        for ((os, tools) in listOf(
            "Windows 11" to setOf<String>(), "Mac OS X" to setOf("say"),
            "Linux" to setOf("espeak-ng", "spd-say"), "Linux" to setOf("espeak"), "Linux" to setOf("spd-say"),
        )) {
            val cmd = speechCommand(os) { it in tools }!!
            val started = mutableListOf<List<String>>()
            val stdin = StringBuilder()
            val speech = CommandSpeech(cmd) { argv -> started.add(argv); FakeProc(stdin) }
            speech.speak(evil)
            Thread.sleep(100)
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
        val started = mutableListOf<List<String>>()
        val speech = CommandSpeech(cmd) { argv -> started.add(argv); FakeProc(StringBuilder()) }
        speech.speak("hi")
        speech.stop()
        Thread.sleep(50)
        assertTrue(started.any { it == listOf("spd-say", "-S") }, started.toString())
    }
}

/** A process that takes stdin into [sink] and exits when stdin closes. */
private class FakeProc(private val sink: StringBuilder) : Process() {
    private val done = java.util.concurrent.CountDownLatch(1)
    override fun getOutputStream() = object : java.io.OutputStream() {
        override fun write(b: Int) { synchronized(sink) { sink.append(b.toChar()) } }
        override fun write(b: ByteArray, off: Int, len: Int) { synchronized(sink) { sink.append(String(b, off, len)) } }
        override fun close() { done.countDown() }
    }
    override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
    override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
    override fun waitFor(): Int { done.await(); return 0 }
    override fun exitValue(): Int = 0
    override fun destroy() { done.countDown() }
}
