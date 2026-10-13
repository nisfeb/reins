package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.ui.SessionScreen
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NoteTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun aNoteBlockParses() {
        assertEquals(SessionEvent.Output(OutputContent.Note("resumed after harness restart")),
            parseEvent(buildJsonObject { put("type", "output"); put("content", """{"note":"resumed after harness restart"}""") }))
    }

    @Test
    fun aNoteShowsAsADimLine() = runComposeUiTest {
        val st = SessionUiState(status = "running", log = listOf(
            0L to SessionEvent.Status("failed", "lost on harness restart"),
            1L to SessionEvent.Status("running", ""),
            2L to SessionEvent.Output(OutputContent.Note("resumed after harness restart")),
        ))
        setContent { SessionScreen("t", st, {}, { _, _ -> }, {}, {}) }
        onNodeWithText("· resumed after harness restart").assertIsDisplayed()
    }
}
