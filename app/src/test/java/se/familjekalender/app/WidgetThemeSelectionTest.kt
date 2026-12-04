package se.familjekalender.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetThemeSelectionTest {
    @Test
    fun remembersEachApprovedTheme() {
        listOf(WidgetThemeColors.ORIGINAL, WidgetThemeColors.SUNSET, WidgetThemeColors.SALVIA)
            .forEach { assertEquals(it, WidgetThemeColors.normalizedChoice(it)) }
    }

    @Test
    fun retiredThemesFallBackWithoutSelectingSalvia() {
        for (old in listOf(null, "SLATE_WIDGET", "AURORA_GLASS", WidgetThemeColors.FOLLOW_CALENDAR)) {
            assertEquals(WidgetThemeColors.SUNSET, WidgetThemeColors.normalizedChoice(old))
        }
    }
}
