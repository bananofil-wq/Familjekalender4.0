package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class WidgetAgendaPreviewTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val tomorrow = today.plusDays(1)

    @Test fun afterTheLastEndTimeTomorrowReplacesFinishedRows() {
        val school = WidgetAgendaSlot(0, today, "08:00–15:00")
        val preschool = WidgetAgendaSlot(1, today, "09:00–14:00")
        val next = WidgetAgendaSlot(2, tomorrow, "09:00–14:00")
        val slots = listOf(school, preschool, next)
        val afternoon = widgetAgendaPreview(today.atTime(14, 30), slots)
        assertEquals(listOf(school), afternoon.remainingToday)
        assertEquals(today.atTime(15, 0), afternoon.nextChange)
        assertFalse(afternoon.finishedToday)
        val evening = widgetAgendaPreview(today.atTime(19, 28), slots)
        assertTrue(evening.finishedToday)
        assertTrue(evening.remainingToday.isEmpty())
        assertEquals(listOf(next), evening.tomorrow)
    }

    @Test fun unknownAndAllDayEndTimesAreNotInvented() {
        val unknownEnd = WidgetAgendaSlot(0, today, "08:00")
        val allDay = WidgetAgendaSlot(1, today, "")
        val now = today.atTime(23, 58)
        val view = widgetAgendaPreview(now, listOf(unknownEnd, allDay))
        assertEquals(listOf(allDay, unknownEnd), view.remainingToday)
        assertFalse(view.finishedToday)
        assertNull(view.nextChange)
    }

    @Test fun overnightActivityStaysOnlyUntilItsActualEnd() {
        val overnight = WidgetAgendaSlot(0, today.minusDays(1), "22:00 – 03:00")
        assertEquals(listOf(overnight), widgetAgendaPreview(today.atTime(2, 0), listOf(overnight)).remainingToday)
        assertTrue(widgetAgendaPreview(today.atTime(3, 0), listOf(overnight)).remainingToday.isEmpty())
    }

    @Test fun onlyConfirmedPickupForCurrentTimeIsShown() {
        val event = SyncEvent("activity", "Förskola", today, "09:00", null, "manual", today, "14:00")
        val pickup = EventHandoff(HandoffTask.PICKUP, "bella", true, handoffSlot(event), "v1")
        val names = mapOf("bella" to "Bella")
        assertEquals("Bella hämtar", widgetConfirmedPickup(event, listOf(pickup), names))
        assertNull(widgetConfirmedPickup(event, listOf(pickup.copy(accepted = false)), names))
        assertNull(widgetConfirmedPickup(event.copy(time = "10:00"), listOf(pickup), names))
        assertNull(widgetConfirmedPickup(event.copy(source = "private_reminder"), listOf(pickup), names))
    }
}
