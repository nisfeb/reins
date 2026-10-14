package io.nisfeb.reins

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/**
 * Back from a session puts the soft keyboard away before the screen goes,
 * so its inset animation never plays over the screen underneath (a tap on
 * Back does not take focus from the composer on a touch screen).
 */
@OptIn(ExperimentalTestApi::class)
class BackLeavesCleanTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun backHidesTheKeyboardFirst() = runComposeUiTest {
        val calls = mutableListOf<String>()
        val keyboard = object : SoftwareKeyboardController {
            override fun show() { calls += "show" }
            override fun hide() { calls += "hide" }
        }
        setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                SessionScreen(
                    title = "t", state = SessionUiState(), onSend = {}, onAnswerPermission = { _, _ -> },
                    onEnd = {}, onBack = { calls += "back" },
                )
            }
        }
        calls.clear()
        onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("hide", "back"), calls.filter { it != "show" })
    }
}
