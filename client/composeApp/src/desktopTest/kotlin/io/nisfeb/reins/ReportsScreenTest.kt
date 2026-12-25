package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.ErrorReport
import io.nisfeb.reins.ui.ReportsScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ReportsScreenTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun reportsListExpandSendAndClear() = runComposeUiTest {
        val newest = ErrorReport(2_000, "0.2.8", "desktop", "crash", "uncaught on main", "Boom: newest", "java.lang.RuntimeException: Boom\n\tat A.b(A.kt:1)")
        val older = ErrorReport(1_000, "0.2.8", "desktop", "refused", "end", "end rejected by the host", "")
        val sent = mutableListOf<List<ErrorReport>>()
        var cleared = 0
        setContent {
            ReportsScreen(listOf(newest, older), onSend = { sent += it }, onClear = { cleared++ })
        }
        val titles = onAllNodesWithText("Boom: newest", substring = true).fetchSemanticsNodes()
        assertEquals(1, titles.size)
        onNodeWithText("at A.b(A.kt:1)", substring = true).assertDoesNotExist()
        onNodeWithText("Boom: newest", substring = true).performClick()
        onNodeWithText("at A.b(A.kt:1)", substring = true).assertExists()
        onAllNodesWithText("Send to Claude")[0].performClick()
        assertEquals(listOf(listOf(newest)), sent)
        onNodeWithText("Send all").performClick()
        assertEquals(listOf(newest, older), sent.last())
        onNodeWithText("Clear").performClick()
        assertEquals(1, cleared)
    }

    @Test
    fun diagnosticsCanBeCopiedWithNoReports() = runComposeUiTest {
        var copied = 0
        setContent { ReportsScreen(emptyList(), {}, {}, onCopyDiagnostics = { copied++ }) }
        onNodeWithText("Copy diagnostics").performClick()
        assertEquals(1, copied)
    }
}
