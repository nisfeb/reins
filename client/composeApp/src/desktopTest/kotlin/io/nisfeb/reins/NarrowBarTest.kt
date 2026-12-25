package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.ChangesList
import io.nisfeb.reins.reins.Look
import io.nisfeb.reins.ui.ChangesScreen
import kotlin.test.assertEquals
import org.junit.Test

/** On a phone-width screen a top bar's text actions become icons, so the title keeps the room. */
@OptIn(ExperimentalTestApi::class)
class NarrowBarTest {
    @Test
    fun changesFoldsRefreshOnAPhone() = runDesktopComposeUiTest(width = 400, height = 800) {
        setContent {
            ChangesScreen("t", Look.Ready(ChangesList(emptyList(), true, emptyList())), null, null, {}, {}, {}, 0L)
        }
        assertEquals(0, onAllNodes(hasText("Refresh")).fetchSemanticsNodes().size)
        onNodeWithContentDescription("Refresh").assertIsDisplayed()
    }
}
