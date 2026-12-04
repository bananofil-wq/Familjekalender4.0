package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class WeekAttentionTest {
    private val today = LocalDate.of(2026, 12, 4)
    private val event = SyncEvent("ev", "Simning", today, "17:00", "hugo", "manual")
    private val pending = EventHandoff(HandoffTask.PICKUP, null, false, handoffSlot(event), "version")

    @Test fun onlyExplicitTransportNeedsAndUnseenMovesAppear() {
        val noNeed = event.copy(id = "no-need", title = "Innebandy")
        val past = event.copy(id = "past", date = today.minusDays(1))
        val private = event.copy(id = "private", source = "privat")
        val futureTime = event.copy(time = "18:00")
        val before = FamilyCalendarChanges.snapshot(listOf(event), today).single()
        val after = FamilyCalendarChanges.snapshot(listOf(futureTime), today).single()
        val rows = weekAttention(listOf(event, noNeed, past, private), emptyList(),
            listOf(FamilyCalendarChanges.Change(before, after)),
            listOf(event, past, private).associate { it.id to listOf(pending) }, emptyMap(),
            today, today.minusDays(4), today.plusDays(2))
        assertEquals(listOf(WeekAttentionKind.PICKUP, WeekAttentionKind.MOVED), rows.map { it.kind })
        assertTrue(rows.first().assignPickup)
    }

    @Test fun conflictsAppearOnceWithoutPrivateTitles() {
        val other = event.copy(id = "other", title = "Sång")
        val private = event.copy(id = "private", source = "privat")
        val base = CalendarConflict(today, null, "", event, other, CalendarConflictKind.OVERLAP, "Överlapp")
        val rows = weekAttention(listOf(event, other), listOf(base, base.copy(first = other, second = event),
            base.copy(first = private)), emptyList(), emptyMap(), emptyMap(), today, today, today.plusDays(2))
        assertEquals(listOf(WeekAttentionKind.CONFLICT), rows.map { it.kind })
    }
}
