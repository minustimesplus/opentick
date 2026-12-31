package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.ColorSeries
import org.opentick.android.ui.theme.DarkPalette
import org.opentick.android.ui.theme.LightPalette
import org.opentick.android.ui.theme.paletteFor

class ThemeColorSeriesTest {

    @Test
    fun allTenColorSeriesPlusDefaultResolveByKey() {
        val expectedKeys = listOf(
            "default", "sky", "turquoise", "teal", "matcha",
            "sunshine", "peach", "lilac", "ebony", "navy", "gray",
        )
        assertEquals(expectedKeys, ColorSeries.entries.map { it.key })
        for (k in expectedKeys) {
            assertEquals(k, ColorSeries.of(k).key)
        }
        assertEquals(ColorSeries.DEFAULT, ColorSeries.of("unknown"))
        assertEquals(ColorSeries.DEFAULT, ColorSeries.of(null))
    }

    @Test
    fun palettesDeriveTintedLightAndReadableDarkColors() {
        val lightDef = paletteFor(dark = false, series = ColorSeries.DEFAULT, completedStrike = true)
        assertEquals(Accent, lightDef.accent)
        assertTrue(lightDef.completedStrike)
        assertFalse(lightDef.dark)

        val matchaLight = paletteFor(dark = false, series = ColorSeries.MATCHA)
        assertEquals(ColorSeries.MATCHA.tint, matchaLight.accent)
        assertNotEquals(LightPalette.page, matchaLight.page)
        assertNotEquals(LightPalette.drawerTop, matchaLight.drawerTop)

        val peachDark = paletteFor(dark = true, series = ColorSeries.PEACH)
        assertTrue(peachDark.dark)
        assertNotEquals(DarkPalette.accent, peachDark.accent)
        assertNotEquals(DarkPalette.selected, peachDark.selected)
    }
}
