package io.nisfeb.reins

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/** Records what the screen puts on the clipboard. */
private class FakeClipboard : ClipboardManager {
    var copied: AnnotatedString? = null
    override fun getText(): AnnotatedString? = copied
    override fun setText(annotatedString: AnnotatedString) { copied = annotatedString }
}

/**
 * The per-message copy menu. On desktop the menu opens from the hover
 * "Message actions" handle, so the tests click that and then an item.
 */
@OptIn(ExperimentalTestApi::class)
class SessionCopyMenuTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun stateOf(vararg content: OutputContent) = SessionUiState(
        log = content.mapIndexed { i, c -> i.toLong() to SessionEvent.Output(c) },
    )

    private fun androidx.compose.ui.test.ComposeUiTest.show(state: SessionUiState, clip: FakeClipboard) {
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clip) {
                SessionScreen("t", state, {}, { _, _ -> }, {}, {})
            }
        }
    }

    @Test
    fun assistantTextRendersAsMarkdown() = runComposeUiTest {
        show(stateOf(OutputContent.Text("**bold** and `code`")), FakeClipboard())
        onNodeWithText("bold and code").assertIsDisplayed()
    }

    @Test
    fun copyTextPutsPlainTextOnTheClipboard() = runComposeUiTest {
        val clip = FakeClipboard()
        show(stateOf(OutputContent.Text("**bold** and [link](https://x.io)")), clip)
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        onNodeWithText("Copy text").performClick()
        assertEquals("bold and link", clip.copied?.text)
    }

    @Test
    fun copyAsMarkdownPutsTheSourceOnTheClipboard() = runComposeUiTest {
        val clip = FakeClipboard()
        show(stateOf(OutputContent.Text("**bold** and [link](https://x.io)")), clip)
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        onNodeWithText("Copy as Markdown").performClick()
        assertEquals("**bold** and [link](https://x.io)", clip.copied?.text)
    }

    @Test
    fun toolUseCopyGivesNameAndInput() = runComposeUiTest {
        val clip = FakeClipboard()
        show(stateOf(OutputContent.ToolUse("Bash", """{"cmd":"ls"}""")), clip)
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        onNodeWithText("Copy").performClick()
        assertEquals("""Bash: {"cmd":"ls"}""", clip.copied?.text)
    }

    @Test
    fun outgoingBubbleHasACopyMenu() = runComposeUiTest {
        val clip = FakeClipboard()
        show(SessionUiState(), clip)
        onNode(hasSetTextAction()).performTextInput("hi **there**")
        onNodeWithText("Send").performClick()
        onNodeWithText("hi **there**").assertIsDisplayed()
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        onNodeWithText("Copy as Markdown").performClick()
        assertEquals("hi **there**", clip.copied?.text)
    }

    @Test
    fun codeBlockCopyButtonCopiesTheCode() = runComposeUiTest {
        val clip = FakeClipboard()
        show(stateOf(OutputContent.Text("see\n```\nls -la\n```")), clip)
        onNodeWithText("Copy").performClick()
        assertEquals("ls -la", clip.copied?.text)
    }
}
