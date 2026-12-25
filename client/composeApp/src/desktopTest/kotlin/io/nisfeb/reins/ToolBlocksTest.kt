package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.reins.DiffLine
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.reins.diffLineKind
import io.nisfeb.reins.ui.toolHeader
import io.nisfeb.reins.ui.toolResults
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ToolBlocksTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun output(content: String) = parseEvent(buildJsonObject {
        put("type", "output"); put("content", content)
    })

    @Test
    fun toolBlockParses() {
        val ev = output("""{"tool":{"id":"t1","name":"Edit","input":{"file_path":"/a.kt"},"diff":"@@ -1,1 +1,1 @@\n-a\n+b"}}""")
        assertEquals(SessionEvent.Output(OutputContent.Tool("t1", "Edit", """{"file_path":"/a.kt"}""",
            "@@ -1,1 +1,1 @@\n-a\n+b", false)), ev)
    }

    @Test
    fun toolResultParses() {
        val ev = output("""{"toolResult":{"id":"t1","ok":false,"text":"boom","truncated":true}}""")
        assertEquals(SessionEvent.Output(OutputContent.ToolResult("t1", false, "boom", true)), ev)
    }

    @Test
    fun malformedToolBlocksStayRaw() {
        assertEquals(SessionEvent.Output(OutputContent.Raw("""{"tool":{"name":"x"}}""")), output("""{"tool":{"name":"x"}}"""))
        assertEquals(SessionEvent.Output(OutputContent.Raw("""{"toolResult":{"id":"x"}}""")), output("""{"toolResult":{"id":"x"}}"""))
    }

    @Test
    fun headerNamesTheToolAndItsMainArgument() {
        assertEquals("● Edit /src/a.kt", toolHeader("Edit", """{"file_path":"/src/a.kt","old_string":"x"}"""))
        assertEquals("● Bash ls -la", toolHeader("Bash", """{"command":"ls\n-la"}"""))
        assertEquals("● Grep TODO", toolHeader("Grep", """{"pattern":"TODO"}"""))
        assertEquals("● TodoWrite", toolHeader("TodoWrite", """{"todos":[]}"""))
        assertEquals("● Bash " + "x".repeat(79) + "…", toolHeader("Bash", """{"command":"${"x".repeat(200)}"}"""))
    }

    @Test
    fun diffLinesAreClassified() {
        assertEquals(listOf(DiffLine.Hunk, DiffLine.Removed, DiffLine.Added, DiffLine.Context),
            listOf("@@ -1 +1 @@", "-a", "+b", " c").map(::diffLineKind))
    }

    @Test
    fun resultsAreFoldedByToolId() {
        val r = OutputContent.ToolResult("t1", true, "ok", false)
        val log = listOf(0L to SessionEvent.Output(OutputContent.Tool("t1", "Bash", "{}")), 1L to SessionEvent.Output(r))
        assertEquals(mapOf("t1" to r), toolResults(log))
    }

    private fun stateOf(vararg c: OutputContent) =
        SessionUiState(log = c.mapIndexed { i, x -> i.toLong() to SessionEvent.Output(x) })

    @Test
    fun aToolLineIsCollapsedUntilClicked() = runComposeUiTest {
        setContent {
            SessionScreen("t", stateOf(
                OutputContent.Tool("t1", "Bash", """{"command":"ls"}"""),
                OutputContent.ToolResult("t1", true, "file-a\nfile-b", false),
            ), {}, { _, _ -> }, {}, {})
        }
        onNodeWithText("Ran a command: ls").assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("file-a", substring = true).fetchSemanticsNodes().size)
        onNodeWithText("Ran a command: ls").performClick()
        onNodeWithText("file-a", substring = true).assertIsDisplayed()
    }

    @Test
    fun aShortEditShowsItsDiffAndFolds() = runComposeUiTest {
        setContent {
            SessionScreen("t", stateOf(
                OutputContent.Tool("t1", "Edit", """{"file_path":"/a.kt"}""", "@@ -1,1 +1,1 @@\n-old line\n+new line"),
            ), {}, { _, _ -> }, {}, {})
        }
        onNodeWithText("-old line").assertIsDisplayed()
        onNodeWithText("+new line").assertIsDisplayed()
        onNodeWithText("/a.kt").performClick()
        assertEquals(0, onAllNodesWithText("+new line").fetchSemanticsNodes().size)
    }

    @Test
    fun oldToolUseLinesReadTheSame() = runComposeUiTest {
        setContent { SessionScreen("t", stateOf(OutputContent.ToolUse("Bash", "ls")), {}, { _, _ -> }, {}, {}) }
        onNodeWithText("Ran a command: ls").assertIsDisplayed()
    }

    @Test
    fun aRunOfToolsIsOneLineOverItsCalls() = runComposeUiTest {
        setContent {
            SessionScreen("t", stateOf(
                OutputContent.Tool("t1", "Read", """{"file_path":"/a.kt"}"""), OutputContent.ToolResult("t1", true, "aa", false),
                OutputContent.Tool("t2", "Bash", """{"command":"ls"}"""), OutputContent.ToolResult("t2", false, "no such file", false),
            ), {}, { _, _ -> }, {}, {})
        }
        onNodeWithText("Read 1 file, ran a command").assertIsDisplayed()
        onNodeWithText("1 failed").assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("Ran a command: ls").fetchSemanticsNodes().size)
        onNodeWithText("Read 1 file, ran a command").performClick()
        onNodeWithText("Ran a command: ls").performClick()
        onNodeWithText("no such file").assertIsDisplayed()
    }
}
