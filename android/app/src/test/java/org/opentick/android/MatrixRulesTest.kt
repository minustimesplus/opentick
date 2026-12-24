package org.opentick.android

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.DateBucket
import org.opentick.android.data.LabelEntity
import org.opentick.android.data.ListGroup
import org.opentick.android.data.ListSort
import org.opentick.android.data.MatrixGroup
import org.opentick.android.data.MatrixPresets
import org.opentick.android.data.MatrixSort
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.QuadrantRule
import org.opentick.android.data.QuadrantView
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.ViewSync
import org.opentick.android.data.Views
import org.opentick.android.ui.Data
import org.opentick.android.ui.ListSel
import org.opentick.android.ui.matrix.QUADRANTS
import org.opentick.android.ui.matrix.conformToRule
import org.opentick.android.ui.matrix.dateBucket
import org.opentick.android.ui.matrix.matchesRule
import org.opentick.android.ui.matrix.matrixFlat
import org.opentick.android.ui.matrix.matrixGroups
import org.opentick.android.ui.matrix.quadrantTitle
import org.opentick.android.ui.tasks.firstTagTitle
import org.opentick.android.ui.tasks.sortTasks
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.atTimeMillis
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.toLocalDateTime
import java.time.LocalDate
import java.time.LocalTime

class MatrixRulesTest {
    private fun obj(s: String) = Json.parseToJsonElement(s) as JsonObject
    private val today: LocalDate = LocalDate.now()
    private fun q(id: Int) = QUADRANTS.first { it.id == id }

    private val inbox = ProjectEntity(id = 1, serverId = 11, title = "Inbox", isInbox = true)
    private val work = ProjectEntity(id = 2, serverId = 12, title = "💼 Work", position = 1.0)
    private val offline = ProjectEntity(id = 3, serverId = null, title = "Offline", position = 2.0)
    private val urgent = LabelEntity(id = 1, serverId = 21, title = "urgent")
    private val home = LabelEntity(id = 2, serverId = 22, title = "home")

    private fun data(vararg tasks: TaskEntity) = Data(listOf(inbox, work, offline), listOf(urgent, home), tasks.toList())

    private fun inQuadrants(t: TaskEntity, views: Views, d: Data = data(t)) =
        QUADRANTS.filter { q -> matrixGroups(q, d, views, today).any { g -> g.tasks.any { it.id == t.id } } }.map { it.id }

    // ─── Synced JSON ──────────────────────────────────────────────────

    @Test
    fun missingRulesMeanThePriorityPreset() {
        val v = Views()
        for (id in 1..4) assertEquals(MatrixPresets.PRIORITY[id], v.matrixRule(id))
        // A quadrant missing from matrixRules too.
        val partial = Views(obj("""{"matrixRules":{"1":{"name":"Do first","tags":[21]}}}"""))
        assertEquals(QuadrantRule(name = "Do first", tags = listOf(21)), partial.matrixRule(1))
        assertEquals(MatrixPresets.PRIORITY[2], partial.matrixRule(2))
        assertEquals("Do first", quadrantTitle(q(1), partial))
        assertEquals("Not Urgent & Important", quadrantTitle(q(2), partial))
    }

    @Test
    fun rulesAreWrittenLikeTheWebApp() {
        val v = Views().withMatrixRules(MatrixPresets.TIME_PRIORITY)
        assertEquals(
            obj(
                """{"1":{"dates":["overdue","today","tomorrow"],"priorities":[3,2]},
                   "2":{"dates":["next7","later","noDate"],"priorities":[3,2]},
                   "3":{"dates":["overdue","today","tomorrow"],"priorities":[1,0]},
                   "4":{"dates":["next7","later","noDate"],"priorities":[1,0]}}""",
            ),
            v.json["matrixRules"],
        )
        // Empty fields and blank names are left out.
        val named = v.withMatrixRule(1, QuadrantRule(name = "  ", lists = listOf(12), dates = emptyList()))
        assertEquals(obj("""{"lists":[12]}"""), (named.json["matrixRules"] as JsonObject)["1"])
    }

    @Test
    fun unknownValuesFromNewerClientsFallBack() {
        val v = Views(obj("""{"matrixRules":{"1":{"dates":["today","someday"],"priorities":[3,9]}},"matrixView":{"1":{"group":"kanban","sort":"magic","desc":true}}}"""))
        assertEquals(QuadrantRule(dates = listOf(DateBucket.TODAY), priorities = listOf(3)), v.matrixRule(1))
        assertEquals(QuadrantView(MatrixGroup.LIST, MatrixSort.DATE, desc = true), v.quadrant(1))
        // New default view: grouped by list, sorted by date.
        assertEquals(QuadrantView(MatrixGroup.LIST, MatrixSort.DATE), Views().quadrant(3))
    }

