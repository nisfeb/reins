package io.nisfeb.reins.reins

/** A Hoon `@dr` cord (`~m30`, `~h1.m30`, `~s5`, `~d1`) in seconds; null when it is not one. */
fun drSeconds(dr: String?): Long? {
    val body = dr?.trim()?.removePrefix("~")?.takeIf { it.isNotEmpty() } ?: return null
    var total = 0L
    for (part in body.split('.')) {
        if (part.length < 2) return null
        val n = part.drop(1).toLongOrNull() ?: return null
        total += n * when (part[0]) {
            'd' -> 86_400L
            'h' -> 3_600L
            'm' -> 60L
            's' -> 1L
            else -> return null
        }
    }
    return total
}

/** A Hoon `@da` cord (`~2026.1.1`, `~2026.1.1..00.10.00[..frac]`) as unix seconds; null when it is not one. */
fun daToUnix(da: String?): Long? {
    val m = Regex("""^~(\d+)\.(\d+)\.(\d+)(?:\.\.(\d+)\.(\d+)\.(\d+))?(?:\.\..*)?$""").find(da?.trim() ?: return null)
        ?: return null
    val g = m.groupValues
    val (y, mo, d) = Triple(g[1].toLong(), g[2].toLong(), g[3].toLong())
    if (mo !in 1..12 || d !in 1..31) return null
    // days from the civil date (Howard Hinnant's algorithm)
    val yy = if (mo <= 2) y - 1 else y
    val era = (if (yy >= 0) yy else yy - 399) / 400
    val yoe = yy - era * 400
    val doy = (153 * (if (mo > 2) mo - 3 else mo + 9) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    val days = era * 146_097 + doe - 719_468
    val secs = if (g[4].isEmpty()) 0L else g[4].toLong() * 3_600 + g[5].toLong() * 60 + g[6].toLong()
    return days * 86_400 + secs
}

/** The host's next tick at or after [now]: [nextTick] rolled forward by whole [tickSecs]. */
fun nextTickAt(nextTick: Long?, tickSecs: Long?, now: Long): Long? {
    val t = nextTick ?: return null
    if (t >= now || tickSecs == null || tickSecs <= 0) return t
    return t + tickSecs * ((now - t + tickSecs - 1) / tickSecs)
}

/**
 * When a task next runs: the first tick, from [nextTick] on every
 * [tickSecs], at which it is due again ([tickSecs] after [lastRun]), as
 * the ship works it out. Null without a schedule.
 */
fun nextRunAt(lastRun: Long?, tickSecs: Long?, nextTick: Long?): Long? {
    val next = nextTick ?: return null
    val iv = tickSecs ?: return null
    val last = lastRun ?: return next
    val due = last + iv
    if (next >= due || iv <= 0) return next
    return next + iv * ((due - next + iv - 1) / iv)
}
