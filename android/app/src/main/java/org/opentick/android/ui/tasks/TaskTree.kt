package org.opentick.android.ui.tasks

import org.opentick.android.data.TaskEntity

// Subtasks, pins and manual order in task lists, like the web's TasksView.vue
// (nest(), the Pinned section and onRowDrop()). Pure functions, unit tested.

/** A row of a list: a task, how deep it is nested and how many subtasks are listed under it. */
data class TaskNode(val task: TaskEntity, val depth: Int, val childCount: Int)

/**
 * Nests subtasks under their parent when both are in [list], keeping the
 * order of [list] among siblings (web nest()). Subtasks of a parent in
 * [collapsed] (local ids) are left out; the parent still counts them.
 */
fun nest(list: List<TaskEntity>, collapsed: Set<Long> = emptySet()): List<TaskNode> {
    val ids = list.mapTo(HashSet()) { it.id }
    val kids = LinkedHashMap<Long, MutableList<TaskEntity>>()
    val roots = ArrayList<TaskEntity>()
    for (t in list) {
        val p = t.parentId
        if (p != null && p != t.id && p in ids) kids.getOrPut(p) { ArrayList() }.add(t) else roots.add(t)
    }
    val out = ArrayList<TaskNode>(list.size)
    val seen = HashSet<Long>()
    // Subtasks under a folded parent are left out, but they are not lost tasks either.
    fun hide(id: Long) {
        for (c in kids[id].orEmpty()) if (seen.add(c.id)) hide(c.id)
    }
    fun walk(t: TaskEntity, depth: Int) {
        if (!seen.add(t.id)) return
        val children = kids[t.id].orEmpty()
        out.add(TaskNode(t, depth, children.size))
        if (t.id in collapsed) {
            hide(t.id)
            return
        }
        for (c in children) walk(c, depth + 1)
    }
    for (r in roots) walk(r, 0)
    // A cycle (a → b → a, from bad data) has no root; show those tasks flat rather than lose them.
    for (t in list) if (t.id !in seen) walk(t, 0)
    return out
}

/** Whether [ancestor] is [id] itself or one of its parents, grandparents, ... */
fun isAncestorOrSelf(ancestor: Long, id: Long, parentOf: (Long) -> Long?): Boolean {
    var cur: Long? = id
    var hops = 0
    while (cur != null && hops < 50) {
        if (cur == ancestor) return true
        cur = parentOf(cur)
        hops++
    }
    return false
}

/** Pinned tasks (task is_favorite) and the rest, both in their original order. */
fun splitPinned(tasks: List<TaskEntity>): Pair<List<TaskEntity>, List<TaskEntity>> = tasks.partition { it.pinned }

// ─── Manual order (drag and drop) ──────────────────────────────────────

enum class DropZone { BEFORE, AFTER }

/**
 * What a drop writes: positions to renumber first (task server id → position)
 * and the dragged task's new position.
 */
data class DropPlan(val renumber: Map<Long, Double>, val position: Double)

/** Evenly spaced positions for [order] (server ids), only those that change. */
fun renumber(order: List<Long>, positions: Map<Long, Double>): Map<Long, Double> {
    val out = LinkedHashMap<Long, Double>()
    order.forEachIndexed { i, id ->
        val want = (i + 1) * POSITION_STEP
        if (positions[id] != want) out[id] = want
    }
    return out
}

/**
 * Where a task dropped [zone] [target] goes among [siblings] (server ids in
 * their current order, without the dragged task), like web onRowDrop: half
 * way between its new neighbours. If the siblings have no usable order
 * (missing or equal positions) they are renumbered first.
 */
fun planDrop(siblings: List<Long>, positions: Map<Long, Double>, target: Long, zone: DropZone): DropPlan? {
    val idx = siblings.indexOf(target)
    if (idx < 0) return null
    val current = siblings.map { positions[it] }
    val broken = current.withIndex().any { (i, p) -> p == null || (i > 0 && p <= (current[i - 1] ?: Double.MAX_VALUE)) }
    val re = if (broken) renumber(siblings, positions) else emptyMap()
    fun pos(i: Int) = re[siblings[i]] ?: positions[siblings[i]]!!
    val at = pos(idx)
    val position = when (zone) {
        DropZone.BEFORE -> if (idx > 0) (pos(idx - 1) + at) / 2 else at / 2
        DropZone.AFTER -> if (idx < siblings.size - 1) (at + pos(idx + 1)) / 2 else at + POSITION_STEP
    }
    return DropPlan(re, position)
}
