package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.latestStatusDetail
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.searchText
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/** Signal-only statuses and spend blocks an older desk logs never show. */
@OptIn(ExperimentalTestApi::class)
class SignalStatusTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val log = listOf(
        1L to SessionEvent.Status("failed", "logged-out: Not logged in"),
        2L to SessionEvent.Status("running", "git"),
        3L to SessionEvent.Status("running", "needs-attention"),
        4L to SessionEvent.Output(OutputContent.Spend(250000, 6200)),
    )

    @Test
    fun aSpendBlockParsesToItsOwnKind() {
        assertEquals(SessionEvent.Output(OutputContent.Spend(250000, 6200)),
            parseEvent(buildJsonObject { put("type", "output"); put("content", """{"sessionSpend":{"usd":250000,"tokens":6200}}""") }))
    }

    @Test
    fun aLabelBlockParsesToItsOwnKind() {
        assertEquals(SessionEvent.Output(OutputContent.Label("task parking")),
            parseEvent(buildJsonObject { put("type", "output"); put("content", """{"sessionTitle":"task parking"}""") }))
    }

    @Test
    fun theLatestDetailSkipsSignals() {
        assertEquals("logged-out: Not logged in", latestStatusDetail(SessionUiState(log = log)))
        assertEquals(null, latestStatusDetail(SessionUiState(log = log.drop(1))))
    }

    @Test
    fun signalsSearchAsNothing() {
        assertEquals("", searchText(SessionEvent.Status("running", "git"), emptyMap(), emptySet()))
        assertEquals("", searchText(SessionEvent.Output(OutputContent.Spend(1, 2)), emptyMap(), emptySet()))
        assertEquals("· gitlab", searchText(SessionEvent.Status("running", "gitlab"), emptyMap(), emptySet()))
    }

    @Test
    fun signalsAndSpendShowNoLine() = runComposeUiTest {
        setContent { SessionScreen("t", SessionUiState(status = "running", log = log), {}, { _, _ -> }, {}, {}) }
        onNodeWithText("· logged-out: Not logged in").assertIsDisplayed()
        onAllNodesWithText("· git").assertCountEquals(0)
        onAllNodesWithText("· needs-attention").assertCountEquals(0)
        onAllNodesWithText("sessionSpend", substring = true).assertCountEquals(0)
    }
}
