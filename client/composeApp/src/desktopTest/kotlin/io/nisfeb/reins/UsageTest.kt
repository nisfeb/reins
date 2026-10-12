package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.UsageTotals
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.reins.sessionUsage
import io.nisfeb.reins.reins.statusLine
import io.nisfeb.reins.reins.usageLabel
import io.nisfeb.reins.ui.SessionScreen
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class UsageTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun output(content: String) = parseEvent(buildJsonObject { put("type", "output"); put("content", content) })

    @Test
    fun usageBlockParses() {
        assertEquals(SessionEvent.Output(OutputContent.Usage(100, 50, 25, 0.12)),
            output("""{"usage":{"inputTokens":100,"outputTokens":50,"cacheRead":25,"costUsd":0.12}}"""))
        assertEquals(SessionEvent.Output(OutputContent.Usage(20, 10, 0, null)),
            output("""{"usage":{"inputTokens":20,"outputTokens":10,"cacheRead":0}}"""))
    }

    @Test
    fun aSessionSumsItsTurns() {
        val log = listOf(
            0L to SessionEvent.Output(OutputContent.Usage(1000, 200, 5000, 0.25)),
            1L to SessionEvent.Output(OutputContent.Text("hi")),
            2L to SessionEvent.Output(OutputContent.Usage(10, 20, 0, 0.06)),
        )
        assertEquals(UsageTotals(6230, 0.31), sessionUsage(log))
        assertNull(sessionUsage(listOf(0L to SessionEvent.Output(OutputContent.Text("x")))))
    }

    @Test
    fun tokensWithoutCostShowTokensOnly() {
        val log = listOf(0L to SessionEvent.Output(OutputContent.Usage(20, 10, 0, null)))
        assertEquals(UsageTotals(30, null), sessionUsage(log))
        assertEquals("30 tok", usageLabel(UsageTotals(30, null)))
    }

    @Test
    fun labelsAreShort() {
        assertEquals("12.4k tok · $0.31", usageLabel(UsageTotals(12_430, 0.3149)))
        assertEquals("1.2M tok · $12.00", usageLabel(UsageTotals(1_234_567, 12.0)))
        assertEquals("999 tok · $0.00", usageLabel(UsageTotals(999, 0.001)))
    }

    @Test
    fun statusLineAddsUsage() {
        assertEquals("running · 30 tok", statusLine("running", UsageTotals(30, null)))
        assertEquals("running", statusLine("running", null))
        assertEquals("30 tok", statusLine("", UsageTotals(30, null)))
    }

    @Test
    fun theScreenShowsUsageInTheStatusLineNotTheTranscript() = runComposeUiTest {
        val state = SessionUiState(status = "running", log = listOf(
            0L to SessionEvent.Output(OutputContent.Usage(12_000, 400, 0, 0.31)),
        ))
        setContent { SessionScreen("t", state, {}, { _, _ -> }, {}, {}) }
        onNodeWithText("running · 12.4k tok · $0.31").assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("usage", substring = true).fetchSemanticsNodes().size)
    }
}
