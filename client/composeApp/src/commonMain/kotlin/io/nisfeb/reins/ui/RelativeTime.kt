package io.nisfeb.reins.ui

/**
 * [t] (unix seconds) as it reads from [now]: "just now", "12 min ago",
 * "2 h ago", "yesterday", "3 days ago", or ahead "in under a minute",
 * "in 12 min", "in 2 h", "tomorrow", "in 3 days".
 */
fun relativeTime(now: Long, t: Long): String {
    val d = t - now
    val s = kotlin.math.abs(d)
    if (d > 0) return when {
        s < 60 -> "in under a minute"
        s < 3_600 -> "in ${s / 60} min"
        s < 86_400 -> "in ${s / 3_600} h"
        s < 2 * 86_400 -> "tomorrow"
        else -> "in ${s / 86_400} days"
    }
    return when {
        s < 60 -> "just now"
        s < 3_600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3_600} h ago"
        s < 2 * 86_400 -> "yesterday"
        else -> "${s / 86_400} days ago"
    }
}

/** [t] (unix seconds) as a local clock time, "2027-01-15 08:00". */
fun clockTime(t: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
    java.time.Instant.ofEpochSecond(t).atZone(zone)
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", java.util.Locale.ROOT))

/**
 * A transcript row's time, [ms] (unix ms) in [zone]: "14:03" on [today],
 * else "Oct 29 14:03".
 */
fun rowTime(
    ms: Long,
    today: java.time.LocalDate,
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    locale: java.util.Locale = java.util.Locale.getDefault(),
): String {
    val t = java.time.Instant.ofEpochMilli(ms).atZone(zone)
    val pattern = if (t.toLocalDate() == today) "HH:mm" else "MMM d HH:mm"
    return t.format(java.time.format.DateTimeFormatter.ofPattern(pattern, locale))
}

/** The day [nowMs] (unix ms) falls on in [zone]. */
fun dayOf(nowMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): java.time.LocalDate =
    java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()

private fun daysAhead(now: Long, t: Long, zone: java.time.ZoneId): Long {
    fun day(u: Long) = java.time.Instant.ofEpochSecond(u).atZone(zone).toLocalDate()
    return java.time.temporal.ChronoUnit.DAYS.between(day(now), day(t))
}
private fun local(t: Long, zone: java.time.ZoneId, pattern: String) =
    java.time.Instant.ofEpochSecond(t).atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern(pattern))

/** The day of [t] in a sentence: "today", "yesterday", "Monday" within the week, then "3 weeks ago" or "17 Oct". */
fun dayWord(now: Long, t: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
    when (val d = daysAhead(now, t, zone)) {
        0L -> "today"
        1L -> "tomorrow"
        -1L -> "yesterday"
        in -6..6 -> local(t, zone, "EEEE")
        in -60..-14 -> "${-d / 7} weeks ago"
        in -13..-7 -> "last week"
        else -> local(t, zone, "d MMM")
    }

/** [t] by its day and clock: "Today, 07:00", "Monday, 09:00", "17 Oct, 09:00". */
fun dayTime(now: Long, t: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    val day = if (daysAhead(now, t, zone) in -6..6) dayWord(now, t, zone).replaceFirstChar { it.uppercase() } else local(t, zone, "d MMM")
    return "$day, ${local(t, zone, "HH:mm")}"
}
