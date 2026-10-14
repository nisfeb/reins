package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.DeviceInfo
import io.nisfeb.reins.reins.AlertKind
import io.nisfeb.reins.reins.Health
import io.nisfeb.reins.reins.HealthAlert
import io.nisfeb.reins.reins.HealthAlerts
import io.nisfeb.reins.reins.HealthLevel
import io.nisfeb.reins.reins.HealthThresholdAlerts
import io.nisfeb.reins.reins.machineAlerts
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.Notice
import io.nisfeb.reins.reins.NotifyPrefs
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.healthLine
import io.nisfeb.reins.reins.healthStatus
import io.nisfeb.reins.reins.noticeText
import io.nisfeb.reins.reins.parseDeviceInfo
import io.nisfeb.reins.reins.parseDevices
import io.nisfeb.reins.reins.Sample
import io.nisfeb.reins.reins.parseHistoryAll
import io.nisfeb.reins.reins.sparkFractions
import io.nisfeb.reins.reins.sparkSeries
import io.nisfeb.reins.urbit.MemoryPrefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HealthTest {
    private val now = 1_000_000L
    private val good = Health(diskFreeMb = 50_000, load1 = 40, memFreeMb = 4_000, memTotalMb = 16_000,
        pierMb = 12_000, uptimeS = 3_600, comet = "active", at = now - 30)

    @Test
    fun greenWhenEverythingIsFine() {
        assertEquals(HealthLevel.Green, healthStatus(true, "up", good, now).level)
    }

    @Test
    fun diskThresholds() {
        assertEquals(HealthLevel.Amber, healthStatus(true, "up", good.copy(diskFreeMb = 10 * 1024 - 1), now).level)
        assertEquals(HealthLevel.Green, healthStatus(true, "up", good.copy(diskFreeMb = 10 * 1024), now).level)
        val red = healthStatus(true, "up", good.copy(diskFreeMb = 3 * 1024 - 1), now)
        assertEquals(HealthLevel.Red, red.level)
        assertTrue(red.reasons.any { it.startsWith("disk") }, red.reasons.toString())
        assertEquals(HealthLevel.Amber, healthStatus(true, "up", good.copy(diskFreeMb = 3 * 1024), now).level)
    }

    @Test
    fun lowMemoryIsAmber() {
        assertEquals(HealthLevel.Amber, healthStatus(true, "up", good.copy(memFreeMb = 1023), now).level)
        assertEquals(HealthLevel.Green, healthStatus(true, "up", good.copy(memFreeMb = 1024), now).level)
    }

    @Test
    fun offlineOrHarnessDownIsRed() {
        assertEquals(HealthLevel.Red, healthStatus(false, "unknown", good, now).level)
        assertEquals(HealthLevel.Red, healthStatus(false, "up", null, now).level)
        assertEquals(HealthLevel.Red, healthStatus(true, "down", good, now).level)
        assertEquals(listOf("offline"), healthStatus(false, "up", good, now).reasons)
    }

    @Test
    fun aSilentHarnessIsRedAndNoReportIsUnknown() {
        assertEquals(HealthLevel.Red, healthStatus(true, "up", good.copy(at = now - 301), now).level)
        assertEquals(HealthLevel.Unknown, healthStatus(true, "up", null, now).level)
    }

    @Test
    fun aStoppedCometIsAmber() {
        assertEquals(HealthLevel.Amber, healthStatus(true, "up", good.copy(comet = "inactive"), now).level)
        assertEquals(HealthLevel.Green, healthStatus(true, "up", good.copy(comet = ""), now).level)
    }

    @Test
    fun healthLineIsCompact() {
        assertEquals("disk 48.8G · mem 3.9G · load 0.40 · pier 11.7G · up 1h0m · comet active", healthLine(good))
    }

    @Test
    fun loadIsTheRealNumberNotTheWireHundredths() {
        // the harness reports the 1-minute load x100: 279 is a load of 2.79
        val h = good.copy(load1 = 279)
        assertEquals(2.79, h.load, 1e-9)
        assertTrue(healthLine(h).contains("load 2.79"), healthLine(h))
        assertTrue(healthLine(good.copy(load1 = 5)).contains("load 0.05"))
        assertEquals(HealthLevel.Green, healthStatus(true, "up", h, now).level)
    }

    @Test
    fun alertsOnlyOnATransitionIntoRed() {
        val a = HealthAlerts()
        val red = healthStatus(false, "up", null, now)
        val green = healthStatus(true, "up", good, now)
        assertEquals(emptyList(), a.update(mapOf("~nec" to red)))           // first sight: no transition
        assertEquals(emptyList(), a.update(mapOf("~nec" to green)))
        val n = a.update(mapOf("~nec" to red))
        assertEquals(listOf(Notice.MachineHealth("~nec", listOf("offline"))), n)
        assertEquals(emptyList(), a.update(mapOf("~nec" to red)))           // still red: once only
        a.update(mapOf("~nec" to green))
        assertEquals(1, a.update(mapOf("~nec" to red)).size)                // a new transition
    }

    @Test
    fun machineAlertsNothingWhenHealthyOrDataMissing() {
        // all fine: no alerts
        assertEquals(emptyList(), machineAlerts(good, Sample(now, good.diskFreeMb, good.memFreeMb, 10)))
        // no health and no sample: nothing to judge
        assertEquals(emptyList(), machineAlerts(null, null))
    }

    @Test
    fun machineAlertsRamOverNinetyPercentUsed() {
        // 16G total, 1.5G free -> ~90.6% used: alert
        val tight = good.copy(memTotalMb = 16_000, memFreeMb = 1_500)
        val a = machineAlerts(tight, null)
        assertEquals(listOf(AlertKind.Ram), a.map { it.kind })
        assertTrue(a.single().label.lowercase().contains("ram") || a.single().label.lowercase().contains("mem"), a.toString())
        // 2G free -> 87.5% used: no alert
        assertEquals(emptyList(), machineAlerts(good.copy(memTotalMb = 16_000, memFreeMb = 2_000), null))
        // missing total: no alert
        assertEquals(emptyList(), machineAlerts(good.copy(memTotalMb = 0, memFreeMb = 0), null))
    }

    @Test
    fun machineAlertsDiskWhenNearlyFull() {
        // free below the client's red floor (3G): disk alert
        val a = machineAlerts(good.copy(diskFreeMb = 3 * 1024 - 1), null)
        assertEquals(listOf(AlertKind.Disk), a.map { it.kind })
        assertTrue(a.single().label.lowercase().contains("disk"), a.toString())
        // comfortably above the floor: none
        assertEquals(emptyList(), machineAlerts(good.copy(diskFreeMb = 50_000), null))
    }

    @Test
    fun machineAlertsUsageNearCapOrLimited() {
        // highest five-hour window at/over 90%: usage alert
        val near = machineAlerts(good, Sample(now, good.diskFreeMb, good.memFreeMb, 90))
        assertEquals(listOf(AlertKind.Usage), near.map { it.kind })
        // well under: none
        assertEquals(emptyList(), machineAlerts(good, Sample(now, good.diskFreeMb, good.memFreeMb, 50)))
        // unknown usage, not limited: none
        assertEquals(emptyList(), machineAlerts(good, Sample(now, good.diskFreeMb, good.memFreeMb, null)))
        // the limited flag alone raises it even when the sample is low or unknown
        assertEquals(listOf(AlertKind.Usage),
            machineAlerts(good, Sample(now, good.diskFreeMb, good.memFreeMb, 10), limited = true).map { it.kind })
        assertEquals(listOf(AlertKind.Usage),
            machineAlerts(good, Sample(now, good.diskFreeMb, good.memFreeMb, null), limited = true).map { it.kind })
    }

    @Test
    fun machineAlertsReportsEachCrossingSeparately() {
        val bad = good.copy(diskFreeMb = 100, memTotalMb = 16_000, memFreeMb = 500)
        val a = machineAlerts(bad, Sample(now, 100, 500, 95), limited = true)
        assertEquals(setOf(AlertKind.Disk, AlertKind.Ram, AlertKind.Usage), a.map { it.kind }.toSet())
    }

    @Test
    fun healthAlertEdgeNotifiesOnceAndRespectsThePref() {
        val tracker = HealthThresholdAlerts()
        val alerts = listOf(HealthAlert(AlertKind.Disk, "disk nearly full"))
        // false->true: one notice
        assertEquals(
            listOf(Notice.HealthAlert("~nec", listOf("disk nearly full"))),
            tracker.update(mapOf("~nec" to alerts), NotifyPrefs()),
        )
        // still crossed: no second notice
        assertEquals(emptyList(), tracker.update(mapOf("~nec" to alerts), NotifyPrefs()))
        // cleared then crossed again: a fresh notice
        tracker.update(mapOf("~nec" to emptyList()), NotifyPrefs())
        assertEquals(1, tracker.update(mapOf("~nec" to alerts), NotifyPrefs()).size)
        // the pref off: tracked, never raised
        val off = HealthThresholdAlerts()
        assertEquals(emptyList(), off.update(mapOf("~nec" to alerts), NotifyPrefs(healthAlert = false)))
    }

    @Test
    fun healthAlertPrefIsOnByDefaultAndPersists() {
        assertTrue(NotifyPrefs().healthAlert)
        val p = MemoryPrefs()
        NotifyPrefs(healthAlert = false).save(p)
        assertFalse(NotifyPrefs.load(p).healthAlert)
        assertTrue(NotifyPrefs.load(MemoryPrefs()).healthAlert)
    }

    @Test
    fun parseDevicesReadsHealthAndSelf() {
        val el = Json.parseToJsonElement("""
            {"devices":[{"ship":"~nec","online":true,"harness":"up","health":{"diskFreeMb":100,"load1":20,
              "memFreeMb":30,"memTotalMb":40,"pierMb":50,"uptimeS":60,"comet":"active","at":70}},
              {"ship":"~bus","online":false,"harness":"unknown","health":null},
              {"ship":"~old","online":true,"harness":"up"}],
             "self":{"ship":"~zod","health":{"diskFreeMb":1,"load1":2,"memFreeMb":3,"memTotalMb":4,
              "pierMb":5,"uptimeS":6,"comet":"","at":7}}}
        """)
        val info = parseDeviceInfo(el)
        assertEquals(Health(100, 20, 30, 40, 50, 60, "active", 70), info.devices[0].health)
        assertNull(info.devices[1].health)
        assertNull(info.devices[2].health)
        assertEquals(Health(1, 2, 3, 4, 5, 6, "", 7), info.self)
        assertEquals(info.devices, parseDevices(el))
        // an older ship: no self, no health
        val old = parseDeviceInfo(Json.parseToJsonElement("""{"devices":[{"ship":"~nec","online":true,"harness":"up"}]}"""))
        assertNull(old.self)
        assertEquals(listOf(Device("~nec", true, "up")), old.devices)
    }

    @Test
    fun healthAlertsArePrefOnByDefaultAndNamedForTheMachine() {
        assertTrue(NotifyPrefs().health)
        val p = MemoryPrefs()
        NotifyPrefs(health = false).save(p)
        assertFalse(NotifyPrefs.load(p).health)
        assertTrue(NotifyPrefs.load(MemoryPrefs()).health)
        val (title, body) = noticeText(Notice.MachineHealth("~sampel-palnet-sampel-palnet--fadsyr-sampel", listOf("disk 1.0G free")), "ignored")
        assertEquals("~sampel--sampel is unhealthy", title)
        assertEquals("disk 1.0G free", body)
    }

    private class Feed(var info: DeviceInfo) : SessionFeed {
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
        override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices() = info.devices
        override suspend fun deviceInfo() = info
    }

    @Test
    fun storeRaisesAHealthNoticeOnceWhenAMachineGoesRed() = runTest {
        val disp = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val up = Device("~nec", true, "up", good.copy(at = now - 10))
        val feed = Feed(DeviceInfo(listOf(up), self = good.copy(at = now - 10)))
        val store = ReinsStore(feed, disp, "~zod", clock = { now * 1000 })
        val got = mutableListOf<Notice>()
        val job = launch { store.notices.collect { got.add(it) } }
        store.refreshDevices(); advanceUntilIdle()
        assertEquals(up, store.devices.value.single())
        assertEquals(good.copy(at = now - 10), store.selfHealth.value)
        feed.info = DeviceInfo(listOf(up.copy(online = false)), self = good.copy(at = now - 10))
        store.refreshDevices(); advanceUntilIdle()
        store.refreshDevices(); advanceUntilIdle()
        assertEquals(listOf<Notice>(Notice.MachineHealth("~nec", listOf("offline"))), got)
        // off in prefs: tracked, not raised
        store.notifyPrefs = NotifyPrefs(health = false)
        feed.info = DeviceInfo(listOf(up), self = good.copy(at = now - 10)); store.refreshDevices(); advanceUntilIdle()
        feed.info = DeviceInfo(listOf(up.copy(harness = "down")), self = good.copy(at = now - 10)); store.refreshDevices(); advanceUntilIdle()
        assertEquals(1, got.size)
        job.cancel()
        store.dispose()
    }

    @Test
    fun historyParsesByShip() {
        val el = Json.parseToJsonElement(
            """{"~nec":[[1000,2000,900,null],[1300,1900,800,42],["bad"]],"~zod":[[1000,5,6,7]]}""",
        )
        assertEquals(
            mapOf(
                "~nec" to listOf(Sample(1000, 2000, 900, null), Sample(1300, 1900, 800, 42)),
                "~zod" to listOf(Sample(1000, 5, 6, 7)),
            ),
            parseHistoryAll(el),
        )
        assertEquals(emptyMap(), parseHistoryAll(Json.parseToJsonElement("[]")))
    }

    @Test
    fun usageParsesWindowsAndSpendByShip() {
        val el = Json.parseToJsonElement("""
            {"~nec":{"accounts":[{"account":"work","at":1300,"windows":[
               {"window":"five-hour","util":42,"resets":1700,"status":"allowed"},
               {"window":"seven-day","util":88,"resets":9000,"status":"allowed-warning"}]}],
             "spend":{"today":123,"cap":500,"remaining":377}}}
        """)
        val u = io.nisfeb.reins.reins.parseUsageAll(el)
        val nec = u["~nec"]!!
        assertEquals(io.nisfeb.reins.reins.SpendInfo(123, 500, 377), nec.spend)
        assertEquals("work", nec.accounts[0].account)
        assertEquals(
            io.nisfeb.reins.reins.UsageWindow("five-hour", 42, 1700, "allowed"),
            nec.accounts[0].windows[0],
        )
        assertEquals(88, nec.accounts[0].windows[1].util)
        assertEquals(emptyMap(), io.nisfeb.reins.reins.parseUsageAll(Json.parseToJsonElement("{}")))
    }

    @Test
    fun devicesCarryNoHistory() {
        val info = parseDeviceInfo(Json.parseToJsonElement("""{"devices":[{"ship":"~nec","online":true,"harness":"up"}]}"""))
        assertEquals(Device("~nec", true, "up"), info.devices.single())
    }

    private class HistFeed(var hist: Map<String, List<Sample>>) : SessionFeed {
        var historyCalls = 0
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
        override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices() = emptyList<Device>()
        override suspend fun history(): Map<String, List<Sample>> { historyCalls++; return hist }
    }

    @Test
    fun historyIsFetchedAtMostEveryFiveMinutesAndNotByDevicePolls() = runTest {
        val disp = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        var ms = now * 1000
        val feed = HistFeed(mapOf("~nec" to listOf(Sample(1, 2, 3, null))))
        val store = ReinsStore(feed, disp, "~zod", clock = { ms })
        store.refreshDevices(); advanceUntilIdle()
        assertEquals(0, feed.historyCalls)
        store.refreshHistoryIfStale(); advanceUntilIdle()
        assertEquals(1, feed.historyCalls)
        assertEquals(feed.hist, store.history.value)
        ms += 299_000
        store.refreshHistoryIfStale(); advanceUntilIdle()
        assertEquals(1, feed.historyCalls)
        ms += 1_000
        store.refreshHistoryIfStale(); advanceUntilIdle()
        assertEquals(2, feed.historyCalls)
        store.dispose()
    }

    @Test
    fun sparkFractionsSpanMinToMax() {
        assertEquals(listOf(0f, 0.5f, 1f), sparkFractions(listOf(10, 15, 20)))
        assertEquals(listOf(0.5f, 0.5f), sparkFractions(listOf(7, 7)))
        assertEquals(emptyList(), sparkFractions(listOf(7)))
    }

    @Test
    fun sparkSeriesShowsClaudeOnlyWhenKnown() {
        val h = listOf(Sample(1, 100, 10, null), Sample(2, 90, 20, null))
        assertEquals(listOf("disk" to listOf(100L, 90L), "mem" to listOf(10L, 20L)), sparkSeries(h))
        val u = listOf(Sample(1, 100, 10, 30), Sample(2, 90, 20, null), Sample(3, 80, 30, 50))
        assertEquals("claude" to listOf(30L, 50L), sparkSeries(u).last())
        assertEquals(emptyList(), sparkSeries(h.take(1)))
    }
}
