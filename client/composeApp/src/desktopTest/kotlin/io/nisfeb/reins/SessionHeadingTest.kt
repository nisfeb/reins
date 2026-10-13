package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.sessionProject
import io.nisfeb.reins.reins.sessionSubtitle
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SessionHeadingTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun theProjectComesFromTheSummaryThenStartThenCwd() {
        assertEquals("personal/reins", sessionProject("personal/reins", "other", "/x/y", "fallback"))
        assertEquals("other", sessionProject("", "other", "/x/y", "fallback"))
        assertEquals("personal/mud", sessionProject(null, null, "/home/u/software/personal/mud/", "fallback"))
        assertEquals("tmp", sessionProject(null, "", "/tmp", "fallback"))
        assertEquals("fallback", sessionProject(null, null, "", "fallback"))
    }

    @Test
    fun theSubtitleListsWhatIsKnown() {
        val comet = "~dozbud-ricsul-bilwyt-dozzod--nisfeb-mister-botter-dozzod"
        assertEquals("claude-code · ~dozbud--dozzod · work · opus", sessionSubtitle("claude-code", comet, "work", "opus"))
        assertEquals("claude-code · ~zod", sessionSubtitle("claude-code", "~zod", null, ""))
        assertEquals("~zod", sessionSubtitle(null, "~zod", null, null))
    }

    @Test
    fun theBarShowsProjectThenDetails() = runComposeUiTest {
        setContent {
            SessionScreen("personal/reins", SessionUiState(status = "running"), {}, { _, _ -> }, {}, {},
                subtitle = "claude-code · ~zod · work")
        }
        onNodeWithText("personal/reins").assertIsDisplayed()
        onNodeWithText("claude-code · ~zod · work · running").assertIsDisplayed()
    }
}
