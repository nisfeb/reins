package io.nisfeb.reins

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.QueuedMsg
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.LocalSpeech
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.Speech
import io.nisfeb.reins.ui.speechChunks
import io.nisfeb.reins.ui.speechText
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeSpeech(override val available: Boolean = true) : Speech {
    val said = mutableListOf<String>()
    var stopped = 0
    override val speaking = MutableStateFlow(false)
    override fun speak(text: String) { said.add(text); speaking.value = true }
    override fun enqueue(text: String) { said.add(text); speaking.value = true }
    override fun stop() { stopped++; speaking.value = false }
}

@OptIn(ExperimentalTestApi::class)
class SpeechTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun markdownBecomesPlainSpokenText() {
        assertEquals("Done. Two changes in MapPanel.tsx: the badge and the legend.",
            speechText("**Done.** Two changes in `MapPanel.tsx`: the [badge](http://x) and the _legend_."))
        assertEquals("Run this: Then commit.", speechText("Run this:\n\n```bash\nnpm test\n```\n\nThen commit."))
        assertEquals("Steps. one. two.", speechText("# Steps\n- one\n- two"))
    }

    @Test
    fun longTextSplitsAtSentencesThenWordsUnderTheLimit() {
        val text = "First sentence here. Second one is a bit longer! Third? " + "word ".repeat(30).trim()
        val chunks = speechChunks(text, 40)
        assertTrue(chunks.all { it.length <= 40 }, chunks.toString())
        assertEquals("First sentence here.", chunks[0])
        assertEquals(text.split(Regex("\\s+")).joinToString(" "), chunks.joinToString(" "))
        assertEquals(listOf("abcde", "fghij", "k"), speechChunks("abcdefghijk", 5))   // a word longer than the limit
        assertEquals(emptyList(), speechChunks("   ", 10))
    }

    @Test
    fun readAloudSpeaksTheMessageAndStopShows() = runComposeUiTest {
        val speech = FakeSpeech()
        val st = SessionUiState(log = listOf(0L to SessionEvent.Output(OutputContent.Text("**Hello** there"))))
        setContent { CompositionLocalProvider(LocalSpeech provides speech) { SessionScreen("t", st, {}, { _, _ -> }, {}, {}) } }
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        onNodeWithText("Read aloud").performClick()
        assertEquals(listOf("Hello there"), speech.said)
        onNodeWithText("Stop reading").performClick()
        assertEquals(1, speech.stopped)
        onNodeWithText("Stop reading").assertDoesNotExist()
    }

    @Test
    fun aQueuedMessageIsReadAloudFromItsMenu() = runComposeUiTest {
        val speech = FakeSpeech()
        setContent {
            CompositionLocalProvider(LocalSpeech provides speech) {
                SessionScreen(title = "t", state = SessionUiState(), onSend = {}, onAnswerPermission = { _, _ -> },
                    onEnd = {}, onBack = {}, queued = listOf(QueuedMsg("0v1", "Run **the** tests", 0, 1)))
            }
        }
        onNodeWithText("1 queued").performClick()
        onNodeWithContentDescription("Queued message 1 menu").performClick()
        onNodeWithText("Read aloud").performClick()
        assertEquals(listOf("Run the tests"), speech.said)
    }

    @Test
    fun noSpeechNoItem() = runComposeUiTest {
        val st = SessionUiState(log = listOf(0L to SessionEvent.Output(OutputContent.Text("Hello"))))
        setContent { CompositionLocalProvider(LocalSpeech provides FakeSpeech(available = false)) { SessionScreen("t", st, {}, { _, _ -> }, {}, {}) } }
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        onNodeWithText("Copy text").assertExists()
        onNodeWithText("Read aloud").assertDoesNotExist()
    }
}
