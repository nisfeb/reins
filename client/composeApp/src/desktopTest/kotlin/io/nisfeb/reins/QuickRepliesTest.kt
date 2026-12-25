package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.alwaysAnswer
import io.nisfeb.reins.ui.canAllowAlways
import io.nisfeb.reins.ui.pendingQuestion
import io.nisfeb.reins.ui.quickReplies
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class QuickRepliesTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun numberedOptionsAfterAQuestion() {
        assertEquals(listOf("Rebase onto main", "Merge main in"),
            quickReplies("How should I update the branch?\n\n1. Rebase onto main\n2. **Merge** main in"))
        assertEquals(listOf("Keep it", "Drop it"), quickReplies("Options:\n1) Keep it\n2) Drop it\n\nWhich do you want?"))
    }

    @Test
    fun yesNoPrompts() {
        assertEquals(listOf("y", "n"), quickReplies("Shall I push the branch? (y/n)"))
        assertEquals(listOf("yes", "no"), quickReplies("Delete the old files [Yes/No]?"))
    }

    @Test
    fun noButtonsWithoutAQuestionOrOptions() {
        assertEquals(emptyList(), quickReplies("Changes made:\n1. Fixed the parser\n2. Added tests"))
        assertEquals(emptyList(), quickReplies("Should I go ahead?"))
        assertEquals(emptyList(), quickReplies("Pick one?\n1. Only one"))
        assertEquals(emptyList(), quickReplies("Which?\n1. a\n3. b"))
        // a summary list then an unrelated question: no option buttons
        assertEquals(emptyList(), quickReplies("Done:\n1. Fixed X\n2. Fixed Y\n\nWant me to commit?"))
        assertEquals(emptyList(), quickReplies("1. Fixed X\n2. Fixed Y\nWant me to commit?"))
        // a trailing question that names a choice still offers them
        assertEquals(listOf("a", "b"), quickReplies("1. a\n2. b\n\nWhich would you prefer?"))
        assertEquals(listOf("a", "b"), quickReplies("Plans:\n1. a\n2. b\nShould I do the first or the second?"))
        assertEquals(listOf("y", "n"), quickReplies("1. Fixed X\n2. Fixed Y\nCommit? (y/n)"))
        assertEquals(emptyList(), quickReplies(""))
    }

    @Test
    fun theQuestionIsTheLastThingTheAgentSaid() {
        val q = 0L to SessionEvent.Output(OutputContent.Text("Go? (y/n)"))
        val done = 1L to SessionEvent.Status("running", "turn done")
        val usage = 2L to SessionEvent.Output(OutputContent.Usage(1, 1, 0, null))
        assertEquals("Go? (y/n)", pendingQuestion(listOf(q, done, usage)))
        assertEquals(null, pendingQuestion(listOf(q, 3L to SessionEvent.Output(OutputContent.User("y")))))
        assertEquals(null, pendingQuestion(listOf(q, 3L to SessionEvent.Output(OutputContent.Tool("t", "Bash", "{}")))))
    }

    @Test
    fun allowAlwaysRidesTheReqId() {
        assertTrue(canAllowAlways("perm-3+always"))
        assertFalse(canAllowAlways("perm-3"))
        assertEquals("perm-3+always:always", alwaysAnswer("perm-3+always"))
    }

    @Test
    fun optionButtonsSendTheirText() = runComposeUiTest {
        val sent = mutableListOf<String>()
        val st = SessionUiState(log = listOf(0L to SessionEvent.Output(OutputContent.Text("Which?\n1. Alpha\n2. Beta"))))
        setContent { SessionScreen("t", st, { sent.add(it) }, { _, _ -> }, {}, {}) }
        onNode(hasText("Beta") and hasClickAction()).performClick()
        assertEquals(listOf("Beta"), sent)
    }

    @Test
    fun allowAlwaysShowsOnlyWhenOffered() = runComposeUiTest {
        val answers = mutableListOf<Pair<String, Boolean>>()
        val req = SessionEvent.PermissionRequest("perm-1+always", "Bash", "{}")
        setContent {
            SessionScreen("t", SessionUiState(log = listOf(0L to req), pendingPermission = req), {},
                { id, ok -> answers.add(id to ok) }, {}, {})
        }
        onNodeWithText("Always allow…").performClick()
        assertEquals(0, answers.size)   // it asks first
        onNodeWithText("Always allow").performClick()
        assertEquals(listOf("perm-1+always:always" to true), answers)
    }

    @Test
    fun noAllowAlwaysWhenNotOffered() = runComposeUiTest {
        val req = SessionEvent.PermissionRequest("perm-1", "Bash", "{}")
        setContent { SessionScreen("t", SessionUiState(log = listOf(0L to req), pendingPermission = req), {}, { _, _ -> }, {}, {}) }
        onNodeWithText("Always allow…").assertDoesNotExist()
    }
}
