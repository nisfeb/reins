package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Health
import io.nisfeb.reins.reins.HealthLevel
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.WatchdogCheck
import io.nisfeb.reins.reins.WatchdogHost
import io.nisfeb.reins.reins.mayPlaceWork
import io.nisfeb.reins.reins.parseDeviceInfo
import io.nisfeb.reins.reins.parseWatchdogAll
import io.nisfeb.reins.reins.placeableMachines
import io.nisfeb.reins.reins.watchdogHealthStatus
import io.nisfeb.reins.reins.watchdogMute
import io.nisfeb.reins.reins.watchdogUnmute
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchdogTest {
    @Test
    fun parseDeviceInfoReadsRoleAndExcludesWatcherFromWorkPlacement() {
        val raw = Json.parseToJsonElement(
            """{
                "protocol": 22,
                "self": {"ship": "~zod", "state": "active", "role": "host"},
                "devices": [
                    {"ship": "~nec", "online": true, "harness": "up", "state": "active", "role": "host"},
                    {"ship": "~bud", "online": true, "harness": "up", "state": "active", "role": "watcher"}
                ]
            }""",
        )
        val info = parseDeviceInfo(raw)
        assertEquals(2, info.devices.size)
        assertFalse(info.devices[0].isWatcher)
        assertTrue(info.devices[1].isWatcher)
        assertTrue(mayPlaceWork("~nec", "~zod", MachineState.Active, info.devices))
        assertFalse(mayPlaceWork("~bud", "~zod", MachineState.Active, info.devices))
        assertEquals(listOf("~zod", "~nec"), placeableMachines("~zod", MachineState.Active, info.devices))
    }

    @Test
    fun parseWatchdogAllAndHealthStatusReflectHostDownAndChecks() {
        val raw = Json.parseToJsonElement(
            """{
                "~bud": {
                    "name": "beelink",
                    "role": "watcher",
                    "enabled": true,
                    "intervalS": 60,
                    "missAfterS": 180,
                    "remindS": 3600,
                    "lastBeat": 1000,
                    "hostDown": false,
                    "downSince": null,
                    "hostAlerted": false,
                    "hostMuted": false,
                    "hostMuteUntil": null,
                    "heartbeatMuted": false,
                    "checks": [
                        {"id": "ha", "name": "Home Assistant HTTP", "severity": "critical", "status": "fail", "detail": "HTTP 503", "latencyMs": 42, "streak": 2, "since": 940, "alerted": true, "muted": false, "muteUntil": null},
                        {"id": "ai", "name": "AI sidecars", "severity": "warn", "status": "warn", "detail": "wyoming: failed", "latencyMs": 5, "streak": 1, "since": 1000, "alerted": false, "muted": true, "muteUntil": 2800}
                    ]
                }
            }""",
        )
        val map = parseWatchdogAll(raw)
        val w = map["~bud"]!!
        assertEquals("beelink", w.name)
        assertTrue(w.isWatcher)
        assertEquals(2, w.checks.size)
        assertEquals(42L, w.checks[0].latencyMs)
        assertTrue(w.checks[1].muted)

        val h = Health(diskFreeMb = 50_000, load1 = 20, memFreeMb = 8_000, memTotalMb = 16_000, pierMb = 200, uptimeS = 600, comet = "active", at = 1000)
        val st = watchdogHealthStatus(true, "up", h, w, now = 1020)
        assertEquals(HealthLevel.Red, st.level)
        assertTrue(st.reasons.any { "Home Assistant HTTP" in it })

        val downSt = watchdogHealthStatus(true, "up", h, w.copy(hostDown = true, downSince = 800, checks = emptyList()), now = 1020)
        assertEquals(HealthLevel.Red, downSt.level)
        assertTrue(downSt.reasons.any { "host silent" in it })
    }

    @Test
    fun muteAndUnmutePokeBuilders() {
        val m1 = watchdogMute("~bud", null, 30)
        assertEquals("mute", m1["action"]?.jsonPrimitive?.content)
        assertEquals("~bud", m1["ship"]?.jsonPrimitive?.content)
        assertNull(m1["check"])
        assertEquals(30, m1["minutes"]?.jsonPrimitive?.intOrNull)

        val m2 = watchdogMute("~bud", "ha", null)
        assertEquals("ha", m2["check"]?.jsonPrimitive?.content)
        assertNull(m2["minutes"])

        val u = watchdogUnmute("~bud", "ha")
        assertEquals("unmute", u["action"]?.jsonPrimitive?.content)
        assertEquals("ha", u["check"]?.jsonPrimitive?.content)
    }
}
