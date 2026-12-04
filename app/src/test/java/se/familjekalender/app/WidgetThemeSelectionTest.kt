package se.familjekalender.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetThemeSelectionTest {
    @Test
    fun remembersEachApprovedTheme() {
        listOf(
            WidgetThemeColors.ORIGINAL, WidgetThemeColors.SUNSET,
            WidgetThemeColors.SALVIA, WidgetThemeColors.MIDNATT,
        )
            .forEach { assertEquals(it, WidgetThemeColors.normalizedChoice(it)) }
    }

    @Test
    fun midnattUsesItsOwnMaterials() {
        val choice = WidgetThemeColors.MIDNATT
        val material = WidgetThemeColors.previewMaterials(choice)
        val palette = WidgetThemeColors.previewPalette(choice)
        assertEquals(WidgetThemeColors.Skin.MIDNATT, WidgetThemeColors.premiumLook(choice)?.skin)
        assertEquals(R.drawable.widget_midnatt_shell, material.background)
        assertEquals(palette.root, material.background)
        assertEquals(palette.row, material.row)
        assertEquals(palette.badgeDay, material.badgeDay)
        assertEquals(palette.badgeNumber, material.badgeNumber)
        assertEquals(R.drawable.widget_midnatt_add, material.refresh)
        assertEquals(R.drawable.widget_midnatt_control, material.todo)
        assertEquals(material.todo, material.shopping)
        assertEquals(R.drawable.widget_midnatt_reminder_line, material.reminderRow)
    }

    @Test
    fun retiredThemesFallBackWithoutSelectingSalvia() {
        for (old in listOf(null, "SLATE_WIDGET", "AURORA_GLASS", WidgetThemeColors.FOLLOW_CALENDAR)) {
            assertEquals(WidgetThemeColors.SUNSET, WidgetThemeColors.normalizedChoice(old))
        }
    }
}