    @Test
    fun descIsOnlyWrittenWhenSet() {
        val v = Views().withQuadrant(1, QuadrantView(MatrixGroup.TAG, MatrixSort.MODIFIED, desc = true))
        assertEquals(obj("""{"1":{"group":"tag","sort":"modified","desc":true}}"""), v.json["matrixView"])
        val back = v.withQuadrant(1, v.quadrant(1).copy(desc = false))
        assertEquals(obj("""{"1":{"group":"tag","sort":"modified"}}"""), back.json["matrixView"])
    }

    @Test
    fun restoreDefaultsClearsEveryQuadrantOnTheServer() {
        val snapshot = obj("""{"matrixRules":{"1":{"name":"A","priorities":[3]},"2":{"tags":[5]}},"rev":3}""")
        val local = Views(snapshot).withDefaultMatrixRules()
        for (id in 1..4) assertEquals(MatrixPresets.PRIORITY[id], local.matrixRule(id))
        val r = ViewSync.reconcile(local.json, snapshot, snapshot, now = 10)
        assertEquals(obj("""{"matrixRules":{"1":null,"2":null},"rev":10}"""), r.patch)
    }

    @Test
    fun offlineIdsInRulesAndListGroupAreResolved() {
        val v = Views(obj("""{"matrixRules":{"1":{"name":"x","lists":[12,-3,-4],"tags":[-2]}},"listGroup":{"p-3":"tag","today":"priority"}}"""))
        val fixed = v.resolveIds(project = { if (it == 3L) 30L else null }, task = { null }, label = { if (it == 2L) 22L else null })
        assertEquals(QuadrantRule(name = "x", lists = listOf(12, 30), tags = listOf(22)), fixed.matrixRule(1))
        assertEquals(ListGroup.TAG, fixed.listGroup("p30"))
        assertEquals(ListGroup.PRIORITY, fixed.listGroup("today"))
        assertNull(fixed.listGroup("inbox"))
    }

    // ─── Matching ─────────────────────────────────────────────────────

    @Test
    fun aTaskMustMatchAllConditionsAndCanBeInSeveralQuadrants() {
        val t = TaskEntity(id = 1, serverId = 101, projectId = 2, title = "t", priority = 3, labelIds = "1", dueDate = allDayMillis(today))
        val views = Views()
            .withMatrixRule(1, QuadrantRule(priorities = listOf(3)))
            .withMatrixRule(2, QuadrantRule(tags = listOf(21, 22)))
            .withMatrixRule(3, QuadrantRule(lists = listOf(12), dates = listOf(DateBucket.TOMORROW)))
            .withMatrixRule(4, QuadrantRule(lists = listOf(11)))
        assertEquals(listOf(1, 2), inQuadrants(t, views))
        // An empty rule matches everything, untagged tasks included.
        val untagged = t.copy(labelIds = "")
        assertEquals(listOf(1, 2, 3, 4), inQuadrants(untagged, Views().withMatrixRules((1..4).associateWith { QuadrantRule() })))
    }

    @Test
    fun theGlobalListScopeStillApplies() {
        val t = TaskEntity(id = 1, projectId = 1, title = "t", priority = 3)
        val views = Views().withMatrixLists(listOf(12)).withMatrixRule(1, QuadrantRule(priorities = listOf(3)))
        assertEquals(emptyList<Int>(), inQuadrants(t, views))
    }

    @Test
    fun timePlusPriorityPresetSortsByUrgencyAndImportance() {
        val views = Views().withMatrixRules(MatrixPresets.TIME_PRIORITY)
        val day = { n: Long -> allDayMillis(today.plusDays(n)) }
        assertEquals(listOf(1), inQuadrants(TaskEntity(id = 1, projectId = 1, title = "a", priority = 3, dueDate = day(0)), views))
        assertEquals(listOf(1), inQuadrants(TaskEntity(id = 1, projectId = 1, title = "a", priority = 2, dueDate = day(-3)), views))
        assertEquals(listOf(2), inQuadrants(TaskEntity(id = 1, projectId = 1, title = "a", priority = 5, dueDate = day(3)), views))
        assertEquals(listOf(3), inQuadrants(TaskEntity(id = 1, projectId = 1, title = "a", priority = 1, dueDate = day(1)), views))
        assertEquals(listOf(4), inQuadrants(TaskEntity(id = 1, projectId = 1, title = "a", priority = 0), views))
        assertEquals(listOf(4), inQuadrants(TaskEntity(id = 1, projectId = 1, title = "a", priority = 1, dueDate = day(30)), views))
    }

