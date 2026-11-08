package io.nisfeb.reins

import io.nisfeb.reins.reins.Action
import io.nisfeb.reins.reins.CLIENT_PROTOCOL
import io.nisfeb.reins.reins.DiagMachine
import io.nisfeb.reins.reins.DiagnosticsInfo
import io.nisfeb.reins.reins.ErrorReport
import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.diagnosticsText
import io.nisfeb.reins.ui.WorkspaceState
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DiagnosticsTest {
    private val a = Sid("~zod", "0v1.aaaaa")
    private val b = Sid("~zod", "0v2.bbbbb")
    private val c = Sid("~bus", "0v3.ccccc")

    @Test
    fun theTextNamesAppShipMachinesLayoutErrorsAndActions() {
        val ws = WorkspaceState().open(a).open(b).openInNewTab(c).renameTab(1, "secret tab name")
        val text = diagnosticsText(DiagnosticsInfo(
            now = 0L, version = "0.2.57", platform = "desktop Linux",
            ship = "~zod", shipProtocol = 14,
            machines = listOf(
                DiagMachine("~zod", self = true, online = true, harness = "up", version = HarnessVersion("0.2.57", "d78c7f3", 14)),
                DiagMachine("~bus", self = false, online = true, harness = "up", version = HarnessVersion("0.2.50", "3678efb", 14),
                    notes = listOf("Restart pending: running 3678efb, checkout d78c7f3")),
                DiagMachine("~nec", self = false, online = false, harness = "unknown", version = null),
            ),
            workspace = ws,
            errors = listOf(ErrorReport(2_000L, "0.2.57", "desktop Linux", "refused", "send", "send refused: queue full\nmore", "trace")),
            actions = listOf(Action(1_000L, "pane.close", "sid=~zod/0v1.aaaaa by=close-button")),
        ))
        assertEquals("""
            reins diagnostics, 1970-01-01T00:00:00Z
            app: 0.2.57 (protocol $CLIENT_PROTOCOL) on desktop Linux
            ship: ~zod (desk protocol 14)

            machines:
              ~zod (this ship): online, harness up, 0.2.57 d78c7f3 protocol 14
              ~bus: online, harness up, 0.2.50 3678efb protocol 14, Restart pending: running 3678efb, checkout d78c7f3
              ~nec: offline, harness unknown

            workspace (2 tabs):
              tab 1: v(~zod/0v1.aaaaa | ~zod/0v2.bbbbb), focus ~zod/0v2.bbbbb
              tab 2 (active) named: ~bus/0v3.ccccc, focus ~bus/0v3.ccccc

            recent errors (1 of 1):
              1970-01-01T00:00:02Z refused 0.2.57: send refused: queue full (while: send)

            actions (1):
              1970-01-01T00:00:01Z pane.close sid=~zod/0v1.aaaaa by=close-button

        """.trimIndent(), text)
        assertFalse(text.contains("secret tab name"))
        assertFalse(text.contains("trace"))
    }

    @Test
    fun noWorkspaceAndNoErrorsSaySo() {
        val text = diagnosticsText(DiagnosticsInfo(0L, "0.2.57", "android 15", "~zod", null, emptyList(), null, emptyList(), emptyList()))
        listOf("desk protocol ?", "machines:\n  none", "workspace: none", "recent errors (0 of 0):\n  none", "actions (0):")
            .forEach { assert(text.contains(it)) { "missing \"$it\" in:\n$text" } }
    }
}
