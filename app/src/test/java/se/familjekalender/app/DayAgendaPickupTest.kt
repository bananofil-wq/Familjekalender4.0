package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class DayAgendaPickupTest {
    private val today = LocalDate.of(2026, 12, 4)
    private val event = SyncEvent("ev", "Simning", today, "17:00", "hugo", "manual")
    private val names = mapOf("bella" to "Bella")
    private val required = EventHandoff(HandoffTask.PICKUP, null, false, handoffSlot(event), "version")

    private fun state(vararg rows: EventHandoff, activity: SyncEvent = event) =
        dayAgendaPickup(activity, rows.toList(), names, today)

    @Test fun noUnrequestedWarning() {
        assertNull(state())
        assertNull(state(required.copy(task = HandoffTask.DROPOFF)))
    }

    @Test fun explicitlyRequiredPickupCanBeAssigned() {
        assertEquals(DayAgendaPickup("Hämtare saknas", true), state(required))
    }

    @Test fun requestedAndAcceptedAreNotInterchangeable() {
        val requested = required.copy(assignee = "bella")
        assertEquals(DayAgendaPickup("Väntar på svar från Bella"), state(requested))
        val accepted = requested.copy(accepted = true)
        assertEquals(DayAgendaPickup("Bella hämtar"), state(accepted))
        assertEquals(DayAgendaPickup("Ny tid: Bella behöver bekräfta"),
            state(accepted, activity = event.copy(time = "18:00")))
    }

    @Test fun pastAndPrivateEntriesDoNotPromptAnAssignment() {
        assertNull(state(required, activity = event.copy(date = today.minusDays(1))))
        assertNull(state(required, activity = event.copy(source = "privat")))
        assertNull(state(required, activity = event.copy(source = "private")))
        assertNull(state(required, activity = event.copy(source = "reminder")))
        assertNull(state(required, activity = event.copy(title = "🔔 Påminnelse")))
    }

    @Test fun confirmedHistoryRemainsReadable() {
        val past = event.copy(date = today.minusDays(1))
        val accepted = required.copy(assignee = "bella", accepted = true, slot = handoffSlot(past))
        assertEquals(DayAgendaPickup("Bella hämtar"), state(accepted, activity = past))
    }
}
