package io.nisfeb.reins

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.ui.contextReplies
import io.nisfeb.reins.ui.sessionReplies
import org.junit.Test
import kotlin.test.assertEquals

class ContextRepliesTest {

    private fun text(s: String) = SessionEvent.Output(OutputContent.Text(s))
    private fun tool(name: String, input: String = "{}") = SessionEvent.Output(OutputContent.Tool("id", name, input))
    private fun turnEnd(detail: String) = SessionEvent.Status("running", detail)
    private fun log(vararg events: SessionEvent): List<Pair<Long, SessionEvent>> =
        events.mapIndexed { i, e -> i.toLong() to e }

    @Test
    fun editsOfferCommitAndPush() {
        val l = log(
            text("I will fix the parser."),
            tool("Edit", """{"file_path":"/a/Parser.kt"}"""),
            tool("Write", """{"file_path":"/a/New.kt"}"""),
            turnEnd("turn done"),
        )
        assertEquals(listOf("commit and push", "continue"), contextReplies(l))
    }

    @Test
    fun failedTurnOffersRunTheTests() {
        val l = log(
            text("Trying the build."),
            tool("Bash", """{"command":"./gradlew build"}"""),
            turnEnd("turn failed: boom"),
        )
        assertEquals(listOf("run the tests", "continue"), contextReplies(l))
    }

    @Test
    fun testMentionOffersRunTheTests() {
        val l = log(
            text("I added a spec for the new case."),
            turnEnd("turn done"),
        )
        assertEquals(listOf("run the tests", "continue"), contextReplies(l))
    }

    @Test
    fun bashTestCommandOffersRunTheTests() {
        val l = log(
            text("Let me check."),
            tool("Bash", """{"command":"npm test"}"""),
            turnEnd("turn done"),
        )
        assertEquals(listOf("run the tests", "continue"), contextReplies(l))
    }

    @Test
    fun editsAndTestsStayShortAndOrdered() {
        val l = log(
            text("Edited the suite and the spec."),
            tool("MultiEdit", """{"file_path":"/a/FooTest.kt"}"""),
            turnEnd("turn done"),
        )
        assertEquals(listOf("run the tests", "commit and push", "continue"), contextReplies(l))
    }

    @Test
    fun plainLogOffersOnlyContinue() {
        val l = log(
            text("All looks good from here."),
            turnEnd("turn done"),
        )
        assertEquals(listOf("continue"), contextReplies(l))
    }

    @Test
    fun emptyLogOffersOnlyContinue() {
        assertEquals(listOf("continue"), contextReplies(emptyList()))
    }

    @Test
    fun onlyTheMostRecentTurnCounts() {
        val l = log(
            tool("Edit", """{"file_path":"/a/Old.kt"}"""),
            turnEnd("turn done"),
            text("Just answering your question now."),
            turnEnd("turn done"),
        )
        assertEquals(listOf("continue"), contextReplies(l))
    }

    @Test
    fun explicitOptionsWinOverContext() {
        // the last message offers explicit options, and edits happened too:
        // the explicit options are used, context is not consulted
        val l = log(
            tool("Edit", """{"file_path":"/a/A.kt"}"""),
            text("Which?\n1. Alpha\n2. Beta"),
        )
        assertEquals(listOf("Alpha", "Beta"), sessionReplies(l))
    }

    @Test
    fun contextUsedWhenNoExplicitOptions() {
        val l = log(
            tool("Edit", """{"file_path":"/a/A.kt"}"""),
            text("Edited the file."),
            turnEnd("turn done"),
        )
        assertEquals(listOf("commit and push", "continue"), sessionReplies(l))
    }
}
