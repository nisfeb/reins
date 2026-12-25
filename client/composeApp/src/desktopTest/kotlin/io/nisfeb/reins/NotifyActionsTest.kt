package io.nisfeb.reins

import io.nisfeb.reins.reins.Notice
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.answerFromNotification
import io.nisfeb.reins.ui.lastOutputLine
import io.nisfeb.reins.ui.noticeContent
import io.nisfeb.reins.ui.notificationAnswer
import io.nisfeb.reins.ui.AlreadyAnswered
import io.nisfeb.reins.ui.noticePublicText
import io.nisfeb.reins.ui.NOTIFY_PERMISSION_MAX
import io.nisfeb.reins.ui.permissionSummary
import io.nisfeb.reins.ui.settledPermissions
import io.nisfeb.reins.reins.freshAnswerer
import io.nisfeb.reins.net.FakeSessionStore
import io.nisfeb.reins.urbit.SavedSession
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotifyActionsTest {
    private val sid = Sid("~zod", "0v3.abcde.fghij")
    private fun text(t: String) = SessionEvent.Output(OutputContent.Text(t))

    @Test
    fun theLastOutputLinePlainAndClipped() {
        assertNull(lastOutputLine(emptyList()))
        val log = listOf(0L to text("first"), 1L to SessionEvent.Output(OutputContent.User("go")),
            2L to text("## Done\n\nI changed **three** files and ran `npm test`."))
        assertEquals("I changed three files and ran npm test.", lastOutputLine(log))
        val long = "word ".repeat(60)
        val clipped = lastOutputLine(listOf(0L to text(long)))!!
        assertTrue(clipped.length <= 120 && clipped.endsWith("…"), clipped)
    }

    @Test
    fun aPermissionNoticeOffersAllowAndDenyAQuestionDoesNot() {
        val c = noticeContent(Notice.Permission(sid, "Bash", "perm-3+always", """{"command":"npm test"}"""),
            "reins · personal/reins", "ran the tests", host = "~bus", ship = "~zod")
        assertEquals("reins · personal/reins", c.title)
        assertEquals("Run: npm test", c.body)
        assertEquals("ran the tests", c.detail)
        assertEquals("perm-3+always", c.ask?.reqId)
        assertEquals("~bus", c.ask?.host)
        assertEquals("~zod", c.ask?.ship)
        // AskUserQuestion opens the app to answer
        assertNull(noticeContent(Notice.Permission(sid, "AskUserQuestion", "perm-4+answers"), "t", null, "~bus", "~zod").ask)
        // no host known: nowhere to send an answer
        assertNull(noticeContent(Notice.Permission(sid, "Bash", "perm-3", """{"command":"ls"}"""), "t", null, null, "~zod").ask)
        // other notices carry the last line too, and no actions
        val done = noticeContent(Notice.TurnDone(sid, "turn done"), "t", "all green", "~bus", "~zod")
        assertEquals("Waiting for your answer",
            noticeContent(Notice.TurnDone(sid, "turn done"), "t", "Merge it?", "~bus", "~zod").body)
        assertEquals("Turn done", done.body)
        assertEquals("all green", done.detail)
        assertNull(done.ask)
    }

    @Test
    fun aNotificationAnswerIsAPlainAllowOrDenyNeverAlways() {
        // the reqId goes back as offered, with no :always or :answers: suffix
        assertEquals("perm-3+always" to true, notificationAnswer("perm-3+always", allow = true))
        assertEquals("perm-3+always" to false, notificationAnswer("perm-3+always", allow = false))
        assertEquals("perm-5" to true, notificationAnswer("perm-5", allow = true))
        // an id already carrying an answer is never sent from a notification
        assertNull(notificationAnswer("perm-3+always:always", allow = true))
        assertNull(notificationAnswer("perm-4+answers:answers:e30", allow = true))
    }

    @Test
    fun answeringUsesTheLiveAppElseAFreshLoginAndSaysWhenItCannot() = runTest {
        val sent = mutableListOf<String>()
        val live: suspend (Sid, String, String, Boolean) -> Unit = { _, r, h, a -> sent += "live $r $h $a" }
        val fresh: suspend (Sid, String, String, Boolean) -> Unit = { _, r, h, a -> sent += "fresh $r $h $a" }
        assertEquals("Allowed", answerFromNotification(sid, "perm-3+always", "~bus", true, live) { fresh })
        assertEquals("Denied", answerFromNotification(sid, "perm-3", "~bus", false, null) { fresh })
        assertEquals(listOf("live perm-3+always ~bus true", "fresh perm-3 ~bus false"), sent)
        // no login, a poke that fails, or an id carrying an answer: open the app
        val fail = "couldn't answer — open reins"
        assertEquals(fail, answerFromNotification(sid, "perm-3", "~bus", true, null) { null })
        assertEquals(fail, answerFromNotification(sid, "perm-3", "~bus", true, { _, _, _, _ -> error("no ack") }) { fresh })
        assertEquals(fail, answerFromNotification(sid, "perm-3:always", "~bus", true, live) { fresh })
        assertEquals(2, sent.size)
    }

    @Test
    fun theLiveAppAnswersOnlyAsItsOwnShip() {
        val live: io.nisfeb.reins.ui.PermissionAnswerer = { _, _, _, _ -> }
        val before = io.nisfeb.reins.ui.LiveAnswerer.current
        try {
            io.nisfeb.reins.ui.LiveAnswerer.current = "~zod" to live
            assertTrue(io.nisfeb.reins.ui.LiveAnswerer.forShip("~zod") === live)
            assertNull(io.nisfeb.reins.ui.LiveAnswerer.forShip("~nec"), "another ship's notification logs in as that ship")
        } finally {
            io.nisfeb.reins.ui.LiveAnswerer.current = before
        }
    }

    @Test
    fun anAnswerTheAppAlreadyGaveIsNotSentAgain() = runTest {
        val gone: suspend (Sid, String, String, Boolean) -> Unit = { _, _, _, _ -> throw AlreadyAnswered() }
        assertEquals("Already answered", answerFromNotification(sid, "perm-3", "~bus", true, gone) { null })
    }

    @Test
    fun aPermissionNoticeSaysWhatItWouldDo() {
        assertEquals("Run: cd /tmp ⏎ rm -rf build", permissionSummary("Bash", """{"command":"cd /tmp\n  rm -rf build"}"""))
        assertEquals("Edit /home/a/x.kt", permissionSummary("Edit", """{"file_path":"/home/a/x.kt","old_string":"a","new_string":"b"}"""))
        assertEquals("Write /home/a/y.kt (2 lines)", permissionSummary("Write", """{"file_path":"/home/a/y.kt","content":"a\nb\n"}"""))
        assertNull(permissionSummary("Bash", "{}"))
        val long = permissionSummary("Bash", """{"command":"${"x".repeat(400)}"}""")!!
        assertTrue(long.length <= NOTIFY_PERMISSION_MAX && long.endsWith("…"), long)
    }

    @Test
    fun aBashRequestItCannotShowWholeOnlyOpensTheSession() {
        fun ask(input: String) = noticeContent(Notice.Permission(sid, "Bash", "perm-5", input), "t", "last", "~bus", "~zod")
        assertEquals("perm-5", ask("""{"command":"make"}""").ask?.reqId)
        // no command: says only the tool, no Allow
        val none = ask("{}")
        assertEquals("Wants to use Bash", none.body)
        assertNull(none.ask)
        assertTrue(none.permission)
        // a command too long to show: no Allow
        assertNull(ask("""{"command":"${"y".repeat(400)}"}""").ask)
        // an edit shows its path and can be answered
        val edit = noticeContent(Notice.Permission(sid, "Edit", "perm-6", """{"file_path":"/a/b.kt"}"""), "t", null, "~bus", "~zod")
        assertEquals("Edit /a/b.kt", edit.body)
        assertEquals("perm-6", edit.ask?.reqId)
    }

    @Test
    fun theLockScreenSeesNoDetail() {
        // the public version names no tool and no output
        assertEquals("reins" to "Permission requested",
            noticePublicText(noticeContent(Notice.Permission(sid, "Bash", "perm-3", """{"command":"cat secret"}"""), "t", "secret line", "~bus", "~zod")))
        assertEquals("reins" to "Session update",
            noticePublicText(noticeContent(Notice.TurnDone(sid, "turn done"), "t", "secret line", "~bus", "~zod")))
    }

    @Test
    fun theFreshPathAnswersAsTheShipTheNotificationCameFrom() {
        val store = FakeSessionStore()
        store.save(SavedSession("http://localhost:1", "~zod", "urbauth-~zod", "v", "localhost"))
        val http = okhttp3.OkHttpClient()
        // no saved login for that ship: refuse rather than answer as another
        assertEquals(null, freshAnswerer(store, http, "~bus"))
        assertTrue(freshAnswerer(store, http, "~zod") != null)
        // answering as one ship never switches the app to it
        store.save(SavedSession("http://localhost:2", "~nec", "urbauth-~nec", "w", "localhost"), makeActive = false)
        assertTrue(freshAnswerer(store, http, "~nec") != null)
        assertEquals("~zod", store.activeShip())
    }

    @Test
    fun aRequestAnsweredOrClearedInTheAppIsSettled() {
        val other = Sid("~zod", "0v4.bbbbb")
        val before = mapOf(sid to "perm-1", other to "perm-2")
        assertEquals(listOf(sid to "perm-1"), settledPermissions(before, mapOf(sid to null, other to "perm-2")))
        assertEquals(listOf(sid to "perm-1"), settledPermissions(before, mapOf(sid to "perm-9", other to "perm-2")))
        assertEquals(emptyList(), settledPermissions(before, before))
    }
}
