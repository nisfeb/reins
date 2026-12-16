package io.nisfeb.reins.reins

/** A machine's state at a glance: the Devices tab's dot, and what alerts. */
enum class HealthLevel { Green, Amber, Red, Unknown }

data class HealthStatus(val level: HealthLevel, val reasons: List<String>)

/** Disk free under this many MB is amber; under [DISK_RED_MB], red. */
const val DISK_AMBER_MB = 10L * 1024
const val DISK_RED_MB = 3L * 1024
/** Memory free under this many MB is amber. */
const val MEM_AMBER_MB = 1024L
/** A harness reports every minute; a report older than this means it went quiet. */
const val HEALTH_STALE_S = 300L

/**
 * RAM used at or above this percent of total crosses the P2 memory alert.
 * ponytail: a harness-config override for these thresholds is out of scope
 * for this stage; the client holds the only defaults for now.
 */
const val RAM_ALERT_PCT = 90L

/**
 * The worst five-hour Claude window at or above this percent is near its cap.
 * The latest sample's [Sample.usage] already is "the machine's highest
 * five-hour Claude use in percent", so no extra data is fetched.
 */
const val USAGE_ALERT_PCT = 90L

/**
 * How a machine is: red when it is offline, its harness is down or has gone
 * quiet, or its disk is nearly full; amber when disk or memory runs low or
 * its comet's unit is not active; unknown without a health report (an older
 * harness); else green. [now] is unix seconds.
 */
fun healthStatus(online: Boolean, harness: String, h: Health?, now: Long): HealthStatus {
    if (!online) return HealthStatus(HealthLevel.Red, listOf("offline"))
    if (harness == "down") return HealthStatus(HealthLevel.Red, listOf("harness down"))
    if (h == null) return HealthStatus(HealthLevel.Unknown, listOf("no health report"))
    if (h.at > 0 && now - h.at > HEALTH_STALE_S) {
        return HealthStatus(HealthLevel.Red, listOf("harness silent ${duration(now - h.at)}"))
    }
    val red = mutableListOf<String>()
    val amber = mutableListOf<String>()
    when {
        h.diskFreeMb < DISK_RED_MB -> red += "disk ${gb(h.diskFreeMb)} free"
        h.diskFreeMb < DISK_AMBER_MB -> amber += "disk ${gb(h.diskFreeMb)} free"
    }
    if (h.memFreeMb < MEM_AMBER_MB) amber += "mem ${gb(h.memFreeMb)} free"
    if (h.comet.isNotBlank() && h.comet != "active") amber += "comet ${h.comet}"
    return when {
        red.isNotEmpty() -> HealthStatus(HealthLevel.Red, red + amber)
        amber.isNotEmpty() -> HealthStatus(HealthLevel.Amber, amber)
        else -> HealthStatus(HealthLevel.Green, emptyList())
    }
}

/** Combine [healthStatus] with a host's live [WatchdogHost] dead-man's switch and service checks. */
fun watchdogHealthStatus(online: Boolean, harness: String, h: Health?, w: WatchdogHost?, now: Long): HealthStatus {
    val base = healthStatus(online, harness, h, now)
    if (w == null) return base
    val red = mutableListOf<String>()
    val amber = mutableListOf<String>()
    if (w.hostDown) {
        val age = w.downSince?.let { duration((now - it).coerceAtLeast(0)) } ?: "?"
        red += "host silent $age"
    }
    w.checks.forEach { c ->
        when (c.status) {
            "fail" -> red += "${c.name}: ${c.detail.ifBlank { "fail" }}"
            "warn" -> amber += "${c.name}: ${c.detail.ifBlank { "warn" }}"
        }
    }
    if (base.level == HealthLevel.Red) red.addAll(0, base.reasons)
    else if (base.level == HealthLevel.Amber) amber.addAll(0, base.reasons)
    return when {
        red.isNotEmpty() -> HealthStatus(HealthLevel.Red, red + amber)
        amber.isNotEmpty() -> HealthStatus(HealthLevel.Amber, amber)
        else -> base
    }
}

/** One dense line of a machine's health, e.g. `disk 48.8G · mem 3.9G · load 0.40 · …`. */
fun healthLine(h: Health): String = buildList {
    add("disk ${gb(h.diskFreeMb)}")
    add("mem ${gb(h.memFreeMb)}")
    add("load ${loadText(h.load)}")
    add("pier ${gb(h.pierMb)}")
    add("up ${duration(h.uptimeS)}")
    if (h.comet.isNotBlank()) add("comet ${h.comet}")
}.joinToString(" · ")

/**
 * A machine's sparklines from its [history]: disk and memory free, and its
 * Claude usage when any sample knows it. A series needs two points.
 */
fun sparkSeries(history: List<Sample>): List<Pair<String, List<Long>>> = listOf(
    "disk" to history.map { it.diskFreeMb },
    "mem" to history.map { it.memFreeMb },
    "claude" to history.mapNotNull { it.usage },
).filter { it.second.size >= 2 }

