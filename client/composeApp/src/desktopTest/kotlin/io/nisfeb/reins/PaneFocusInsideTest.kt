package io.nisfeb.reins

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.SplitDir
import io.nisfeb.reins.ui.WorkspaceState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/**
 * Typing into a dimmed pane brings it back: a field inside an unfocused pane
 * taking keyboard focus makes that pane the workspace's focus, and says so
 * through onPaneFocusInside so the app leaves the cursor where it is.
 */
@OptIn(ExperimentalTestApi::class)
class PaneFocusInsideTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val a = Sid("~zod", "0v1.aaaaa")
    private val b = Sid("~zod", "0v1.bbbbb")

    @Test
    fun focusingAFieldInADimmedPaneFocusesThatPane() = runComposeUiTest {
        var current = WorkspaceState().open(a).open(b, SplitDir.Vertical).focus(a)
        var inside: Sid? = null
        setContent {
            var ws by remember { mutableStateOf(current) }
            DesktopShell(
                workspace = ws, onWorkspace = { ws = it; current = it },
                onPaneFocusInside = { inside = it },
                paneOpen = false, onTogglePane = {},
                sidePaneWidth = 320f, onSidePaneWidth = {},
                listSessions = emptyList(),
                onOpenSession = {}, onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { it.key }, projectOf = { null },
                waiting = { false }, preview = { null },
                problem = null, onClearProblem = {}, search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = { s -> BasicTextField("", {}, Modifier.testTag("field-${s.key}")) },
            )
        }
        waitForIdle()
        assertEquals(a, current.focused)

        onNodeWithTag("field-${b.key}").requestFocus()
        waitForIdle()
        assertEquals(b, current.focused)
        assertEquals(b, inside)

        // focus moving within the already focused pane changes nothing
        inside = null
        onNodeWithTag("field-${b.key}").requestFocus()
        waitForIdle()
        assertEquals(null, inside)
    }
}
