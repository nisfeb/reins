package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.DetailRow
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.sessionMarkdown
import io.nisfeb.reins.ui.clipExport
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ShareOutTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val details = listOf(
        DetailRow("Project", "personal/reins"), DetailRow("Directory", "/w/reins", copyable = true),
        DetailRow("Machine", "~tyr"), DetailRow("Agent", "claude-code"), DetailRow("Account", "work"),
        DetailRow("Model", "opus"), DetailRow("Created", "2h ago · 2026-10-13 08:00"),
        DetailRow("Claude session", "c0ffee", copyable = true), DetailRow("Events", "9"),
    )
    private fun out(c: OutputContent) = SessionEvent.Output(c)
    private val log = listOf(
        0L to out(OutputContent.Raw("""{"claudeSession":"c0ffee"}""")),
        1L to out(OutputContent.User("fix the bug\nplease", images = 2)),
        2L to out(OutputContent.Text("The fix is in `a.kt`.")),
        3L to out(OutputContent.Tool("t1", "Edit", """{"file_path":"a.kt"}""", diff = "-old\n+new")),
        4L to out(OutputContent.ToolResult("t1", true, "ok", truncated = false)),
        5L to out(OutputContent.Tool("t2", "Bash", """{"command":"ls <dir>"}""")),
        6L to out(OutputContent.ToolResult("t2", false, "out with ``` fence", truncated = false)),
        7L to out(OutputContent.Usage(10, 2, 0, null)),
        8L to out(OutputContent.Mode("plan")),
        9L to out(OutputContent.Note("resumed after a restart")),
        10L to SessionEvent.Status("running", "turn done"),
    )

    @Test
    fun aSessionAsMarkdown() {
        val expected = """
# demo

- **Project:** personal/reins
- **Machine:** ~tyr
- **Agent:** claude-code
- **Account:** work
- **Model:** opus
- **Created:** 2h ago · 2026-10-13 08:00
- **Claude session:** c0ffee

---

## You

> fix the bug
> please

[image ×2]

The fix is in `a.kt`.

<details>
<summary>Edit a.kt</summary>

```json
{"file_path":"a.kt"}
```

```diff
-old
+new
```

Result:

```
ok
```

</details>

<details>
<summary>Bash ls &lt;dir&gt;</summary>

```json
{"command":"ls <dir>"}
```

Failed:

````
out with ``` fence
````

</details>

_mode: plan_

_resumed after a restart_
""".trimStart()
        assertEquals(expected, sessionMarkdown("demo", details, log))
    }

    @Test
    fun longToolOutputIsClipped() {
        val big = "x".repeat(5_000)
        val md = sessionMarkdown("t", emptyList(), listOf(
            0L to out(OutputContent.Tool("t", "Bash", "{}")), 1L to out(OutputContent.ToolResult("t", true, big, truncated = false))))
        assertTrue("… (clipped)" in md)
        assertTrue(md.length < 3_000)
    }

    @Test
    fun clippingNeverSplitsACharacter() {
        // a run of emoji (each a surrogate pair) across the clip point
        val s = "a" + "😀".repeat(1_500)
        val c = clipExport(s)
        val body = c.substringBefore("\n… (clipped)")
        assertTrue(body.isNotEmpty() && !Character.isHighSurrogate(body.last()), "ends mid-pair")
        assertEquals(body.codePoints().toArray().size * 2 - 1, body.length)
    }

    @Test
    fun theSheetAndTheMessageMenuOfferSharing() = runComposeUiTest {
        val state = SessionUiState(log = listOf(0L to out(OutputContent.Text("hello there"))), status = "running")
        setContent { SessionScreen("demo", state, {}, { _, _ -> }, {}, {}, details = details) }
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        onNodeWithText("Share").assertExists()
        onNodeWithText("Copy as Markdown").performClick() // close the menu
        onNodeWithContentDescription("Session details").performClick()
        onNodeWithText("Export or share").performClick()
        onNodeWithText("Copy as markdown").assertExists()
        onNodeWithText("Save as file").assertExists()
        onNodeWithText("Share session").assertExists()
    }

    @Test
    fun theSheetOffersToRepeatTheSessionWhereItCan() = runComposeUiTest {
        var asked = 0
        setContent { SessionScreen("demo", SessionUiState(status = "running"), {}, { _, _ -> }, {}, {}, details = details, onSchedule = { asked++ }) }
        onNodeWithContentDescription("Session details").performClick()
        onNodeWithText("Repeat on a schedule…").performClick()
        assertEquals(1, asked)
    }
}
