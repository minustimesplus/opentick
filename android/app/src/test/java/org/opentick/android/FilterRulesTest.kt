package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.opentick.android.ui.tasks.FilterDate
import org.opentick.android.ui.tasks.FilterRules
import org.opentick.android.ui.tasks.filterIdOf
import org.opentick.android.ui.tasks.fromFilter
import org.opentick.android.ui.tasks.positionAt
import org.opentick.android.ui.tasks.toFilter

class FilterRulesTest {
    @Test
    fun writesWhatTheWebAppWrites() {
        assertEquals("done = false", toFilter(FilterRules()))
        assertEquals(
            "done = false && project in 1, 2 && labels in 7 && due_date >= now/d && due_date < now/d+7d" +
                " && priority in 0, 3, 4, 5 && (title like '%milk%' || description like '%milk%')",
            toFilter(FilterRules(listOf(1, 2), listOf(7), FilterDate.NEXT7, setOf(3, 0), " milk ")),
        )
        // Characters with a meaning in a filter are left out.
        assertEquals("done = false && (title like '%its 100%' || description like '%its 100%')", toFilter(FilterRules(keyword = "it's 100%\\")))
    }

    @Test
    fun readsBackWhatItWrote() {
        for (date in FilterDate.entries) for (keyword in listOf("", "buy milk && eggs")) for (priorities in listOf(emptySet(), setOf(1), setOf(0, 2, 3))) {
            val rules = FilterRules(listOf(3), if (keyword.isEmpty()) emptyList() else listOf(4, 5), date, priorities, keyword)
            assertEquals(rules, fromFilter(toFilter(rules)))
        }
    }

    @Test
    fun leavesOtherFiltersAsText() {
        for (f in listOf("", "done = true", "priority > 3", "done = false && priority >= 3", "done = false || project in 1", "done = false && due_date < now/d+2d")) assertNull(f, fromFilter(f))
    }

    @Test
    fun idsAndPositions() {
        assertEquals(4L, filterIdOf(-5))
        assertEquals(-5L, filterIdOf(4))
        assertEquals(15.0, positionAt(listOf(10.0, 20.0), 1), 0.0)
        assertEquals(5.0, positionAt(listOf(10.0, 20.0), 0), 0.0)
        assertEquals(20.0 + 65536, positionAt(listOf(10.0, 20.0), 2), 0.0)
    }
}
