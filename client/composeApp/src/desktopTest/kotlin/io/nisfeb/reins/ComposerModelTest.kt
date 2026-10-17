package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Test
import kotlin.test.assertEquals

/** The composer's /model picks the model the way the top bar's chip does: quietly where the desks can. */
@OptIn(ExperimentalTestApi::class)
class ComposerModelTest {
    private val st = SessionUiState(log = listOf(0L to SessionEvent.Output(OutputContent.Mode("default"))), mode = "default")

    @Test
    fun slashModelSwitchesQuietly() = runDesktopComposeUiTest(width = 1000, height = 800) {
        val sent = mutableListOf<String>(); val picked = mutableListOf<String>()
        setContent { SessionScreen("t", st, { sent += it }, { _, _ -> }, {}, {}, onSetModel = { picked += it }) }
        onNode(hasSetTextAction()).performTextInput("/model")
        onNodeWithContentDescription("Send").performClick()
        onNodeWithText("Opus 5.5").performClick()
        assertEquals(listOf("claude-opus-5-5"), picked)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun withoutAQuietSwitchItSendsTheCommand() = runDesktopComposeUiTest(width = 1000, height = 800) {
        val sent = mutableListOf<String>()
        setContent { SessionScreen("t", st, { sent += it }, { _, _ -> }, {}, {}) }
        onNode(hasSetTextAction()).performTextInput("/model")
        onNodeWithContentDescription("Send").performClick()
        onNodeWithText("Opus 5.5").performClick()
        assertEquals(listOf("/model claude-opus-5-5"), sent)
    }
}
