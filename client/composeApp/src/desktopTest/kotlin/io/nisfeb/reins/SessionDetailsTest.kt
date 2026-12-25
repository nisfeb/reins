package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.HealthLevel
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StartInfo
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.sessionDetails
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SessionDetailsTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val sid = Sid("~zod", "0v3.abcde.fghij")
    private val now = 1_800_000_000L
    private val summary = SessionSummary(
        sid, host = "~lodnyd-daplyd--dozzod-nisfeb", agentId = "claude-code", cwd = "/home/me/src/reins",
        status = "running", events = 42, project = "personal/reins", account = "work", mode = "auto",
        opts = """{"fleet":"reins-dev"}""", created = now - 7_200, active = now - 90,
    )
    private val log = listOf(
        0L to SessionEvent.Output(OutputContent.Raw("""{"claudeSession":"c0ffee-1234"}""")),
        1L to SessionEvent.Status("running", "turn done"),
        2L to SessionEvent.Output(OutputContent.Usage(12_000, 400, 0, 0.31)),
    )
    private val state = SessionUiState(log = log, status = "running", model = "opus")
    private val devices = listOf(Device("~lodnyd-daplyd--dozzod-nisfeb", online = true, harness = "up"))

    private fun value(rows: List<io.nisfeb.reins.ui.DetailRow>, label: String) = rows.firstOrNull { it.label == label }

    @Test
    fun detailsComeFromTheSummaryTheStartAndTheDevices() {
        val rows = sessionDetails(sid, summary, null, state, devices, "~zod", now)
        assertEquals("personal/reins", value(rows, "Project")?.value)
        assertEquals("/home/me/src/reins", value(rows, "Directory")?.value)
        assertTrue(value(rows, "Directory")!!.copyable)
        assertEquals("~lodnyd--nisfeb · ~lodnyd-daplyd--dozzod-nisfeb", value(rows, "Machine")?.value)
        assertEquals("harness up", value(rows, "Harness")?.value)
        // the same dot the Devices tab shows: no health report yet is unknown
        assertEquals(HealthLevel.Unknown, value(rows, "Harness")?.level)
        assertEquals("claude-code", value(rows, "Agent")?.value)
        assertEquals("work", value(rows, "Account")?.value)
        assertEquals("opus", value(rows, "Model")?.value)
        assertEquals("Auto", value(rows, "Permission mode")?.value)
        assertEquals("running · turn done", value(rows, "Status")?.value)
        assertTrue(value(rows, "Created")!!.value.startsWith("2h ago · "))
        assertTrue(value(rows, "Last active")!!.value.startsWith("1m ago · "))
        assertEquals("42", value(rows, "Events")?.value)
        assertEquals("c0ffee-1234", value(rows, "Claude session")?.value)
        assertTrue(value(rows, "Claude session")!!.copyable)
        assertEquals("~zod/0v3.abcde.fghij", value(rows, "Session id")?.value)
        assertEquals("reins-dev", value(rows, "Fleet set")?.value)
        assertEquals("12.4k tok · \$0.31", value(rows, "Usage")?.value)
    }

    @Test
    fun aSessionKnownOnlyFromItsStartStillHasDetails() {
        val start = StartInfo("~zod", "/tmp/x", "personal", "demo", mode = "plan", model = "sonnet")
        val rows = sessionDetails(sid, null, start, SessionUiState(), emptyList(), "~zod", now)
        assertEquals("demo", value(rows, "Project")?.value)
        assertEquals("/tmp/x", value(rows, "Directory")?.value)
        assertEquals("~zod (this ship)", value(rows, "Machine")?.value)
        assertEquals("personal", value(rows, "Account")?.value)
        assertEquals("sonnet", value(rows, "Model")?.value)
        assertEquals("Plan", value(rows, "Permission mode")?.value)
        // nothing known, nothing shown
        assertNull(value(rows, "Claude session"))
        assertNull(value(rows, "Fleet set"))
        assertNull(value(rows, "Usage"))
        assertNull(value(rows, "Harness"))
    }

    @Test
    fun anOfflineMachineIsRed() {
        val rows = sessionDetails(sid, summary, null, state,
            listOf(Device("~lodnyd-daplyd--dozzod-nisfeb", online = false, harness = "down")), "~zod", now)
        assertEquals(HealthLevel.Red, value(rows, "Harness")?.level)
        assertEquals("offline", value(rows, "Harness")?.value)
    }

    @Test
    fun tappingTheTitleShowsTheDetails() = runComposeUiTest {
        val rows = sessionDetails(sid, summary, null, state, devices, "~zod", now)
        setContent { SessionScreen("personal/reins", state, {}, { _, _ -> }, {}, {}, details = rows) }
        onNodeWithContentDescription("Session details").performClick()
        onNodeWithText("~lodnyd--nisfeb · ~lodnyd-daplyd--dozzod-nisfeb").assertExists()
        onNodeWithText("Ids for bug reports").performClick()
        onNodeWithText("c0ffee-1234").assertExists()
    }
}
