package io.nisfeb.reins

import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.ErrorLog
import io.nisfeb.reins.reins.ErrorReport
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.installCrashHandler
import io.nisfeb.reins.reins.reportAssignee
import io.nisfeb.reins.reins.reportFrom
import io.nisfeb.reins.reins.reportTaskItem
import io.nisfeb.reins.reins.reportsTaskItem
import io.nisfeb.reins.reins.scrubSecrets
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ErrorLogTest {
    private fun tmp() = java.io.File(Files.createTempDirectory("reins-reports").toFile(), "reports.json")
    private fun r(i: Int) = ErrorReport(at = i.toLong(), version = "0.2.8", platform = "test", kind = "error",
        action = "a$i", message = "m$i", trace = "")

    @Test
    fun theLogKeepsTheLast200AndSurvivesARestart() {
        val f = tmp()
        val log = ErrorLog(f)
        repeat(205) { log.add(r(it)) }
        assertEquals(200, log.reports.value.size)
        // newest first; the five oldest are gone
        assertEquals("a204", log.reports.value.first().action)
        assertEquals("a5", log.reports.value.last().action)
        val again = ErrorLog(f)
        assertEquals(log.reports.value, again.reports.value)
        again.clear()
        assertEquals(emptyList(), ErrorLog(f).reports.value)
        // a corrupt file starts an empty log rather than failing
        f.writeText("{not json")
        assertEquals(emptyList(), ErrorLog(f).reports.value)
    }

    @Test
    fun secretsAreScrubbed() {
        val s = scrubSecrets(
            "Cookie: urbauth-~zod=0v5.abcde.fghij; path=/\n" +
                "GET https://me:hunter2@ship.example/~/login?code=lidlut-tabwed-pillex-ridrup&token=abc123\n" +
                "Authorization: Bearer sk-ant-api03-XYZ\n" +
                "set-cookie urbauth-~sampel-palnet=0v1.qqqqq\n" +
                "+code lidlut-tabwed-pillex-ridrup",
        )
        for (secret in listOf("0v5.abcde.fghij", "hunter2", "lidlut-tabwed-pillex-ridrup", "abc123", "sk-ant-api03-XYZ", "0v1.qqqqq")) {
            assertFalse(secret in s, "$secret left in:\n$s")
        }
        assertTrue("ship.example" in s, s)
    }

    @Test
    fun aReportFromAThrowableIsClippedAndScrubbed() {
        val e = IllegalStateException("login failed for https://me:pw@ship/~/login")
        val rep = reportFrom(e, kind = "crash", action = "uncaught on main", version = "0.2.8", platform = "android 15", now = 42)
        assertEquals("crash", rep.kind)
        assertFalse("pw@" in rep.message)
        assertTrue(rep.trace.startsWith("java.lang.IllegalStateException"))
        assertTrue(rep.trace.length <= 4_000)
        val deep = RuntimeException("x").apply { stackTrace = Array(500) { StackTraceElement("C", "m$it", "F.kt", it) } }
        assertTrue(reportFrom(deep, "error", "", "v", "p", 0).trace.length <= 4_000)
    }

    @Test
    fun theTaskSaysWhatAndWhere() {
        val rep = ErrorReport(1_800_000_000_000, "0.2.8", "android 15", "crash", "uncaught on main",
            "IllegalStateException: boom\nmore", "java.lang.IllegalStateException: boom\n\tat A.b(A.kt:1)")
        val item = reportTaskItem(rep)
        assertTrue(item.startsWith("Investigate client error: IllegalStateException: boom\n"), item)
        assertTrue("0.2.8" in item && "android 15" in item && "uncaught on main" in item)
        assertTrue("at A.b(A.kt:1)" in item)
        val m = { s: String, p: String -> MachineRank(s, p, "master", false, 0, 0, emptyList()) }
        val dispatch = Dispatch(listOf(ProjectChoice("personal/reins", listOf(m("~tyr", "/src/reins")))), emptyList(), emptyList())
        val (who, cwd) = reportAssignee(dispatch, listOf("~zod", "~tyr"),
            mapOf("~tyr" to listOf(AgentDesc("claude-code", "cli", "Claude", ""))), "~zod")
        assertEquals(Assignee("~tyr", "claude-code", ""), who)
        assertEquals("/src/reins", cwd)
    }

    @Test
    fun theCrashHandlerWritesThenHandsOn() {
        val f = tmp()
        val log = ErrorLog(f)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val handedOn = mutableListOf<Throwable>()
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, e -> handedOn += e }
            installCrashHandler(log, "0.2.8", "test")
            val boom = RuntimeException("boom")
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), boom)
            assertEquals(listOf<Throwable>(boom), handedOn)
            // written before handing on, so the next launch finds it
            assertEquals("crash", ErrorLog(f).reports.value.single().kind)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }

    @Test
    fun allReportsGoAsOneTask() {
        val a = ErrorReport(2, "0.2.8", "desktop", "crash", "x", "Boom: one", "trace one")
        val b = ErrorReport(1, "0.2.8", "desktop", "refused", "end", "end rejected by the host", "")
        val item = reportsTaskItem(listOf(a, b))
        assertTrue(item.startsWith("Investigate client errors: 2 reports, newest Boom: one\n"), item)
        assertTrue("trace one" in item && "end rejected by the host" in item)
    }
}
