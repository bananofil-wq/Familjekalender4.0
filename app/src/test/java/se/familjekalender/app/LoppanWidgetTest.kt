package se.familjekalender.app

import org.junit.Assert.*
import org.junit.Test

class LoppanWidgetTest {
    @Test fun loppanIsAnIndependentThemeWithItsOwnMaterials() {
        val theme = WidgetThemeColors.LOPPAN
        assertEquals(theme, WidgetThemeColors.normalizedChoice(theme))
        assertEquals("Loppan", WidgetThemeColors.premiumLook(theme)?.title)
        val assets = WidgetThemeColors.previewMaterials(theme)
        assertEquals(R.drawable.widget_loppan_shell, assets.background)
        assertEquals(R.drawable.widget_loppan_add, assets.refresh)
        assertEquals(R.drawable.widget_loppan_card, assets.reminder)
        assertNotEquals(WidgetThemeColors.previewMaterials(WidgetThemeColors.MIDNATT), assets)
    }

    @Test fun portraitDoesNotReplaceTheAgendaOnAShallowWidget() {
        assertFalse(loppanPortraitFits(349))
        assertTrue(loppanPortraitFits(350))
        assertTrue(loppanPortraitFits(480))
        assertTrue(loppanPortraitFits(0))
    }
}
