package io.nisfeb.reins

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.sessionReport
import org.junit.Test
import kotlin.test.assertTrue

class SessionReportTest {
    private fun out(c: OutputContent) = SessionEvent.Output(c)

    private val summary = SessionSummary(
        sid = Sid("~tyr", "0v1.23456.78abc"),
        host = "~tyr",
        agentId = "claude-code",
        cwd = "/w/reins",
        status = "done",
        events = 12,
        title = "wire the report export",
        project = "personal/reins",
        account = "work",
        opts = """{"model":"claude-opus-5-5"}""",
        created = 1_000_000L,
        active = 1_000_000L + 3_725L, // 1h 2m 5s later
    )

    private val log = listOf(
        0L to out(OutputContent.User("build P3", images = 0)),
        1L to out(OutputContent.Text("Starting on the report.")),
        2L to out(OutputContent.Tool("t1", "Edit", """{"file_path":"/w/reins/client/src/Foo.kt"}""", diff = "-a\n+b")),
        3L to out(OutputContent.ToolResult("t1", true, "ok", truncated = false)),
        4L to out(OutputContent.Tool("t2", "Write", """{"file_path":"/w/reins/client/src/Bar.kt"}""")),
        5L to out(OutputContent.Tool("t3", "Read", """{"file_path":"/w/reins/client/src/Baz.kt"}""")),
        // a MultiEdit touching Foo.kt again: must not duplicate in the list
        6L to out(OutputContent.Tool("t4", "MultiEdit", """{"file_path":"/w/reins/client/src/Foo.kt"}""")),
        7L to out(OutputContent.Text("All done. The report builder is wired in.")),
    )

    @Test
    fun theReportCarriesTheSessionFacts() {
        val md = sessionReport(summary, log)
        assertTrue("wire the report export" in md, "title")
        assertTrue("personal/reins" in md, "project")
        assertTrue("~tyr" in md, "host")
        assertTrue("Opus 5.5" in md, "model (labelled): was\n$md")
        // duration 1h 2m 5s
        assertTrue("1:02:05" in md, "duration: was\n$md")
        // files touched: basenames of Edit/Write/MultiEdit, distinct, not Read
        assertTrue("Foo.kt" in md, "Foo.kt touched")
        assertTrue("Bar.kt" in md, "Bar.kt touched")
        assertTrue("Baz.kt" !in md, "Read file must not be listed as touched: was\n$md")
        assertTrue(md.split("Foo.kt").size - 1 == 1, "Foo.kt listed once (deduped): was\n$md")
        // final assistant message
        assertTrue("All done. The report builder is wired in." in md, "final message")
    }
}
