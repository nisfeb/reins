package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.ToolPrompt
import io.nisfeb.reins.ui.relPath
import io.nisfeb.reins.ui.toolPrompt
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ToolPromptTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val cwd = "/home/u/proj"

    @Test
    fun bashShowsTheCommandAndWhy() {
        assertEquals(ToolPrompt("Run a command", code = "npm test", note = "Run the tests"),
            toolPrompt("Bash", """{"command":"npm test","description":"Run the tests"}""", cwd))
    }

    @Test
    fun editShowsTheRelativePathAndADiff() {
        val p = toolPrompt("Edit", """{"file_path":"/home/u/proj/src/a.kt","old_string":"x\ny","new_string":"x\nz"}""", cwd)
        assertEquals("Edit src/a.kt", p.title)
        assertEquals("-x\n-y\n+x\n+z", p.diff)
        // the harness's diff, when the log has it, wins
        val q = toolPrompt("Edit", """{"file_path":"/elsewhere/a.kt","old_string":"a","new_string":"b","__reins_diff":"@@ -1,1 +1,1 @@\n-a\n+b"}""", cwd)
        assertEquals("Edit /elsewhere/a.kt", q.title)
        assertEquals("@@ -1,1 +1,1 @@\n-a\n+b", q.diff)
    }

    @Test
    fun multiEditCountsItsEdits() {
        val p = toolPrompt("MultiEdit", """{"file_path":"/home/u/proj/b.kt","edits":[{"old_string":"a","new_string":"b"},{"old_string":"c","new_string":"d"}]}""", cwd)
        assertEquals("Edit b.kt (2 edits)", p.title)
        assertEquals("-a\n+b\n-c\n+d", p.diff)
    }

    @Test
    fun writeCountsLinesAndPreviews() {
        val p = toolPrompt("Write", """{"file_path":"/home/u/proj/n.txt","content":"one\ntwo\nthree\n"}""", cwd)
        assertEquals("Write n.txt (3 lines)", p.title)
        assertEquals("one\ntwo\nthree\n", p.preview)
        assertNull(p.diff); assertNull(p.note)
    }

    @Test
    fun writeOverAFileShowsTheChangeOrSaysItCannot() {
        fun write(extra: String) = toolPrompt("Write", """{"file_path":"/home/u/proj/n.txt","content":"one\n"$extra}""", cwd)
        val p = write(""","__reins_diff":"@@ -1,1 +1,1 @@\n-old\n+one","__reins_replaces":"diff"""")
        assertEquals("@@ -1,1 +1,1 @@\n-old\n+one", p.diff)
        assertEquals("Replaces the file already there.", p.note)
        assertEquals("one\n", p.preview)
        assertEquals(false, p.diffTruncated)
        assertEquals(true, write(""","__reins_diff":"+one","__reins_diffTruncated":true,"__reins_replaces":"diff"""").diffTruncated)
        assertEquals("Replaces the file already there. No line changes.", write(""","__reins_diff":"","__reins_replaces":"diff"""").note)
        // its text could not be read: the all-added diff would read as a new file
        val u = write(""","__reins_diff":"+one","__reins_replaces":"unread"""")
        assertNull(u.diff)
        assertEquals("Replaces the file already there. Its current content could not be shown.", u.note)
        // a new file, whose diff an older or newer harness sends alike
        val n = write(""","__reins_diff":"+one"""")
        assertNull(n.diff); assertNull(n.note)
    }

    @Test
    fun readersAndSearchers() {
        assertEquals("Read src/a.kt", toolPrompt("Read", """{"file_path":"/home/u/proj/src/a.kt"}""", cwd).title)
        assertEquals("Search for TODO in src", toolPrompt("Grep", """{"pattern":"TODO","path":"/home/u/proj/src"}""", cwd).title)
        assertEquals("Search for **/*.kt", toolPrompt("Glob", """{"pattern":"**/*.kt"}""", cwd).title)
        assertEquals("List /tmp", toolPrompt("LS", """{"path":"/tmp"}""", cwd).title)
    }

    @Test
    fun webAndAgents() {
        assertEquals(ToolPrompt("Fetch https://x.io", note = "summarize it"),
            toolPrompt("WebFetch", """{"url":"https://x.io","prompt":"summarize it"}""", cwd))
        assertEquals("Search the web for kotlin flows", toolPrompt("WebSearch", """{"query":"kotlin flows"}""", cwd).title)
        val a = toolPrompt("Task", """{"description":"Find the bug","subagent_type":"Explore","prompt":"look around"}""", cwd)
        assertEquals("Run an agent: Find the bug", a.title)
        assertEquals("look around", a.preview)
        assertEquals("Run an agent: Find it", toolPrompt("Agent", """{"description":"Find it"}""", cwd).title)
    }

    @Test
    fun mcpToolsNameTheServerAndListArgs() {
        assertEquals(ToolPrompt("ricsul · call_tool", lines = listOf("name: echo", "args: {\"a\":1}")),
            toolPrompt("mcp__ricsul__call_tool", """{"name":"echo","args":{"a":1}}""", cwd))
    }

    @Test
    fun anythingElseIsKeyValueLinesNeverJson() {
        val p = toolPrompt("NotebookEdit", """{"notebook_path":"/home/u/proj/a.ipynb","new_source":"${"x".repeat(300)}","cell":3,"flag":true,"tags":["a","b"]}""", cwd)
        assertEquals("NotebookEdit", p.title)
        assertEquals("notebook_path: /home/u/proj/a.ipynb", p.lines[0])
        assertTrue(p.lines[1].startsWith("new_source: xxx") && p.lines[1].endsWith("…") && p.lines[1].length <= 214)
        assertEquals(listOf("cell: 3", "flag: true", "tags: [\"a\",\"b\"]"), p.lines.drop(2))
        // not even an object: shown as it came, clipped
        assertEquals(ToolPrompt("Odd", lines = listOf("oops")), toolPrompt("Odd", "oops", cwd))
    }

    @Test
    fun pathsOutsideTheCwdStayAbsolute() {
        assertEquals("a/b", relPath("/w/a/b", "/w"))
        assertEquals("/w2/a", relPath("/w2/a", "/w"))
        assertEquals("/w/a", relPath("/w/a", ""))
    }

    @Test
    fun theRequestCarriesItsOwnDiffNeverTheLogs() {
        // the parent edited a.kt earlier; a subagent now asks to edit it differently
        val parentLog = listOf(0L to SessionEvent.Output(OutputContent.Tool("t1", "Edit", """{"file_path":"/w/a.kt"}""", "@@ parent\n-p\n+q")))
        val req = SessionEvent.PermissionRequest("p", "Edit",
            """{"file_path":"/w/a.kt","old_string":"s","new_string":"t","__reins_diff":"@@ -1,1 +1,1 @@\n-s\n+t"}""")
        assertEquals("@@ -1,1 +1,1 @@\n-s\n+t", toolPrompt(req.tool, req.input, "/w").diff)
        // no diff in the request (an older harness): its own old and new strings
        assertEquals("-s\n+t", toolPrompt("Edit", """{"file_path":"/w/a.kt","old_string":"s","new_string":"t"}""", "/w").diff)
        assertTrue(parentLog.isNotEmpty())
    }

    @Test
    fun reservedKeysAndLongTextAreKeptOut() {
        val p = toolPrompt("Mystery", """{"a":"b","__reins_diff":"@@ x","__reins_diffTruncated":true}""", cwd)
        assertEquals(listOf("a: b"), p.lines)
        val bash = toolPrompt("Bash", """{"command":"${"y".repeat(3000)}"}""", cwd)
        assertTrue(bash.code!!.length <= 2001 && bash.code!!.endsWith("…"))
        val read = toolPrompt("Read", """{"file_path":"/${"d".repeat(3000)}"}""", cwd)
        assertTrue(read.title.length <= 2001)
    }

    @Test
    fun thePromptRendersReadably() = runComposeUiTest {
        val req = SessionEvent.PermissionRequest("perm-1", "Bash", """{"command":"rm -rf build","description":"Clean"}""")
        setContent { SessionScreen("t", SessionUiState(log = listOf(0L to req), pendingPermission = req), {}, { _, _ -> }, {}, {}) }
        onNodeWithText("Run this command?").assertIsDisplayed()
        onNodeWithText("rm -rf build").assertIsDisplayed()
        onNodeWithText("Clean").assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("\"command\"", substring = true).fetchSemanticsNodes().size)
    }
}