/** Each value's place between the series' min (0) and max (1); a flat series sits at 0.5. */
fun sparkFractions(values: List<Long>): List<Float> {
    if (values.size < 2) return emptyList()
    val lo = values.min()
    val span = values.max() - lo
    return values.map { if (span == 0L) 0.5f else (it - lo).toFloat() / span }
}

/** A load average with two decimals, locale-free: 2.79. */
private fun loadText(load: Double): String {
    val hundredths = kotlin.math.round(load.coerceAtLeast(0.0) * 100).toLong()
    return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}"
}

/** MB as GB with one decimal, rounded down. */
private fun gb(mb: Long): String {
    val tenths = mb.coerceAtLeast(0) * 10 / 1024
    return "${tenths / 10}.${tenths % 10}G"
}

private fun duration(s: Long): String = when {
    s >= 86_400 -> "${s / 86_400}d${s % 86_400 / 3600}h"
    s >= 3600 -> "${s / 3600}h${s % 3600 / 60}m"
    s >= 60 -> "${s / 60}m"
    else -> "${s}s"
}

/** A kind of P2 threshold a machine can cross. */
enum class AlertKind { Disk, Ram, Usage }

/** One crossed threshold on a machine: its [kind] and a short human [label]. */
data class HealthAlert(val kind: AlertKind, val label: String)

/**
 * The P2 threshold alerts a machine crosses right now, derived client-side
 * from its latest [health] and [sample] (and the Claude account's [limited]
 * flag). Pure, so it is unit-tested. No alert when the data it needs is
 * missing. Thresholds are the client's own defaults (see the consts above);
 * ponytail: a harness-config override is out of scope for this stage.
 *
 * - Ram: used >= [RAM_ALERT_PCT]% of total (needs [Health.memTotalMb] > 0).
 * - Disk: free below the client's red floor [DISK_RED_MB]. The wire carries
 *   no disk total, so a true "used > 90%" cannot be computed here; the
 *   near-full floor is the client's equivalent "disk pressure" signal until
 *   a disk total is added upstream (out of scope for this stage).
 * - Usage: the Claude account is [limited], or the latest sample's highest
 *   five-hour window is at/over [USAGE_ALERT_PCT]%.
 */
fun machineAlerts(health: Health?, sample: Sample?, limited: Boolean = false): List<HealthAlert> = buildList {
    if (health != null) {
        if (health.diskFreeMb < DISK_RED_MB) add(HealthAlert(AlertKind.Disk, "disk ${gb(health.diskFreeMb)} free"))
        if (health.memTotalMb > 0) {
            val usedPct = (health.memTotalMb - health.memFreeMb) * 100 / health.memTotalMb
            if (usedPct >= RAM_ALERT_PCT) add(HealthAlert(AlertKind.Ram, "RAM ${usedPct}% used"))
        }
    }
    val near = sample?.usage?.let { it >= USAGE_ALERT_PCT } == true
    if (limited || near) {
        val label = if (limited) "Claude usage limited"
        else "Claude usage ${sample?.usage}%"
        add(HealthAlert(AlertKind.Usage, label))
    }
}

/**
 * Whether any Claude account on [usage] is rate-limited now: a window the
 * provider is rejecting, and whose reset has not passed (a quiet account's
 * last report can outlive its window). Null usage (an older desk) is not limited.
 */
fun usageLimited(usage: DeviceUsage?, nowSec: Long = nowSeconds()): Boolean =
    usage?.accounts.orEmpty().any { a -> a.windows.any { it.asOf(nowSec).status == "rejected" } }

/**
 * Raises a notice when a machine turns red: once per transition, never
 * again while it stays red, and not for a machine first seen red.
 */
class HealthAlerts {
    private val last = mutableMapOf<String, HealthLevel>()

    fun update(statuses: Map<String, HealthStatus>): List<Notice.MachineHealth> =
        statuses.mapNotNull { (ship, st) ->
            val prev = last.put(ship, st.level)
            if (st.level == HealthLevel.Red && prev != null && prev != HealthLevel.Red) {
                Notice.MachineHealth(ship, st.reasons)
            } else null
        }
}

/**
 * P2: raises a [Notice.HealthAlert] when a machine first crosses any threshold
 * ([machineAlerts] goes from none to some), once per false->true edge, never
 * again while it stays crossed, and not when the [NotifyPrefs.healthAlert]
 * pref is off (the crossing is still tracked so it does not fire later). It
 * mirrors F3's edge-notification approach so one refresh notifies at most once.
 */
class HealthThresholdAlerts {
    private var crossed = mutableSetOf<String>()

    fun update(alerts: Map<String, List<HealthAlert>>, prefs: NotifyPrefs): List<Notice.HealthAlert> {
        val raised = mutableListOf<Notice.HealthAlert>()
        alerts.forEach { (ship, list) ->
            val had = ship in crossed
            if (list.isNotEmpty()) {
                crossed.add(ship)
                if (!had && prefs.healthAlert) raised += Notice.HealthAlert(ship, list.map { it.label })
            } else {
                crossed.remove(ship)
            }
        }
        return raised
    }
}