    @Test
    fun dateBuckets() {
        fun bucket(n: Long?, done: Boolean = false) = dateBucket(TaskEntity(projectId = 1, title = "", done = done, dueDate = n?.let { allDayMillis(today.plusDays(it)) }), today)
        assertEquals(DateBucket.OVERDUE, bucket(-1))
        assertEquals(DateBucket.TODAY, bucket(-1, done = true))
        assertEquals(DateBucket.TODAY, bucket(0))
        assertEquals(DateBucket.TOMORROW, bucket(1))
        assertEquals(DateBucket.NEXT7, bucket(2))
        assertEquals(DateBucket.NEXT7, bucket(6))
        assertEquals(DateBucket.LATER, bucket(7))
        assertEquals(DateBucket.NO_DATE, bucket(null))
        // Only a start date counts too.
        assertEquals(DateBucket.TOMORROW, dateBucket(TaskEntity(projectId = 1, title = "", startDate = allDayMillis(today.plusDays(1))), today))
    }

    // ─── conformToRule ────────────────────────────────────────────────

    @Test
    fun conformingPicksTheHighestPriorityAndTheFirstAllowedDate() {
        val d = data()
        val t = TaskEntity(id = 1, projectId = 1, title = "t", priority = 0)
        val q1 = MatrixPresets.TIME_PRIORITY.getValue(1)
        val patch = conformToRule(t, q1, d, today)
        assertEquals(3, patch.priority)
        // Undated: today, all day (overdue is never picked).
        assertEquals(allDayMillis(today), patch.date!!.due)
        assertNull(patch.date!!.start)
        assertTrue(matchesRule(patch.applyTo(t), q1, d, today))

        val q2 = MatrixPresets.TIME_PRIORITY.getValue(2)
        // An undated task already is "not urgent": only the priority changes.
        assertEquals(3, conformToRule(t, q2, d, today).priority)
        assertNull(conformToRule(t, q2, d, today).date)
        // An overdue one goes to today + 2.
        val overdue = t.copy(dueDate = allDayMillis(today.minusDays(4)))
        assertEquals(allDayMillis(today.plusDays(2)), conformToRule(overdue, q2, d, today).date!!.due)
    }

    @Test
    fun conformingKeepsTheTimeOfDayAndTheDuration() {
        val d = data()
        val start = atTimeMillis(today.plusDays(1), LocalTime.of(9, 30))
        val end = atTimeMillis(today.plusDays(1), LocalTime.of(10, 30))
        val t = TaskEntity(id = 1, projectId = 1, title = "t", priority = 3, dueDate = start, startDate = start, endDate = end)
        val patch = conformToRule(t, QuadrantRule(dates = listOf(DateBucket.LATER, DateBucket.NEXT7)), d, today)
        // next7 comes before later in the target order.
        val target = today.plusDays(2)
        assertEquals(target.atTime(9, 30), patch.date!!.due!!.toLocalDateTime())
        assertEquals(target.atTime(9, 30), patch.date!!.start!!.toLocalDateTime())
        assertEquals(target.atTime(10, 30), patch.date!!.end!!.toLocalDateTime())
        assertNull(patch.priority)

        val cleared = conformToRule(t, QuadrantRule(dates = listOf(DateBucket.NO_DATE)), d, today)
        assertNull(cleared.date!!.due)
        assertNull(cleared.date!!.start)
        assertNull(cleared.date!!.end)
    }

    @Test
    fun conformingMovesListsAndAddsTags() {
        val d = data()
        val t = TaskEntity(id = 1, projectId = 1, title = "t", priority = 1, labelIds = "2")
        val rule = QuadrantRule(lists = listOf(-3, 12), tags = listOf(21))
        val patch = conformToRule(t, rule, d, today)
        // A list made offline is found by its negated local id.
        assertEquals(3L, patch.projectId)
        assertEquals(1L, patch.labelId)
        val after = patch.applyTo(t)
        assertEquals(listOf(2L, 1L), after.labelIdList)
        assertTrue(matchesRule(after, rule, d, today))
        // Already matching: nothing to do.
        assertTrue(conformToRule(after, rule, d, today).isEmpty)
        // A list this phone doesn't know can't be moved to; the task still doesn't match.
        val unknown = QuadrantRule(lists = listOf(999))
        val p2 = conformToRule(t, unknown, d, today)
        assertTrue(p2.isEmpty)
        assertFalse(matchesRule(p2.applyTo(t), unknown, d, today))
    }

    @Test
    fun newTasksStartEmpty() {
        val d = data()
        val empty = TaskEntity(projectId = 0, title = "")
        val patch = conformToRule(empty, QuadrantRule(lists = listOf(12), tags = listOf(22), dates = listOf(DateBucket.TOMORROW), priorities = listOf(1, 2)), d, today)
        assertEquals(2, patch.priority)
        assertEquals(today.plusDays(1), patch.date!!.due!!.toLocalDate())
        assertEquals(2L, patch.projectId)
        assertEquals(2L, patch.labelId)
        // Priority preset Q4 (none): nothing to set.
        assertTrue(conformToRule(empty, MatrixPresets.PRIORITY.getValue(4), d, today).isEmpty)
    }

