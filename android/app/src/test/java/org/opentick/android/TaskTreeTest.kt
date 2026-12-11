package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.ListSel
import org.opentick.android.ui.SmartList
import org.opentick.android.ui.Data
import org.opentick.android.ui.tasks.DropZone
import org.opentick.android.ui.tasks.POSITION_STEP
import org.opentick.android.ui.tasks.descendants
import org.opentick.android.ui.tasks.isAncestorOrSelf
import org.opentick.android.ui.tasks.nest
import org.opentick.android.ui.tasks.planDrop
import org.opentick.android.ui.tasks.renumber
import org.opentick.android.ui.tasks.splitPinned
import org.opentick.android.ui.tasks.tasksFor
import org.opentick.android.data.ApiAssignee
import org.opentick.android.data.encodeAssignees

/** Subtask nesting, pins and drag-and-drop positions in lists (web TasksView.vue). */
class TaskTreeTest {
    private fun task(id: Long, parent: Long? = null, pinned: Boolean? = null) =
        TaskEntity(id = id, serverId = id + 100, projectId = 1, title = "t$id", parentId = parent, isFavorite = pinned)

    @Test
    fun nestsSubtasksUnderTheirParentInListOrder() {
        // Order as sorted: a child may come before its parent; it still goes under it.
        val list = listOf(task(3, parent = 1), task(1), task(2), task(4, parent = 3), task(5, parent = 1))
        val rows = nest(list)
        assertEquals(listOf(1L, 3L, 4L, 5L, 2L), rows.map { it.task.id })
        assertEquals(listOf(0, 1, 2, 1, 0), rows.map { it.depth })
        assertEquals(listOf(2, 1, 0, 0, 0), rows.map { it.childCount })
    }

    @Test
    fun subtaskOfAnUnlistedParentIsATopLevelRow() {
        val rows = nest(listOf(task(2, parent = 99), task(3)))
        assertEquals(listOf(0, 0), rows.map { it.depth })
    }

    @Test
    fun collapsedParentHidesItsSubtasksButCountsThem() {
        val rows = nest(listOf(task(1), task(2, parent = 1), task(3, parent = 2)), collapsed = setOf(1L))
        assertEquals(listOf(1L), rows.map { it.task.id })
        assertEquals(1, rows[0].childCount)
    }

    @Test
    fun cyclesDoNotLoseTasks() {
        val rows = nest(listOf(task(1, parent = 2), task(2, parent = 1)))
        assertEquals(setOf(1L, 2L), rows.map { it.task.id }.toSet())
    }

    @Test
    fun ancestorCheckRefusesCycles() {
        val parents = mapOf(3L to 2L, 2L to 1L)
        assertTrue(isAncestorOrSelf(1, 3) { parents[it] })
        assertTrue(isAncestorOrSelf(3, 3) { parents[it] })
        assertFalse(isAncestorOrSelf(3, 1) { parents[it] })
    }

    @Test
    fun descendantsAtAnyDepth() {
        val all = listOf(task(1), task(2, parent = 1), task(3, parent = 2), task(4))
        assertEquals(listOf(2L, 3L), descendants(1, all).map { it.id })
    }

    @Test
    fun pinnedSplitKeepsOrder() {
        val (pinned, rest) = splitPinned(listOf(task(1), task(2, pinned = true), task(3, pinned = false), task(4, pinned = true)))
        assertEquals(listOf(2L, 4L), pinned.map { it.id })
        assertEquals(listOf(1L, 3L), rest.map { it.id })
    }

    @Test
    fun renumberWritesOnlyChangedPositions() {
        val r = renumber(listOf(10, 11, 12), mapOf(10L to POSITION_STEP, 11L to 5.0))
        assertEquals(mapOf(11L to 2 * POSITION_STEP, 12L to 3 * POSITION_STEP), r)
    }

    @Test
    fun dropGoesHalfWayBetweenNeighbours() {
        val pos = mapOf(1L to 100.0, 2L to 200.0, 3L to 300.0)
        val siblings = listOf(1L, 2L, 3L)
        assertEquals(150.0, planDrop(siblings, pos, 2, DropZone.BEFORE)!!.position, 0.0)
        assertEquals(250.0, planDrop(siblings, pos, 2, DropZone.AFTER)!!.position, 0.0)
        assertEquals(50.0, planDrop(siblings, pos, 1, DropZone.BEFORE)!!.position, 0.0)
        assertEquals(300.0 + POSITION_STEP, planDrop(siblings, pos, 3, DropZone.AFTER)!!.position, 0.0)
        assertTrue(planDrop(siblings, pos, 2, DropZone.AFTER)!!.renumber.isEmpty())
        assertNull(planDrop(siblings, pos, 9, DropZone.AFTER))
    }

    @Test
    fun dropRenumbersSiblingsWithoutUsableOrder() {
        // Never ordered by hand: all at 0, like tasks the server never positioned.
        val plan = planDrop(listOf(1L, 2L, 3L), mapOf(1L to 0.0, 2L to 0.0), 1, DropZone.AFTER)!!
        assertEquals(mapOf(1L to POSITION_STEP, 2L to 2 * POSITION_STEP, 3L to 3 * POSITION_STEP), plan.renumber)
        assertEquals(1.5 * POSITION_STEP, plan.position, 0.0)
    }

    @Test
    fun assignedToMeAndSavedFilterLists() {
        val mine = task(1).copy(assignees = encodeAssignees(listOf(ApiAssignee(1, "dev"), ApiAssignee(2, "ann"))))
        val theirs = task(2).copy(assignees = encodeAssignees(listOf(ApiAssignee(2, "ann"))))
        val d = Data(tasks = listOf(mine, theirs, task(3)))
        assertEquals(listOf(1L), tasksFor(ListSel.Smart(SmartList.ASSIGNED), d, me = "dev").map { it.id })
        assertTrue(tasksFor(ListSel.Smart(SmartList.ASSIGNED), d, me = "").isEmpty())
        // Saved filters list the tasks the server matched, by server id.
        assertEquals(listOf(3L), tasksFor(ListSel.Filter(-3), d, filterIds = setOf(103L)).map { it.id })
        assertTrue(tasksFor(ListSel.Filter(-3), d, filterIds = null).isEmpty())
    }
}
