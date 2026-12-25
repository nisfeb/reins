package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Cadence
import io.nisfeb.reins.reins.ConnEvent
import io.nisfeb.reins.reins.ConnKind
import io.nisfeb.reins.reins.ConnOutcome
import io.nisfeb.reins.reins.ConnScope
import io.nisfeb.reins.reins.ConnStatus
import io.nisfeb.reins.reins.Connection
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.ScheduleDraft
import io.nisfeb.reins.reins.SecretDraft
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.cadenceJson
import io.nisfeb.reins.reins.cadenceLabel
import io.nisfeb.reins.reins.connStatusLabel
import io.nisfeb.reins.reins.envNameOk
import io.nisfeb.reins.reins.event
import io.nisfeb.reins.reins.gmailScopes
import io.nisfeb.reins.reins.hookUrl
import io.nisfeb.reins.reins.parseConnLog
import io.nisfeb.reins.reins.parseConnections
import io.nisfeb.reins.reins.parseSchedules
import io.nisfeb.reins.reins.scheduleRotateHook
import io.nisfeb.reins.reins.scopesFor
import io.nisfeb.reins.ui.ConnectionActions
import io.nisfeb.reins.ui.ConnectionsScreen
import io.nisfeb.reins.ui.SchedulesScreen
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Protocol 20's second part: event schedules, plain secrets and a connection's activity. */
@OptIn(ExperimentalTestApi::class)
class EventsAndSecretsTest {
    private fun conn(id: String, name: String, kind: ConnKind, address: String = "") = Connection(
        id = id, name = name, kind = kind, host = "~zod", address = address, status = ConnStatus.Ok, detail = "",
        checked = null, grants = emptyMap(), confirm = emptySet(), allow = emptyList(),
    )
    private val fastmail = conn("0v1a", "Fastmail", ConnKind.Imap, "me@f.com")
    private val token = conn("0v2b", "Deploy", ConnKind.Secret, "DEPLOY_TOKEN")

    @Test fun eventCadencesRoundTripAndRead() {
        val wire = """
            [{"id":"0v7","name":"inbox","enabled":true,"target":{"host":"~zod","agent":"claude-code","cwd":"/w","opts":"{}","prompt":"p"},
              "cadence":{"kind":"mail","connection":"0v1a"},"tz":{"offset":0},"next":0,"hook":null},
             {"id":"0v8","name":"ci","enabled":true,"target":{"host":"~zod","agent":"claude-code","cwd":"/w","opts":"{}","prompt":"p"},
              "cadence":{"kind":"hook"},"tz":{"offset":0},"next":0,"hook":"0vab"},
             {"id":"0v9","name":"bad","enabled":true,"target":{"host":"~zod","agent":"claude-code","cwd":"/w","opts":"{}","prompt":"p"},
              "cadence":{"kind":"mail"},"tz":{"offset":0},"next":0}]
        """.trimIndent()
        val ss = parseSchedules(Json.parseToJsonElement(wire))
        assertEquals(listOf("0v7", "0v8"), ss.map { it.id })
        assertEquals(Cadence.Mail("0v1a"), ss[0].cadence)
        assertNull(ss[0].hook)
        assertEquals(Cadence.Hook, ss[1].cadence)
        assertEquals("0vab", ss[1].hook)
        assertTrue(ss[1].cadence.event)
        assertFalse(Cadence.Daily(9, 0).event)
        assertEquals("mail", cadenceJson(Cadence.Mail("0v1a"))["kind"]!!.jsonPrimitive.content)
        assertEquals("0v1a", cadenceJson(Cadence.Mail("0v1a"))["connection"]!!.jsonPrimitive.content)
        assertEquals("hook", cadenceJson(Cadence.Hook)["kind"]!!.jsonPrimitive.content)
        assertEquals("When mail arrives in Fastmail", cadenceLabel(Cadence.Mail("0v1a")) { if (it == "0v1a") "Fastmail" else null })
        assertEquals("When mail arrives in a removed connection", cadenceLabel(Cadence.Mail("0v1a")))
        assertEquals("When its web address is called", cadenceLabel(Cadence.Hook))
        assertEquals("https://s.example/apps/reins/hook/0vab", hookUrl("https://s.example/", "0vab"))
        assertNull(hookUrl(null, "0vab"))
        assertNull(hookUrl("https://s.example", null))
        assertEquals("rotate-hook", scheduleRotateHook("0v8")["action"]!!.jsonPrimitive.content)
    }

