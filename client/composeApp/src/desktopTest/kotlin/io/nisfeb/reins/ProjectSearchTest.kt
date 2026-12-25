package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.parseDispatch
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.fuzzyFilter
import io.nisfeb.reins.ui.relativeAge
import io.nisfeb.reins.ui.sortProjects
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ProjectSearchTest {

    private fun p(name: String, last: Long = 0) = ProjectChoice(name, emptyList(), last)

    @Test
    fun parsesLastActivity() {
        val d = parseDispatch(Json.parseToJsonElement(
            """{"projects":[{"name":"a","lastActivity":1700000000,"machines":[]},{"name":"b","machines":[]}]}""",
        ))
        assertEquals(listOf(1_700_000_000L, 0L), d.projects.map { it.lastActivity })
    }

    @Test
    fun sortsNewestFirstWithLocalUseOverriding() {
        val ps = listOf(p("a", 100), p("b", 300), p("c", 200), p("d", 0), p("e", 0))
        assertEquals(listOf("b", "c", "a", "d", "e"), sortProjects(ps, emptyMap()).map { it.name })
        // used here locally after b's last commit: e jumps to the top
        assertEquals(listOf("e", "b", "c", "a", "d"), sortProjects(ps, mapOf("e" to 400L)).map { it.name })
        // an older local use does not pull a project down
        assertEquals("b", sortProjects(ps, mapOf("b" to 1L)).first().name)
    }

    @Test
    fun fuzzyFilterRanksPrefixThenContiguousThenSubsequence() {
        val ps = listOf(p("personal/xreins"), p("groundwire/rx"), p("reins-tools"), p("personal/reins"), p("talon"))
        // prefix of the name or a path segment, then contiguous, then subsequence;
        // input (recency) order within a rank
        assertEquals(listOf("reins-tools", "personal/reins", "personal/xreins"), fuzzyFilter(ps, "rei").map { it.name })
        assertEquals(listOf("groundwire/rx", "personal/xreins"), fuzzyFilter(ps, "RX").map { it.name })
        assertEquals(listOf("personal/xreins", "reins-tools", "personal/reins"), fuzzyFilter(ps, "rns").map { it.name })
        assertEquals(ps, fuzzyFilter(ps, ""))
        assertEquals(emptyList(), fuzzyFilter(ps, "zzz"))
    }

    @Test
    fun relativeAges() {
        val now = 1_000_000L
        assertEquals("", relativeAge(now, 0))
        assertEquals("now", relativeAge(now, now - 30))
        assertEquals("5m", relativeAge(now, now - 300))
        assertEquals("2h", relativeAge(now, now - 7_200))
        assertEquals("3d", relativeAge(now, now - 3 * 86_400))
    }

    @Test
    fun typingInSearchNarrowsTheList() = runComposeUiTest {
        val d = Dispatch(listOf(p("personal/reins", 2), p("personal/talon", 1)), emptyList(), emptyList())
        setContent { NewSessionScreen(d, {}, { _, _, _, _, _ -> }, {}) }
        onNodeWithText("Other…").performClick()
        onNodeWithText("personal/talon").assertExists()
        onNode(hasSetTextAction()).performTextInput("rei")
        onNodeWithText("personal/talon").assertDoesNotExist()
        onNodeWithText("personal/reins").assertExists()
    }
}
