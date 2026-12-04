package se.familjekalender.app

import org.junit.Assert.*
import org.junit.Test

class WidgetThemeSelectionTest {
    @Test fun onlyTheThreeVisibleThemeChoicesPersistAndOldDefaultIsUnchanged() {
        with(WidgetThemeColors) {
            assertEquals(ORIGINAL, normalizedChoice(ORIGINAL))
            assertEquals(SUNSET, normalizedChoice(SUNSET))
            assertEquals(SLATE, normalizedChoice(SLATE))
            assertEquals(SUNSET, normalizedChoice(null))
            assertEquals(SUNSET, normalizedChoice("PREMIUM_FROST_TEST"))
        }
    }

    @Test fun skifferUsesItsOwnMaterialsButKeepsOriginalFunctionalLayout() {
        val choice = WidgetThemeColors.SLATE
        assertNull(WidgetThemeColors.premiumLook(choice))
        val palette = WidgetThemeColors.previewPalette(choice)
        val assets = WidgetThemeColors.previewMaterials(choice)
        assertEquals(WidgetThemeColors.Skin.CLASSIC, palette.skin)
        assertEquals(R.drawable.widget_slate_background, assets.background)
        assertEquals(palette.root, assets.background)
        assertEquals(palette.row, assets.row)
        assertNotEquals(WidgetThemeColors.previewMaterials(WidgetThemeColors.ORIGINAL).row, assets.row)
    }
}
