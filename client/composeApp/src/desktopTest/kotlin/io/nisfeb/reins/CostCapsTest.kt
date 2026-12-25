package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.capsLine
import io.nisfeb.reins.reins.claudeCaps
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.SessionScreen
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class CostCapsTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun claude(meta: String) = listOf(AgentDesc("claude-code", "claude-code", "Claude Code", meta))

    @Test
    fun capsComeFromTheClaudeAgentsMeta() {
        val c = claudeCaps(claude("""{"accounts":["a"],"caps":{"perDayUsd":5,"perSessionUsd":1,"todayUsd":1.234,"todayTokens":4200,"day":"2026-10-13"}}"""))!!
        assertEquals(5.0, c.perDayUsd)
        assertEquals(1.234, c.todayUsd)
        assertEquals("$1.23 of $5.00 today", capsLine(c))
        assertNull(claudeCaps(claude("""{"accounts":["a"]}""")))
        assertNull(claudeCaps(null))
        val tok = claudeCaps(claude("""{"caps":{"perDayTokens":100000,"todayUsd":0,"todayTokens":12400,"day":"d"}}"""))!!
        assertEquals("12.4k of 100.0k tokens today", capsLine(tok))
        val sessionOnly = claudeCaps(claude("""{"caps":{"perSessionUsd":1,"todayUsd":0.5,"todayTokens":0,"day":"d"}}"""))!!
        assertNull(capsLine(sessionOnly))   // no daily cap: nothing to say per day
    }

    @Test
    fun aRefusedNoteParsesWithItsAction() {
        val ev = parseEvent(buildJsonObject { put("type", "output"); put("content", """{"note":"over the daily cap","action":"override-cap"}""") })
        assertEquals(SessionEvent.Output(OutputContent.Note("over the daily cap", "override-cap")), ev)
    }

    @Test
    fun theSessionShowsTheDaysSpendAndOffersTheOverride() = runComposeUiTest {
        val sent = mutableListOf<String>()
        val st = SessionUiState(status = "running", log = listOf(
            0L to SessionEvent.Output(OutputContent.Note("over the daily cap ($5.12 of $5.00); send /override-cap to go on in this session", "override-cap")),
        ))
        setContent { SessionScreen("t", st, { sent.add(it) }, { _, _ -> }, {}, {}, capsLine = "$5.12 of $5.00 today", details = emptyList()) }
        onNodeWithText("Override cap").performClick()
        onNodeWithContentDescription("Session details").performClick()
        onNodeWithText("$5.12 of $5.00 today").assertIsDisplayed()
        assertEquals(listOf("/override-cap"), sent)
    }

    @Test
    fun aDeviceCardShowsItsSpend() = runComposeUiTest {
        mainClock.autoAdvance = false   // DevicesScreen polls forever
        setContent {
            DevicesScreen("~zod", listOf(Device("~nec", true, "up")), null, {}, onHarnessSettings = {},
                capsOf = { if (it == "~nec") "$1.23 of $5.00 today" else null })
        }
        onNodeWithTag("details:~nec").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithText("$1.23 of $5.00 today").assertExists()   // desktop: machines panel is the whole screen
    }
}
