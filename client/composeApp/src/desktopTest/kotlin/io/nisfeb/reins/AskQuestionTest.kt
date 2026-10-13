package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.Question
import io.nisfeb.reins.ui.QuestionOption
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.answerFor
import io.nisfeb.reins.ui.answersReqId
import io.nisfeb.reins.ui.canAllowAlways
import io.nisfeb.reins.ui.canAnswer
import io.nisfeb.reins.ui.parseQuestions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalEncodingApi::class)
class AskQuestionTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val input = """{"questions":[
        {"question":"What's goofy about the legend?","header":"Legend","multiSelect":true,
         "options":[{"label":"Cramped spacing","description":"uneven gaps"},{"label":"Symbols look wrong","description":"glyphs off"}]},
        {"question":"Which fix first?","header":"Order","multiSelect":false,
         "options":[{"label":"Spacing","description":""},{"label":"Symbols","description":""}]}]}"""

    @Test
    fun questionsParse() {
        val qs = parseQuestions(input)!!
        assertEquals(2, qs.size)
        assertEquals(Question("What's goofy about the legend?", "Legend",
            listOf(QuestionOption("Cramped spacing", "uneven gaps"), QuestionOption("Symbols look wrong", "glyphs off")), true), qs[0])
        assertNull(parseQuestions("""{"questions":[]}"""))
        assertNull(parseQuestions("""{"command":"ls"}"""))
    }

    @Test
    fun answersFollowTheSdk() {
        val q = parseQuestions(input)!!
        assertEquals("Cramped spacing, Symbols look wrong", answerFor(q[0], setOf("Symbols look wrong", "Cramped spacing"), ""))
        assertEquals("Spacing", answerFor(q[1], setOf("Spacing"), ""))
        assertEquals("Something else", answerFor(q[1], setOf("Spacing"), " Something else "))
        assertEquals("Cramped spacing, colours", answerFor(q[0], setOf("Cramped spacing"), "colours"))
        assertNull(answerFor(q[1], emptySet(), " "))
    }

    @Test
    fun theAnswerRidesTheReqIdAsBase64UrlJson() {
        val id = answersReqId("perm-2+answers", mapOf("Which fix first?" to "Spacing"))!!
        assertTrue(id.startsWith("perm-2+answers:answers:"))
        val json = Base64.UrlSafe.decode(id.substringAfter(":answers:")).decodeToString()
        assertEquals("Spacing", (Json.parseToJsonElement(json) as JsonObject)["Which fix first?"]!!.jsonPrimitive.content)
        assertNull(answersReqId("perm-2+answers", mapOf("q" to "x".repeat(9000))))   // over the 8 KB cap
    }

    @Test
    fun offersAreTokensOnTheReqId() {
        assertTrue(canAnswer("perm-1+answers"))
        assertTrue(canAnswer("perm-1+always+answers"))
        assertTrue(canAllowAlways("perm-1+always+answers"))
        assertTrue(!canAnswer("perm-1+always"))
    }

    @Test
    fun theQuestionCardAnswersAndSkips() = runComposeUiTest {
        val answers = mutableListOf<Pair<String, Boolean>>()
        val req = SessionEvent.PermissionRequest("perm-1+answers", "AskUserQuestion", input)
        setContent {
            SessionScreen("t", SessionUiState(log = listOf(0L to req), pendingPermission = req), {},
                { id, ok -> answers.add(id to ok) }, {}, {})
        }
        onNodeWithText("Legend").assertIsDisplayed()
        onNodeWithText("What's goofy about the legend?").assertIsDisplayed()
        onNodeWithText("uneven gaps").assertIsDisplayed()
        onNodeWithText("Submit").assertIsNotEnabled()
        onNodeWithText("Cramped spacing").performClick()
        onNodeWithText("Symbols look wrong").performClick()
        onNodeWithText("Symbols").performClick()
        onNodeWithText("Spacing").performClick()     // single choice: replaces Symbols
        onNodeWithText("Submit").assertIsEnabled()
        onNodeWithText("Submit").performClick()
        val (id, ok) = answers.single()
        assertTrue(ok)
        val json = Json.parseToJsonElement(Base64.UrlSafe.decode(id.substringAfter(":answers:")).decodeToString()) as JsonObject
        assertEquals("Cramped spacing, Symbols look wrong", json["What's goofy about the legend?"]!!.jsonPrimitive.content)
        assertEquals("Spacing", json["Which fix first?"]!!.jsonPrimitive.content)
    }

    @Test
    fun otherTextAndSkip() = runComposeUiTest {
        val answers = mutableListOf<Pair<String, Boolean>>()
        val one = """{"questions":[{"question":"Which?","header":"Pick","multiSelect":false,"options":[{"label":"A","description":""},{"label":"B","description":""}]}]}"""
        val req = SessionEvent.PermissionRequest("perm-1+answers", "AskUserQuestion", one)
        setContent {
            SessionScreen("t", SessionUiState(log = listOf(0L to req), pendingPermission = req), {},
                { id, ok -> answers.add(id to ok) }, {}, {})
        }
        onNode(hasSetTextAction() and hasContentDescription("Other")).performTextInput("neither")
        onNodeWithText("Submit").performClick()
        val json = Json.parseToJsonElement(Base64.UrlSafe.decode(answers.single().first.substringAfter(":answers:")).decodeToString()) as JsonObject
        assertEquals("neither", json["Which?"]!!.jsonPrimitive.content)
    }

    @Test
    fun skipDenies() = runComposeUiTest {
        val answers = mutableListOf<Pair<String, Boolean>>()
        val req = SessionEvent.PermissionRequest("perm-1+answers", "AskUserQuestion", input)
        setContent {
            SessionScreen("t", SessionUiState(log = listOf(0L to req), pendingPermission = req), {},
                { id, ok -> answers.add(id to ok) }, {}, {})
        }
        onNodeWithText("Skip").performClick()
        assertEquals(listOf("perm-1+answers" to false), answers)
    }

    @Test
    fun anOlderHarnessGetsTheReadablePromptNotTheCard() = runComposeUiTest {
        val req = SessionEvent.PermissionRequest("perm-1", "AskUserQuestion", input)
        setContent { SessionScreen("t", SessionUiState(log = listOf(0L to req), pendingPermission = req), {}, { _, _ -> }, {}, {}) }
        onNodeWithText("Submit").assertDoesNotExist()
        assertEquals(0, onAllNodesWithText("\"questions\"", substring = true).fetchSemanticsNodes().size)
        onNodeWithText("? Ask you: What's goofy about the legend?").assertIsDisplayed()
    }

    @Test
    fun overTheCapSubmitIsDisabledAndSaysWhy() = runComposeUiTest {
        val one = """{"questions":[{"question":"Which?","header":"Pick","multiSelect":false,"options":[{"label":"A","description":""},{"label":"B","description":""}]}]}"""
        val req = SessionEvent.PermissionRequest("perm-1+answers", "AskUserQuestion", one)
        setContent { SessionScreen("t", SessionUiState(log = listOf(0L to req), pendingPermission = req), {}, { _, _ -> }, {}, {}) }
        onNode(hasSetTextAction() and hasContentDescription("Other")).performTextInput("z".repeat(9000))
        onNodeWithText("Submit").assertIsNotEnabled()
        onNodeWithText("answers are over the 8 KB limit", substring = true).assertExists()
    }

    @Test
    fun longQuestionTextIsClipped() {
        val q = parseQuestions("""{"questions":[{"question":"${"q".repeat(3000)}","header":"H","multiSelect":false,"options":[]}]}""")!!
        assertTrue(q[0].question.length <= 2001)
    }
}
