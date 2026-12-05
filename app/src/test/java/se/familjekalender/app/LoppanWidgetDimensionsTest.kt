package se.familjekalender.app

import org.junit.Assert.*
import org.junit.Test

class LoppanWidgetDimensionsTest {
    @Test fun oneEventOnTallPhoneDoesNotStretchPhotoOrOpenGap() {
        val tall = loppanWidgetDimensions(344, 580, 1, 1, false, true, 1)
        val taller = loppanWidgetDimensions(344, 730, 1, 1, false, true, 1)
        assertEquals(LoppanWidgetDimensions(83, 160), tall)
        assertEquals(tall, taller)
    }

    @Test fun twoEventsKeepApprovedPhotoProportion() {
        val widget = loppanWidgetDimensions(360, 555, 2, 2, false, true, 0)
        assertEquals(109, widget.agendaDp)
        assertEquals(168, widget.portraitDp)
    }

    @Test fun moreEventsStayScrollableAndCompactSizesRetainAgenda() {
        val dense = loppanWidgetDimensions(360, 550, 12, 4, true, true, 8)
        val compact = loppanWidgetDimensions(250, 245, 5, 1, false, false, 1)
        assertTrue(dense.agendaDp <= 183)
        assertTrue(dense.agendaDp >= 36)
        assertEquals(0, compact.portraitDp)
        assertTrue(compact.agendaDp >= 36)
    }
}
