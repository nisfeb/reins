package io.nisfeb.reins

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.ui.activityLabel
import io.nisfeb.reins.ui.toolActivityLabel
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The per-tool activity label (P1). [toolActivityLabel] is the pure
 * derivation reused by the working row and the fleet grid (F1); [activityLabel]
 * drives it from a session's log, giving "thinking" between tools and null
 * (idle) once the turn ends.
 */
class ActivityLabelTest {

    @Test
    fun toolLabelsPerTool() {
        assertEquals("editing a.kt", toolActivityLabel("Edit", mapOf("file_path" to "/src/a.kt")))
        assertEquals("editing b.kt", toolActivityLabel("Write", mapOf("file_path" to "/x/b.kt")))
        assertEquals("editing c.kt", toolActivityLabel("MultiEdit", mapOf("file_path" to "/c.kt")))
        assertEquals("running ls", toolActivityLabel("Bash", mapOf("command" to "ls -la /tmp")))
        assertEquals("reading d.kt", toolActivityLabel("Read", mapOf("file_path" to "/e/d.kt")))
        assertEquals("searching", toolActivityLabel("Grep", mapOf("pattern" to "TODO")))
        assertEquals("searching", toolActivityLabel("Glob", mapOf("pattern" to "**/*.kt")))
        assertEquals("fetching", toolActivityLabel("WebFetch", mapOf("url" to "https://x")))
        assertEquals("searching web", toolActivityLabel("WebSearch", mapOf("query" to "reins")))
    }

    @Test
    fun subagentPrefersDescription() {
        assertEquals("subagent: audit the diff",
            toolActivityLabel("Task", mapOf("subagent_type" to "code-review", "description" to "audit the diff")))
        assertEquals("subagent: code-review",
            toolActivityLabel("Task", mapOf("subagent_type" to "code-review")))
    }

    @Test
    fun mcpToolsAreHumanized() {
        assertEquals("lattice memory recall", toolActivityLabel("mcp__lattice__memory_recall", emptyMap()))
        assertEquals("gmail search threads", toolActivityLabel("mcp_gmail_search_threads", emptyMap()))
    }

    @Test
    fun unknownToolShowsItsName() {
        assertEquals("TodoWrite", toolActivityLabel("TodoWrite", mapOf("todos" to "[]")))
    }

    private fun tool(name: String, input: String) =
        SessionEvent.Output(OutputContent.Tool("t", name, input))

    private fun text(t: String) = SessionEvent.Output(OutputContent.Text(t))

    // The harness marks a turn's end as a running status whose detail starts "turn ".
    private fun turnEnd() = SessionEvent.Status("running", "turn ended")

    @Test
    fun labelFollowsTheLogAndClearsAtTurnEnd() {
        val steps = buildList {
            add(0L to tool("Read", """{"file_path":"/a.kt"}"""))
            add(1L to text("let me edit this"))
            add(2L to tool("Edit", """{"file_path":"/src/a.kt"}"""))
            add(3L to tool("mcp__lattice__memory_recall", "{}"))
            add(4L to turnEnd())
        }
        // at each prefix of the log, the derived label
        assertEquals("reading a.kt", activityLabel(steps.subList(0, 1)))
        assertEquals("thinking", activityLabel(steps.subList(0, 2)))
        assertEquals("editing a.kt", activityLabel(steps.subList(0, 3)))
        assertEquals("lattice memory recall", activityLabel(steps.subList(0, 4)))
        assertNull(activityLabel(steps))
    }

    @Test
    fun idleWhenNothingHasRun() {
        assertNull(activityLabel(emptyList()))
    }
}
