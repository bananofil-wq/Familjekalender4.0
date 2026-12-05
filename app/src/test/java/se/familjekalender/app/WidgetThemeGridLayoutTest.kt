package se.familjekalender.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetThemeGridLayoutTest {
    @Test fun smallPanelsStaySingleColumn() {
        assertEquals(1, widgetThemeColumnCount(242f, 1f))
        assertEquals(1, widgetThemeColumnCount(269f, 1f))
    }

    @Test fun normalAndWidePanelsUseTwoColumns() {
        assertEquals(2, widgetThemeColumnCount(270f, 1f))
        assertEquals(2, widgetThemeColumnCount(350f, 1f))
        assertEquals(2, widgetThemeColumnCount(640f, 1f))
    }

    @Test fun largerSystemTextNeedsMoreRoomForTwoColumns() {
        assertEquals(1, widgetThemeColumnCount(335f, 1.5f))
        assertEquals(2, widgetThemeColumnCount(400f, 1.5f))
        assertEquals(1, widgetThemeColumnCount(390f, 2f))
    }
}