    @Test fun aMailScheduleNeedsItsInbox() {
        val d = ScheduleDraft(project = "p", host = "~zod", cwd = "/w", prompt = "x", cadence = Cadence.Mail(""))
        assertEquals("Pick the inbox it waits on", d.problem)
        assertNull(d.copy(cadence = Cadence.Mail("0v1a")).problem)
        assertNull(d.copy(cadence = Cadence.Hook).problem)
    }

    @Test fun aSecretTakesOnlyUseAndAGoodName() {
        assertEquals(listOf(ConnScope.Use), scopesFor(ConnKind.Secret))
        assertFalse(ConnScope.Use in scopesFor(ConnKind.Imap))
        assertFalse(ConnScope.Use in scopesFor(ConnKind.Gmail))
        assertEquals(1, gmailScopes(setOf(ConnScope.Read, ConnScope.Use)).size)
        assertTrue(envNameOk("DEPLOY_TOKEN"))
        listOf("deploy", "PATH", "CLAUDE_X", "GIT_TOKEN", "1A", "A-B", "").forEach { assertFalse(envNameOk(it), it) }
        val d = SecretDraft(name = "Deploy", host = "~zod", env = "DEPLOY_TOKEN", value = " tok ")
        assertNull(d.problem)
        assertEquals("Enter its value", d.copy(value = " ").problem)
        assertNotNull(d.copy(env = "HOME").problem)
        val put = d.toPut { "0v9" }
        assertEquals("secret", put["kind"]!!.jsonPrimitive.content)
        val f = Json.parseToJsonElement(put["fields"]!!.jsonPrimitive.content).jsonObject
        assertEquals("tok", f["value"]!!.jsonPrimitive.content)
        assertEquals("DEPLOY_TOKEN", f["env"]!!.jsonPrimitive.content)
        assertEquals("Stored as \$DEPLOY_TOKEN", connStatusLabel(token))
        val cs = parseConnections(Json.parseToJsonElement(
            """[{"id":"0v2b","name":"Deploy","kind":"secret","host":"~zod","address":"DEPLOY_TOKEN","status":"ok",
               "grants":[{"project":"p","scopes":["use"]}],"confirm":[],"allow":[]}]"""))
        assertEquals(setOf(ConnScope.Use), cs.single().grants["p"])
    }

    @Test fun theActivityLogParsesAndDropsBadEntries() {
        val l = parseConnLog(Json.parseToJsonElement("""
            [{"at":1764800000,"sid":{"controller":"~zod","key":"0v5"},"who":"schedule: feeds","tool":"send","outcome":"denied","note":"to a"},
             {"at":1764790000,"sid":null,"who":"","tool":"env","outcome":"ok","note":""},
             {"at":1,"tool":"x","outcome":"great"}]
        """.trimIndent()))
        assertEquals(2, l.size)
        assertEquals(ConnEvent(1764800000, Sid("~zod", "0v5"), "schedule: feeds", "send", ConnOutcome.Denied, "to a"), l[0])
        assertNull(l[1].sid)
    }

    private fun actions(
        putSecret: (SecretDraft) -> Unit = {}, grants: MutableList<Set<ConnScope>> = mutableListOf(),
        log: List<ConnEvent>? = emptyList(),
    ) = ConnectionActions(
        put = {}, grant = { _, _, s -> grants += s }, confirm = { _, _ -> }, allow = { _, _ -> }, rename = { _, _ -> },
        check = {}, remove = {}, putSecret = putSecret, log = { log },
    )

    @Test
    fun addingASecretThroughTheForm() = runDesktopComposeUiTest(width = 1000, height = 900) {
        var saved: SecretDraft? = null
        setContent { ConnectionsScreen(emptyList(), listOf("~zod"), emptyList(), actions(putSecret = { saved = it }), {}, embedded = true) }
        onNodeWithText("Add secret").performClick()
        onNodeWithText("Name").performTextInput("Deploy")
        onNodeWithText("Variable name").performTextInput("deploy_token")
        onNodeWithText("Add").assertIsNotEnabled()
        onNodeWithText("Value").performTextInput("tok-123")
        onNodeWithText("Add").performClick()
        val d = assertNotNull(saved)
        assertEquals("DEPLOY_TOKEN", d.env)       // typed in capitals
        assertEquals("~zod", d.host)
    }

