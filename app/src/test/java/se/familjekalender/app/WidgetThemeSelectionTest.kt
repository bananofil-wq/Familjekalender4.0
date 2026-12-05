package se.familjekalender.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetThemeSelectionTest {
    @Test
    fun remembersEachApprovedTheme() {
        listOf(
            WidgetThemeColors.ORIGINAL, WidgetThemeColors.SUNSET,
            WidgetThemeColors.SALVIA, WidgetThemeColors.MIDNATT, WidgetThemeColors.SATIN,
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
        assertEquals(R.drawable.widget_midnatt_event, material.reminder)
        assertEquals(R.drawable.widget_midnatt_week, material.weekBadge)
    }

    @Test
    fun eachActiveThemeKeepsItsOuterReminderPanel() {
        val expected = mapOf(
            WidgetThemeColors.ORIGINAL to R.drawable.widget_reminder_bg,
            WidgetThemeColors.SUNSET to R.drawable.widget_sunset_reminder_panel,
            WidgetThemeColors.SALVIA to R.drawable.widget_salvia_reminders,
            WidgetThemeColors.MIDNATT to R.drawable.widget_midnatt_event,
            WidgetThemeColors.SATIN to R.drawable.widget_satin_footer,
        )
        expected.forEach { (choice, panel) ->
            assertEquals(choice, panel, WidgetThemeColors.previewMaterials(choice).reminder)
        }
    }

    @Test
    fun retiredThemesFallBackWithoutSelectingSalvia() {
        for (old in listOf(null, "SLATE_WIDGET", "AURORA_GLASS", WidgetThemeColors.FOLLOW_CALENDAR)) {
            assertEquals(WidgetThemeColors.SUNSET, WidgetThemeColors.normalizedChoice(old))
        }
    }
}
