package io.nisfeb.reins

import io.nisfeb.reins.reins.ActionLog
import io.nisfeb.reins.reins.ACTION_VALUE_MAX
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.actionDetail
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Test
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActionLogTest {
    private var t = 1_000L
    private val clock = { t++ }

    @Test
    fun keepsOnlyTheNewestUpToItsCap() {
        val log = ActionLog(max = 5, clock = clock)
        repeat(12) { log.record("send.new", "id" to it) }
        val e = log.entries()
        assertEquals(5, e.size)
        assertEquals((7..11).map { "id=$it" }, e.map { it.detail })
        assertTrue(e.zipWithNext().all { (a, b) -> a.at < b.at }, "oldest first")
    }

    @Test
    fun valuesAreOneShortScrubbedLine() {
        val d = actionDetail(
            "reason" to "refused:\n  Bearer abcdef123456 and urbauth-~zod=0v1234567890abcdef",
            "long" to "word ".repeat(100),
            "none" to null,
            "sid" to Sid("~zod", "0v1.abcde"),
        )
        assertFalse(d.contains('\n'))
        assertFalse(d.contains("abcdef123456"), d)
        assertFalse(d.contains("0v1234567890abcdef"), d)
        assertFalse(d.contains("none="))
        assertTrue(d.contains("sid=~zod/0v1.abcde"), d)
        val long = d.substringAfter("long=").substringBefore(" sid=")
        assertEquals(ACTION_VALUE_MAX, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun aKindIsOneShortWord() {
        val log = ActionLog(clock = clock)
        log.record("pane close\n" + "k".repeat(100))
        val k = log.entries().single().kind
        assertFalse(k.any { it.isWhitespace() })
        assertTrue(k.length <= 40)
    }

    @Test
    fun theFileCarriesTheLogAcrossARestartAndRotates() {
        val dir = Files.createTempDirectory("reins-actions").toFile()
        val file = java.io.File(dir, "actions.log")
        val scope = TestScope()
        val io = StandardTestDispatcher(scope.testScheduler)
        val first = ActionLog(file, max = 50, maxBytes = 200, clock = clock, io = io)
        repeat(30) { first.record("tab.new", "tabs" to it) }
        scope.advanceUntilIdle()
        assertTrue(java.io.File(dir, "actions.log.1").exists(), "rotated past maxBytes")
        assertTrue(file.length() <= 200 + 40, "the live file stays near its cap")

        val second = ActionLog(file, max = 50, maxBytes = 200, clock = clock, io = io)
        second.record("app.start")
        scope.advanceUntilIdle()
        val e = second.entries()
        assertEquals("app.start", e.last().kind)
        // what the two files held, the newest of the first run among it, before this run's own
        assertEquals("tabs=29", e[e.size - 2].detail)
        assertTrue(e.size in 3..31)
    }

    @Test
    fun theFilesAndTheirDirAreTheOwnersOnly() {
        val root = Files.createTempDirectory("reins-actions").toFile()
        val dir = java.io.File(root, "reins")
        val file = java.io.File(dir, "actions.log")
        val scope = TestScope()
        val io = StandardTestDispatcher(scope.testScheduler)
        val log = ActionLog(file, max = 50, maxBytes = 200, clock = clock, io = io)
        repeat(30) { log.record("tab.new", "tabs" to it) }
        scope.advanceUntilIdle()
        val rotated = java.io.File(dir, "actions.log.1")
        assertTrue(rotated.exists(), "rotated past maxBytes")
        fun mode(f: java.io.File) = PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath()))
        assertEquals("rwx------", mode(dir))
        assertEquals("rw-------", mode(file))
        assertEquals("rw-------", mode(rotated))
    }

    @Test
    fun aFileAnOlderBuildLeftOpenIsMadeTheOwnersOnly() {
        val dir = Files.createTempDirectory("reins-actions").toFile()
        val file = java.io.File(dir, "actions.log")
        file.writeText("1\tapp.start\t\n")
        Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-r--r--"))
        Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))
        val scope = TestScope()
        val io = StandardTestDispatcher(scope.testScheduler)
        ActionLog(file, clock = clock, io = io)
        scope.advanceUntilIdle()
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.toPath())))
    }
}