    // ─── Grouping and sorting ─────────────────────────────────────────

    @Test
    fun groupByTagAndCreated() {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        val tasks = listOf(
            TaskEntity(id = 1, projectId = 1, title = "both", priority = 3, labelIds = "2,1", created = now),
            TaskEntity(id = 2, projectId = 1, title = "home", priority = 3, labelIds = "2", created = now - day),
            TaskEntity(id = 3, projectId = 1, title = "none", priority = 3, created = now - 3 * day),
            TaskEntity(id = 4, projectId = 1, title = "old", priority = 3, created = now - 30 * day),
        )
        val d = data(*tasks.toTypedArray())
        val byTag = matrixGroups(q(1), d, Views().withQuadrant(1, QuadrantView(MatrixGroup.TAG, MatrixSort.TITLE)), today)
        // "urgent" comes first in label order, so a task with both tags is under it.
        assertEquals(listOf("urgent" to listOf("both"), "home" to listOf("home"), "No Tags" to listOf("none", "old")), byTag.map { g -> g.title to g.tasks.map { it.title } })

        val byCreated = matrixGroups(q(1), d, Views().withQuadrant(1, QuadrantView(MatrixGroup.CREATED, MatrixSort.TITLE)), today)
        assertEquals(listOf("Today", "Yesterday", "This Week", "Earlier"), byCreated.map { it.title })
    }

    @Test
    fun groupByListShowsTheEmojiAndCardsAreFlat() {
        val tasks = listOf(
            TaskEntity(id = 1, projectId = 2, title = "b", priority = 3, dueDate = allDayMillis(today.plusDays(2))),
            TaskEntity(id = 2, projectId = 1, title = "a", priority = 3, dueDate = allDayMillis(today.plusDays(1))),
            TaskEntity(id = 3, projectId = 2, title = "c", priority = 3),
        )
        val d = data(*tasks.toTypedArray())
        val groups = matrixGroups(q(1), d, Views(), today)
        assertEquals(listOf("Inbox", "Work"), groups.map { it.title })
        assertEquals("💼", groups[1].emoji)
        // The card ignores the grouping: one list in the quadrant's sort (date, earliest first).
        assertEquals(listOf("a", "b", "c"), matrixFlat(q(1), d, Views(), today).map { it.title })
        val desc = Views().withQuadrant(1, QuadrantView(MatrixGroup.LIST, MatrixSort.DATE, desc = true))
        assertEquals(listOf("c", "b", "a"), matrixFlat(q(1), d, desc, today).map { it.title })
    }

    @Test
    fun sortByTagAndModified() {
        val tasks = listOf(
            TaskEntity(id = 1, projectId = 1, title = "x", priority = 3, labelIds = "1", updated = 1),
            TaskEntity(id = 2, projectId = 1, title = "y", priority = 3, updated = 3),
            TaskEntity(id = 3, projectId = 1, title = "z", priority = 3, labelIds = "2", updated = 2),
        )
        val d = data(*tasks.toTypedArray())
        fun sorted(sort: MatrixSort, desc: Boolean = false) =
            matrixFlat(q(1), d, Views().withQuadrant(1, QuadrantView(MatrixGroup.NONE, sort, desc)), today).map { it.title }
        assertEquals(listOf("z", "x", "y"), sorted(MatrixSort.TAG))
        // Untagged stays last when reversed.
        assertEquals(listOf("x", "z", "y"), sorted(MatrixSort.TAG, desc = true))
        assertEquals(listOf("y", "z", "x"), sorted(MatrixSort.MODIFIED))
        assertEquals(listOf("x", "z", "y"), sorted(MatrixSort.MODIFIED, desc = true))

        // The same sorts for task lists.
        val sel = ListSel.Smart(org.opentick.android.ui.SmartList.ALL)
        assertEquals(listOf("z", "x", "y"), sortTasks(tasks, ListSort.TAG, sel, null, firstTagTitle(d)).map { it.title })
        assertEquals(listOf("y", "z", "x"), sortTasks(tasks, ListSort.MODIFIED, sel).map { it.title })
    }

    @Test
    fun listGroupIsSyncedPerList() {
        val v = Views().withListGroup("today", ListGroup.TAG).withListGroup("p12", ListGroup.NONE)
        assertEquals(obj("""{"today":"tag","p12":"none"}"""), v.json["listGroup"])
        assertEquals(ListGroup.TAG, v.listGroup("today"))
        assertNull(Views(obj("""{"listGroup":{"today":"weird"}}""")).listGroup("today"))
        assertTrue("listGroup" in Views.LIST_KEYS)
    }
}