    @Test
    fun aSecretOffersOnlyUseAndWarnsItCanBeRead() = runDesktopComposeUiTest(width = 1000, height = 900) {
        val grants = mutableListOf<Set<ConnScope>>()
        setContent { ConnectionsScreen(listOf(token), listOf("~zod"), listOf("p"), actions(grants = grants), {}, embedded = true) }
        onNodeWithText("Stored as \$DEPLOY_TOKEN").assertIsDisplayed()
        onNodeWithText("Access").performClick()
        onNodeWithText("can read the value", substring = true).assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("Send").fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("Ask me first").fetchSemanticsNodes().size)
        onNodeWithContentDescription("Use for p: off").performClick()
        assertEquals(listOf(setOf(ConnScope.Use)), grants)
    }

    @Test
    fun theActivityViewListsCalls() = runDesktopComposeUiTest(width = 1000, height = 900) {
        val log = listOf(ConnEvent(1764800000, Sid("~zod", "0v5"), "schedule: feeds", "send", ConnOutcome.Denied, "to a@b.com"))
        setContent { ConnectionsScreen(listOf(fastmail), listOf("~zod"), emptyList(), actions(log = log), {}, embedded = true) }
        onNodeWithText("Activity").performClick()
        waitUntil { onAllNodesWithText("to a@b.com").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("you said no").assertIsDisplayed()
        onNodeWithText("schedule: feeds", substring = true).assertIsDisplayed()
    }

    @Test
    fun anOlderDeskKeepsNoActivity() = runDesktopComposeUiTest(width = 1000, height = 900) {
        setContent { ConnectionsScreen(listOf(fastmail), listOf("~zod"), emptyList(), actions(log = null), {}, embedded = true) }
        onNodeWithText("Activity").performClick()
        waitUntil { onAllNodesWithText("keeps no activity", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("personal/feeds", listOf(MachineRank("~zod", "/n/feeds", "main", false, 0, 0, emptyList())))),
        accounts = listOf(AccountRank("claude1", 0, false, emptyList())), hermes = emptyList(),
    )

    @Test
    fun aMailScheduleThroughTheForm() = runDesktopComposeUiTest(width = 1000, height = 1000) {
        var saved: ScheduleDraft? = null
        setContent {
            SchedulesScreen(emptyList(), dispatch, { saved = it }, { _, _ -> }, {}, {}, {}, now = 0,
                connections = listOf(token, fastmail))
        }
        onNodeWithText("New schedule").performClick()
        onNodeWithContentDescription("Project").performClick()
        onNodeWithText("personal/feeds").performClick()
        onNodeWithText("Prompt").performTextInput("triage it")
        onNodeWithText("New mail").performClick()
        // the only mail connection is picked; the secret is no inbox
        onNodeWithText("Hour").assertDoesNotExist()
        onNodeWithText("Save").performClick()
        assertEquals(Cadence.Mail("0v1a"), assertNotNull(saved).cadence)
    }

    @Test
    fun aWebhookScheduleShowsItsUrlAndRotates() = runDesktopComposeUiTest(width = 1000, height = 900) {
        val s = parseSchedules(Json.parseToJsonElement("""
            [{"id":"0v8","name":"ci","enabled":true,"target":{"host":"~zod","agent":"claude-code","cwd":"/w","opts":"{}","prompt":"p"},
              "cadence":{"kind":"hook"},"tz":{"offset":0},"next":0,"hook":"0vab"}]
        """.trimIndent()))
        var rotated = 0
        setContent {
            SchedulesScreen(s, dispatch, {}, { _, _ -> }, {}, {}, {}, now = 0,
                hookBase = "https://s.example", onRotateHook = { rotated++ })
        }
        onNodeWithText("When its web address is called", substring = true).performClick()
        onNodeWithText("https://s.example/apps/reins/hook/0vab").assertIsDisplayed()
        onNodeWithText("Anyone with the address can run it.", substring = true).assertIsDisplayed()
        onNodeWithContentDescription("Options for", substring = true).performClick()
        onNodeWithText("New web address…").performClick()
        assertEquals(0, rotated)                  // asks first
        onNodeWithText("Make a new one").performClick()
        assertEquals(1, rotated)
    }
}
