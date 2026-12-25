package io.nisfeb.reins

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.ui.DiffCount
import io.nisfeb.reins.ui.sessionDiffCount
import io.nisfeb.reins.ui.toolSentence
import io.nisfeb.reins.ui.toolsSummary
import kotlin.test.Test
import kotlin.test.assertEquals

class ToolLinesTest {
    private fun read(f: String) = "Read" to """{"file_path":"$f"}"""
    private fun edit(f: String) = "Edit" to """{"file_path":"$f"}"""
    private val grep = "Grep" to """{"pattern":"TODO"}"""
    private val bash = "Bash" to """{"command":"ls\n-la"}"""

    @Test
    fun oneCallIsASentence() {
        assertEquals("Read /a.kt", toolSentence("Read", read("/a.kt").second))
        assertEquals("Changed /a.kt", toolSentence("Edit", edit("/a.kt").second))
        assertEquals("Ran a command: ls -la", toolSentence("Bash", bash.second))
        assertEquals("Searched for TODO", toolSentence("Grep", grep.second))
        assertEquals("Used TodoWrite", toolSentence("TodoWrite", """{"todos":[]}"""))
        assertEquals("Used lattice memory recall: x", toolSentence("mcp__lattice__memory_recall", """{"query":"x"}"""))
        assertEquals("Ran a command: ls", toolSentence("Bash", "ls"))   // an old log
        assertEquals("Ran a command: " + "x".repeat(79) + "…", toolSentence("Bash", """{"command":"${"x".repeat(200)}"}"""))
    }

    @Test
    fun aRunOfCallsAddsUp() {
        assertEquals("Ran a command: ls -la", toolsSummary(listOf(bash)))
        // the same file twice is one file
        assertEquals("Read 2 files, searched twice", toolsSummary(listOf(read("/a"), grep, read("/b"), read("/a"), grep)))
        assertEquals("Read 1 file, changed 2, ran 2 commands", toolsSummary(listOf(read("/a"), edit("/a"), edit("/b"), bash, bash)))
        assertEquals("Ran a command, changed 1 file", toolsSummary(listOf(bash, edit("/a"))))
        assertEquals("Used 2 other tools", toolsSummary(listOf("A" to "{}", "B" to "{}")))
    }

    @Test
    fun theCountIsTheSessionsOwnEditsThatWorked() {
        fun out(c: OutputContent) = SessionEvent.Output(c)
        val log = listOf(
            0L to out(OutputContent.Tool("t1", "Edit", "{}", diff = "--- a\n+++ b\n@@ -1 +1,2 @@\n-old\n+new\n+more")),
            1L to out(OutputContent.ToolResult("t1", true, "ok", truncated = false)),
            2L to out(OutputContent.Tool("t2", "Edit", "{}", diff = "+refused")),
            3L to out(OutputContent.ToolResult("t2", false, "no", truncated = false)),
            4L to out(OutputContent.Tool("t3", "Bash", "{}")),
        )
        assertEquals(DiffCount(2, 1), sessionDiffCount(log))
        assertEquals(DiffCount(0, 0), sessionDiffCount(emptyList()))
    }
}
