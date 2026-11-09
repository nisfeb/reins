package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.REWIND_SCOPE
import io.nisfeb.reins.reins.RewindAsk
import io.nisfeb.reins.reins.RewindView
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.canConfirmRewind
import io.nisfeb.reins.reins.checkpointsByTurn
import io.nisfeb.reins.reins.isRewindTurn
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.reins.rewindConfirmText
import io.nisfeb.reins.reins.rewindFileLabel
import io.nisfeb.reins.reins.rewindMore
import io.nisfeb.reins.reins.rewindPreviewSummary
import io.nisfeb.reins.reins.rewindText
import io.nisfeb.reins.reins.rewindView
import io.nisfeb.reins.reins.rewoundSummary
import io.nisfeb.reins.reins.turnHash
import io.nisfeb.reins.ui.RewindDialog
import io.nisfeb.reins.ui.SessionScreen
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RewindTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val a = "11111111-2222-4333-8444-555555555555"
    private val b = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

    private fun out(content: String) = parseEvent(buildJsonObject { put("type", "output"); put("content", content) })
    private fun user(text: String) = SessionEvent.Output(OutputContent.User(text))
    private fun cp(id: String, n: Int, text: String) = SessionEvent.Output(OutputContent.Checkpoint(id, n, turnHash(text)))

    @Test
    fun theHashIsTheHarnesss() {
        // the same vectors as harness/test/checkpoints.test.ts
        assertEquals("811c9dc5", turnHash(""))
        assertEquals("e40c292c", turnHash("a"))
        assertEquals("bf9cf968", turnHash("foobar"))
        assertEquals("7aa1a7ea", turnHash("  fix the tëst 🙂\n"))
        assertEquals("7aa1a7ea", turnHash("fix the tëst 🙂"))
    }

    @Test
    fun theControlTurnsAreToldFromWhatAUserSays() {
        assertEquals("/rewind $a", rewindText(a))
        assertEquals("/rewind $a confirm", rewindConfirmText(a))
        assertTrue(isRewindTurn(rewindText(a)) && isRewindTurn(" ${rewindConfirmText(b)} "))
        for (t in listOf("/rewind", "/rewind abc", "/rewind $a now", "please /rewind $a", "/rewind $a confirm x", "rewind $a"))
            assertFalse(isRewindTurn(t), t)
    }

    @Test
    fun theHarnesssBlocksParse() {
        assertEquals(SessionEvent.Output(OutputContent.Checkpoint(a, 3, "e40c292c")), out("""{"checkpoint":{"id":"$a","n":3,"h":"e40c292c"}}"""))
        assertEquals(
            SessionEvent.Output(OutputContent.RewindPreview(a, true, listOf("/w/a.txt", "/w/b.txt"), 12, 4, 9)),
            out("""{"rewind":{"id":"$a","preview":{"canRewind":true,"filesChanged":["/w/a.txt","/w/b.txt"],"files":12,"insertions":4,"deletions":9}}}"""))
        assertEquals(
            SessionEvent.Output(OutputContent.RewindPreview(a, false, error = "No file checkpoint found for this message.")),
            out("""{"rewind":{"id":"$a","preview":{"canRewind":false,"error":"No file checkpoint found for this message."}}}"""))
        assertEquals(
            SessionEvent.Output(OutputContent.Rewound(a, 2, listOf("/w/a.txt", "/w/b.txt"), 1)),
            out("""{"rewound":{"id":"$a","n":2,"files":2,"filesChanged":["/w/a.txt","/w/b.txt"],"insertions":1,"deletions":1,"skippedLinks":1}}"""))
        assertEquals(SessionEvent.Output(OutputContent.Rewound(a, error = "a turn is running")), out("""{"rewound":{"id":"$a","error":"a turn is running"}}"""))
        // a count below the files named is the names'; junk is not a block of ours
        assertEquals(2, ((out("""{"rewind":{"id":"$a","preview":{"canRewind":true,"filesChanged":["x","y"],"files":-3}}}""") as SessionEvent.Output).content as OutputContent.RewindPreview).files)
        for (junk in listOf("""{"checkpoint":{"n":1}}""", """{"rewind":{"id":"$a"}}""", """{"rewound":"yes"}""", """{"checkpoint":{"id":"$a"},"x":1}"""))
            assertTrue((out(junk) as SessionEvent.Output).content is OutputContent.Raw, junk)
    }

    @Test
    fun aCheckpointGoesToTheTurnItPrecedes() {
        val log = listOf(
            1L to user("first"), 2L to cp(a, 1, "first"),
            3L to SessionEvent.Output(OutputContent.Text("ok")),
            // queued behind a running turn: both turns are logged before either checkpoint
            4L to user("same"), 5L to user(" same "), 6L to cp(b, 2, "same"), 7L to cp("c3", 3, "same"),
            // the harness's own turns have none, and its own messages match no turn
            8L to user("/rewind $a"), 9L to user("/stop-task t-1"), 10L to cp("c4", 4, "[reins] The remote job is over"),
            11L to user("last"),
        )
        val got = checkpointsByTurn(log)
        assertEquals(mapOf(1L to a, 4L to b, 5L to "c3"), got.mapValues { it.value.id })
        assertNull(got[11L])
    }

    @Test
    fun aTurnPassedOverNeverTakesALaterCheckpoint() {
        // "go" was refused (a cost cap), so it has no checkpoint; the next
        // "go" has one, and the first must not be offered it
        val log = listOf(1L to user("go"), 2L to user("other"), 3L to cp(a, 1, "other"), 4L to user("go"), 5L to cp(b, 2, "go"))
        assertEquals(mapOf(2L to a, 4L to b), checkpointsByTurn(log).mapValues { it.value.id })
        assertEquals(emptyMap(), checkpointsByTurn(listOf(1L to cp(a, 1, "x"), 2L to user("x"))))
    }

    @Test
    fun theDialogReadsOnlyWhatAnswersItsOwnSteps() {
        val preview = OutputContent.RewindPreview(a, true, listOf("/w/a.txt"), 1, 1, 1)
        val stale = OutputContent.RewindPreview(a, false, error = "old")
        val done = OutputContent.Rewound(a, 1, listOf("/w/a.txt"))
        val log = listOf(
            1L to SessionEvent.Output(stale),                                   // an earlier ask's answer
            2L to SessionEvent.Output(OutputContent.Rewound(a, error = "old")),
            5L to SessionEvent.Output(OutputContent.RewindPreview(b, true)),    // another checkpoint's
            6L to SessionEvent.Output(preview),
            8L to SessionEvent.Output(done),
        )
        assertEquals(RewindView.Asking, rewindView(log.take(3), RewindAsk(a, 2)))
        assertEquals(RewindView.Preview(preview), rewindView(log, RewindAsk(a, 2)))
        assertEquals(RewindView.Preview(stale), rewindView(log.take(2), RewindAsk(a, 0)))
        assertEquals(RewindView.Rewinding, rewindView(log.take(4), RewindAsk(a, 2, confirmedAfter = 6)))
        assertEquals(RewindView.Done(done), rewindView(log, RewindAsk(a, 2, confirmedAfter = 6)))
        assertEquals(RewindView.Rewinding, rewindView(log, RewindAsk(a, 2, confirmedAfter = 8)))
    }

    @Test
    fun previewsAndResultsReadAsALine() {
        assertEquals("3 files would be restored: 10 lines added back, 1 line removed.",
            rewindPreviewSummary(OutputContent.RewindPreview(a, true, files = 3, insertions = 10, deletions = 1)))
        assertEquals("1 file would be restored: 0 lines added back, 2 lines removed.",
            rewindPreviewSummary(OutputContent.RewindPreview(a, true, files = 1, deletions = 2)))
        val none = OutputContent.RewindPreview(a, true)
        assertEquals("No file differs from how it was then. There is nothing to restore.", rewindPreviewSummary(none))
        val refused = OutputContent.RewindPreview(a, false, error = "a turn is running: stop it or wait for it to end, then rewind")
        assertEquals("Cannot rewind: a turn is running: stop it or wait for it to end, then rewind", rewindPreviewSummary(refused))
        assertEquals("Cannot rewind: there is no checkpoint for this message", rewindPreviewSummary(OutputContent.RewindPreview(a, false)))
        assertTrue(canConfirmRewind(OutputContent.RewindPreview(a, true, files = 1)))
        assertFalse(canConfirmRewind(none) || canConfirmRewind(refused))
        assertEquals("2 files restored.", rewoundSummary(OutputContent.Rewound(a, 2)))
        assertEquals("1 file restored. 1 file left alone (a link, or its directory moved).", rewoundSummary(OutputContent.Rewound(a, 1, skippedLinks = 1)))
        assertEquals("No file differed. Nothing was restored.", rewoundSummary(OutputContent.Rewound(a)))
        assertEquals("The files were not rewound: boom", rewoundSummary(OutputContent.Rewound(a, error = "boom")))
        assertEquals("src/a.kt", rewindFileLabel("/w/p/src/a.kt", "/w/p/"))
        assertEquals("/w/px/a.kt", rewindFileLabel("/w/px/a.kt", "/w/p"))
        assertEquals("/etc/x", rewindFileLabel("/etc/x", ""))
        assertEquals("and 12 more", rewindMore(62, 50))
        assertNull(rewindMore(3, 3))
    }

    private val transcript = listOf(
        1L to user("make the file"), 2L to cp(a, 1, "make the file"),
        3L to SessionEvent.Output(OutputContent.Text("made it")),
        4L to user("/rewind $a"),
        5L to SessionEvent.Output(OutputContent.RewindPreview(a, true, listOf("/w/p/a.txt"), 1, 1, 1)),
        6L to user("/rewind $a confirm"),
        7L to SessionEvent.Output(OutputContent.Rewound(a, 1, listOf("/w/p/a.txt"))),
        8L to SessionEvent.Output(OutputContent.Note("1 file rewound to before message 1; the conversation is as it was")),
    )

    @Test
    fun theControlTurnsAndTheirAnswersStayOutOfTheTranscript() = runComposeUiTest {
        setContent { SessionScreen("t", SessionUiState(status = "running", log = transcript), {}, { _, _ -> }, {}, {}) }
        onNodeWithText("made it").assertExists()
        onNodeWithText("· 1 file rewound to before message 1; the conversation is as it was").assertExists()
        assertEquals(0, onAllNodesWithText("/rewind", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("checkpoint", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("rewound\"", substring = true).fetchSemanticsNodes().size)
        // no way to send the turns: no rewind is offered
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        assertEquals(0, onAllNodesWithText("Rewind files to before this").fetchSemanticsNodes().size)
    }

    @Test
    fun aTurnWithACheckpointOffersTheRewindAndWalksItThrough() = runComposeUiTest {
        val sent = mutableListOf<String>()
        var log by androidx.compose.runtime.mutableStateOf(transcript.take(3))
        setContent {
            SessionScreen("t", SessionUiState(status = "running", log = log), {}, { _, _ -> }, {}, {}, cwd = "/w/p", onRewind = { sent += it })
        }
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        onNodeWithText("Rewind files to before this").performClick()
        assertEquals(listOf("/rewind $a"), sent)
        onNodeWithText("Asking the machine what would change...").assertExists()
        onNodeWithText(REWIND_SCOPE).assertExists()
        log = transcript.take(5)
        onNodeWithText("1 file would be restored: 1 line added back, 1 line removed.").assertExists()
        onNodeWithText("a.txt").assertExists()
        onNodeWithTag("rewindConfirm").performClick()
        assertEquals(listOf("/rewind $a", "/rewind $a confirm"), sent)
        onNodeWithText("Restoring the files...").assertExists()
        log = transcript
        onNodeWithText("1 file restored.").assertExists()
        onNodeWithText("Done").performClick()
        onNodeWithTag("rewindDialog").assertDoesNotExist()
        assertEquals(2, sent.size)
    }

    @Test
    fun aRewindThatCannotBeDoneSaysWhyAndOffersNoConfirm() = runComposeUiTest {
        var closed = false
        setContent {
            RewindDialog(RewindView.Preview(OutputContent.RewindPreview(a, false, error = "a turn is running: stop it or wait for it to end, then rewind")),
                "/w", onConfirm = {}, onDismiss = { closed = true })
        }
        onNodeWithText("Cannot rewind: a turn is running: stop it or wait for it to end, then rewind").assertExists()
        onNodeWithTag("rewindConfirm").assertDoesNotExist()
        onNodeWithText("Done").performClick()
        assertTrue(closed)
    }
}
