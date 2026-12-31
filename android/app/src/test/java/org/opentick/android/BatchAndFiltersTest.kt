package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.ui.tasks.FilterPreset
import org.opentick.android.ui.tasks.toggleSelection

class BatchAndFiltersTest {

    @Test
    fun toggleSelectionAddsAndRemovesIds() {
        var sel = emptySet<Long>()
        sel = toggleSelection(sel, 10L)
        assertEquals(setOf(10L), sel)
        sel = toggleSelection(sel, 20L)
        assertEquals(setOf(10L, 20L), sel)
        sel = toggleSelection(sel, 10L)
        assertEquals(setOf(20L), sel)
    }

    @Test
    fun filterPresetsProduceNonEmptyValidQueries() {
        assertTrue(FilterPreset.entries.size >= 5)
        for (p in FilterPreset.entries) {
            assertTrue(p.label.isNotBlank())
            assertTrue(p.query.contains("done = false"))
        }
    }
}
