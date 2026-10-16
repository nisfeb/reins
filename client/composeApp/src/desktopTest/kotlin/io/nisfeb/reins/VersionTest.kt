package io.nisfeb.reins

import io.nisfeb.reins.reins.CLIENT_PROTOCOL
import io.nisfeb.reins.reins.CLIENT_VERSION
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.DeviceInfo
import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.reins.parseDeviceInfo
import io.nisfeb.reins.reins.versionWarnings
import kotlinx.serialization.json.Json
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VersionTest {
    private val ok = HarnessVersion("0.2.0", "abc1234", CLIENT_PROTOCOL)

    @Test
    fun clientVersionMatchesGradleProperties() {
        val props = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "gradle.properties") }.first { it.exists() && it.readText().contains("reins.versionName") }
        val name = props.readLines().first { it.startsWith("reins.versionName=") }.substringAfter('=').trim()
        assertEquals(name, CLIENT_VERSION)
    }

    @Test
    fun clientProtocolMatchesTheDesk() {
        val lib = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "desk/lib/reins.hoon") }.first { it.exists() }
        val n = Regex("""\+\+  protocol  (\d+)""").find(lib.readText())!!.groupValues[1].toLong()
        assertEquals(n, CLIENT_PROTOCOL)
    }

    @Test
    fun parsesProtocolsAndHarnessVersions() {
        val info = parseDeviceInfo(Json.parseToJsonElement("""
            {"protocol":9,"devices":[{"ship":"~nec","online":true,"harness":"up","health":null,"protocol":8,
              "harnessVersion":{"version":"0.1.9","sha":"def5678","protocol":8}}],
             "self":{"ship":"~zod","health":null,"protocol":9,"harnessVersion":{"version":"0.2.0","sha":"abc1234","protocol":$CLIENT_PROTOCOL}}}
        """))
        assertEquals(9L, info.protocol)
        assertEquals(ok, info.selfHarness)
        assertEquals(8L, info.devices[0].protocol)
        assertEquals(HarnessVersion("0.1.9", "def5678", 8), info.devices[0].harnessVersion)
        val old = parseDeviceInfo(Json.parseToJsonElement("""{"devices":[{"ship":"~nec","online":true,"harness":"up"}]}"""))
        assertNull(old.protocol)
        assertNull(old.devices[0].harnessVersion)
    }

    @Test
    fun noWarningWhenEverythingMatches() {
        val info = DeviceInfo(
            listOf(Device("~nec", true, "up", protocol = CLIENT_PROTOCOL, harnessVersion = ok)),
            protocol = CLIENT_PROTOCOL, selfHarness = ok,
        )
        assertEquals(emptyList(), versionWarnings("~zod", info))
    }

    @Test
    fun warnsOnAnyMismatch() {
        val stale = HarnessVersion("0.1.9", "def5678", CLIENT_PROTOCOL - 1)
        val info = DeviceInfo(
            listOf(
                Device("~nec", true, "up", protocol = CLIENT_PROTOCOL - 1, harnessVersion = stale),
                Device("~bus", true, "up", protocol = CLIENT_PROTOCOL, harnessVersion = stale),
                Device("~old", true, "up"),
                Device("~off", false, "unknown"),                    // offline: nothing to say
            ),
            protocol = CLIENT_PROTOCOL + 1, selfHarness = stale,
        )
        val w = versionWarnings("~zod", info)
        assertTrue(w.any { it.startsWith("~zod: desk protocol ${CLIENT_PROTOCOL + 1}") }, w.toString())
        assertTrue(w.any { it.startsWith("~zod: harness 0.1.9") }, w.toString())
        assertTrue(w.any { it.startsWith("~nec: desk protocol ${CLIENT_PROTOCOL - 1}") }, w.toString())
        assertTrue(w.any { it.startsWith("~bus: harness 0.1.9") }, w.toString())
        assertTrue(w.any { it.startsWith("~old: desk too old") }, w.toString())
        assertTrue(w.none { it.startsWith("~off") }, w.toString())
    }

    @Test
    fun anOlderShipIsAnUpdate() {
        val w = versionWarnings("~zod", DeviceInfo(emptyList()))
        assertEquals(listOf("~zod: desk too old to report its protocol — update needed"), w)
    }
}

class UpdateGateTest {
    private val v = HarnessVersion("0.2.0", "abc", CLIENT_PROTOCOL)

    @Test
    fun onlyAHarnessThatReportsItsVersionCanUpdate() {
        val info = DeviceInfo(listOf(Device("~nec", true, "up", harnessVersion = v), Device("~old", true, "up")), selfHarness = v)
        assertTrue(io.nisfeb.reins.reins.canUpdateHarness("~nec", "~zod", info))
        assertTrue(io.nisfeb.reins.reins.canUpdateHarness("~zod", "~zod", info))
        assertTrue(!io.nisfeb.reins.reins.canUpdateHarness("~old", "~zod", info))
        assertTrue(!io.nisfeb.reins.reins.canUpdateHarness("~nec", "~zod", null))
    }

    @Test
    fun runningOnCountsOneHost() {
        val a = io.nisfeb.reins.reins.Sid("~zod", "0v1")
        val b = io.nisfeb.reins.reins.Sid("~zod", "0v2")
        val rows = listOf(
            io.nisfeb.reins.reins.SessionSummary(a, "~nec", "echo", "/", "running", 0),
            io.nisfeb.reins.reins.SessionSummary(b, "~bus", "echo", "/", "running", 0),
        )
        assertEquals(1, io.nisfeb.reins.reins.runningOn("~nec", rows, emptyMap()))
        assertEquals(0, io.nisfeb.reins.reins.runningOn("~nec", rows, mapOf(a to "done")))
    }
}
