package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.ProjectChoice

/** When a project was last active: its newest commit or its last local use, unix seconds. */
fun activity(p: ProjectChoice, lastUsed: Map<String, Long>): Long =
    maxOf(p.lastActivity, lastUsed[p.name] ?: 0)

/** Most recently active first, then by name. */
fun sortProjects(ps: List<ProjectChoice>, lastUsed: Map<String, Long>): List<ProjectChoice> =
    ps.sortedWith(compareByDescending<ProjectChoice> { activity(it, lastUsed) }.thenBy { it.name })

/**
 * Case-insensitive fuzzy match on the project name. Ranked: the name or a
 * path segment starts with [query], then [query] appears contiguously,
 * then its letters appear in order. Within a rank the input order stays.
 */
fun fuzzyFilter(ps: List<ProjectChoice>, query: String): List<ProjectChoice> =
    fuzzyFilterBy(ps, query) { listOf(it.name) }

/** [fuzzyFilter] over any items, each matched by its best-ranked field from [fields]. */
fun <T> fuzzyFilterBy(items: List<T>, query: String, fields: (T) -> List<String>): List<T> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return items
    return items.mapNotNull { item ->
        fields(item).mapNotNull { matchRank(it.lowercase(), q) }.minOrNull()?.let { it to item }
    }.sortedBy { it.first }.map { it.second }
}

private fun matchRank(name: String, q: String): Int? = when {
    name.split('/').any { it.startsWith(q) } || name.startsWith(q) -> 0
    q in name -> 1
    isSubsequence(q, name) -> 2
    else -> null
}

private fun isSubsequence(q: String, s: String): Boolean {
    var i = 0
    for (c in s) if (i < q.length && c == q[i]) i++
    return i == q.length
}

/** A short age like "5m", "2h", "3d"; empty when [then] is unknown (0). */
fun relativeAge(now: Long, then: Long): String {
    if (then <= 0) return ""
    val s = (now - then).coerceAtLeast(0)
    return when {
        s < 60 -> "now"
        s < 3_600 -> "${s / 60}m"
        s < 86_400 -> "${s / 3_600}h"
        else -> "${s / 86_400}d"
    }
}
