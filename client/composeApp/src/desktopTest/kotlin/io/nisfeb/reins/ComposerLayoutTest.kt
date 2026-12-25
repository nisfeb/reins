package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ComposerLayoutTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun oneLineIsCompactAndTwoLinesGrow() = runComposeUiTest {
        setContent { SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {}) }
        val one = onNodeWithTag("composer").getUnclippedBoundsInRoot().height
        assertTrue(one <= 84.dp, "one line is $one")
        onNode(hasSetTextAction()).performTextInput("first\nsecond")
        val two = onNodeWithTag("composer").getUnclippedBoundsInRoot().height
        assertTrue(two > one, "two lines ($two) should be taller than one ($one)")
    }

    @Test
    fun theButtonsSitInOneRowUnderTheText() = runComposeUiTest {
        setContent { SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {}, onSetMode = {}) }
        val row = listOf("Attach", "Permission mode", "Model", "Send").map { onNodeWithContentDescription(it).getUnclippedBoundsInRoot() }
        val field = onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        assertTrue(row.all { it.top >= field.bottom }, "$row under $field")
        assertTrue(row.zipWithNext().all { (a, b) -> a.right <= b.left }, "in order: $row")
        val middles = row.map { (it.top + it.bottom) / 2 }
        assertTrue(middles.max() - middles.min() <= 1.dp, "level: $middles")
    }
}
