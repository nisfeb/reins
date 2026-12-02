package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReviewFinding
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.reviewLine
import io.nisfeb.reins.ui.reviewMarkdown
import io.nisfeb.reins.ui.reviewerFor
import io.nisfeb.reins.ui.runningReview
import io.nisfeb.reins.ui.shownReviewSeqs
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ReviewTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun out(content: String) = parseEvent(buildJsonObject { put("type", "output"); put("content", content) })

    private val finding = ReviewFinding(1, "major", "a must be 3", file = "a.ts", line = 1, fix = "set it to 3")

    @Test
    fun aReviewBlockParses() {
        val ev = out("""{"review":{"id":"rv1","reviewer":"neon","model":"Gemini","round":1,"rounds":3,"status":"author","verdict":"changes","summary":"a is wrong","findings":[{"id":1,"severity":"major","file":"a.ts","line":1,"issue":"a must be 3","fix":"set it to 3"},{"severity":"minor"}],"pr":5}}""")
        assertEquals(SessionEvent.Output(OutputContent.Review("rv1", "neon", "Gemini", 1, 3, "author", "changes", "a is wrong",
            listOf(finding), pr = 5)), ev)
        // no id or status: not a review
        assertTrue((out("""{"review":{"round":1}}""") as SessionEvent.Output).content !is OutputContent.Review)
    }

    private fun rv(round: Int, status: String, findings: List<ReviewFinding> = emptyList(), comment: String? = null, detail: String? = null) =
        OutputContent.Review("rv1", "neon", "Gemini", round, 3, status, findings = findings, comment = comment, detail = detail)

    @Test
    fun eachRoundShowsAtItsLatestBlock() {
        val log = listOf(
            1L to SessionEvent.Output(rv(1, "reviewing")),
            2L to SessionEvent.Output(rv(1, "author", listOf(finding))),
            3L to SessionEvent.Output(rv(2, "reviewing")),
        )
        assertEquals(setOf(2L, 3L), shownReviewSeqs(log))
        assertEquals("reviewing", runningReview(log)?.status)
        assertNull(runningReview(log + (4L to SessionEvent.Output(rv(2, "pass")))))
        // a harness that restarted mid-review answers Stop with this note
        assertNull(runningReview(log + (4L to SessionEvent.Output(OutputContent.Note("no review is running")))))
        assertEquals("Neon", reviewerFor("claude-code"))
        assertEquals("Claude", reviewerFor("antigravity"))
        assertNull(reviewerFor("shell"))
    }

    @Test
    fun aCardSaysWhereTheReviewStands() {
        assertEquals("● review by Neon (Gemini), round 1/3: 1 finding, sent to the agent", reviewLine(rv(1, "author", listOf(finding))))
        assertEquals("● review by Neon (Gemini), round 2/3: pass", reviewLine(rv(2, "pass")))
        val done = reviewMarkdown(rv(2, "pass", listOf(finding.copy(status = "fixed")), comment = "https://github.com/o/r/pull/5#c", detail = "passed in 2 rounds"))
        assertEquals("1. **major** `a.ts:1`: a must be 3 (fixed)\n\n_passed in 2 rounds_\n\n[PR comment](https://github.com/o/r/pull/5#c)", done)
    }

    @Test
    fun theSessionShowsOneCardPerRoundAndStopsARunningReview() = runComposeUiTest {
        val sent = mutableListOf<String>()
        val st = SessionUiState(status = "running", log = listOf(
            1L to SessionEvent.Output(rv(1, "reviewing")),
            2L to SessionEvent.Output(rv(1, "author", listOf(finding))),
            3L to SessionEvent.Output(rv(2, "reviewing")),
        ))
        setContent { SessionScreen("t", st, { sent.add(it) }, { _, _ -> }, {}, {}) }
        onAllNodesWithTag("review-card", useUnmergedTree = true).assertCountEquals(2)
        onNodeWithText("● review by Neon (Gemini), round 1/3: 1 finding, sent to the agent").assertIsDisplayed()
        // only the running round's card offers Stop
        onAllNodesWithText("Stop review").assertCountEquals(1)
        onNodeWithText("Stop review").performClick()
        assertEquals(listOf("/review stop"), sent)
    }
}
