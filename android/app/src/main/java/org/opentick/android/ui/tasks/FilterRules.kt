package org.opentick.android.ui.tasks

import androidx.compose.runtime.getValue

// Between the settings of a filter and Vikunja's filter strings, ported from
// web/src/lib/filters.ts. Only strings written here can be read back; any other
// filter is edited as text.

enum class FilterDate(val title: String, val filter: String) {
    ALL("All", ""),
    OVERDUE("Overdue", "due_date < now/d"),
    TODAY("Today", "due_date >= now/d && due_date < now/d+1d"),
    TOMORROW("Tomorrow", "due_date >= now/d+1d && due_date < now/d+2d"),
    NEXT7("Next 7 Days", "due_date >= now/d && due_date < now/d+7d"),
    NEXT30("Next 30 Days", "due_date >= now/d && due_date < now/d+30d"),
}

/** Lists and tags by the server's ids. */
data class FilterRules(
    val lists: List<Long> = emptyList(),
    val labels: List<Long> = emptyList(),
    val date: FilterDate = FilterDate.ALL,
    /** Empty means any priority. */
    val priorities: Set<Int> = emptySet(),
    val keyword: String = "",
)

private const val OPEN = "done = false"
/** High covers Vikunja's 3 to 5 (high, urgent, do now). */
private val PRIORITY_VALUES = mapOf(0 to listOf(0L), 1 to listOf(1L), 2 to listOf(2L), 3 to listOf(3L, 4L, 5L))

fun toFilter(r: FilterRules): String = buildList {
    add(OPEN)
    if (r.lists.isNotEmpty()) add("project in ${r.lists.joinToString()}")
    if (r.labels.isNotEmpty()) add("labels in ${r.labels.joinToString()}")
    if (r.date != FilterDate.ALL) add(r.date.filter)
    if (r.priorities.isNotEmpty()) add("priority in ${r.priorities.sorted().flatMap { PRIORITY_VALUES.getValue(it) }.joinToString()}")
    val keyword = r.keyword.replace(Regex("""['%\\]"""), "").trim()
    if (keyword.isNotEmpty()) add("(title like '%$keyword%' || description like '%$keyword%')")
}.joinToString(" && ")

/** Reads back a filter written by [toFilter]; null for any other filter. */
fun fromFilter(filter: String): FilterRules? {
    var rest = filter.trim()
    if (!rest.startsWith(OPEN)) return null
    rest = rest.removePrefix(OPEN)
    fun take(re: String): String? {
        val m = Regex("^$re").find(rest) ?: return null
        rest = rest.substring(m.value.length)
        return m.groupValues[1]
    }
    fun ids(field: String) = take(""" && $field in ([\d, ]+?)(?= &&|$)""")?.split(',')?.mapNotNull { it.trim().toLongOrNull() }.orEmpty()

    val lists = ids("project")
    val labels = ids("labels")
    val date = FilterDate.entries.drop(1).firstOrNull { take(" && (${Regex.escape(it.filter)})(?= &&|$)") != null } ?: FilterDate.ALL
    val values = ids("priority")
    val keyword = take(""" && \(title like '%([^']*)%' \|\| description like '%\1%'\)$""")
    if (rest.isNotEmpty()) return null
    return FilterRules(lists, labels, date, PRIORITY_VALUES.filterValues { values.containsAll(it) }.keys, keyword.orEmpty())
}

/** The saved filter behind its (negative) pseudo list id, and the other way round. */
fun filterIdOf(projectId: Long): Long = -projectId - 1
