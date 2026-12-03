package se.familjekalender.app

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class FamilyCalendarChangesTest {
    private val today = LocalDate.of(2026, 12, 3)

    private fun event(
        id: String,
        title: String = "Simning",
        date: LocalDate = today,
        time: String = "17:00",
        memberId: String? = "member",
        source: String = "manual",
        endDate: LocalDate? = date,
        endTime: String? = "18:00",
    ) = SyncEvent(id, title, date, time, memberId, source, endDate, endTime)

    @Test fun comparesNewTimesAndCanceledEventsAgainstBaseline() {
        val original = event("move")
        val moved = event("move", time = "18:30", endTime = "19:30")
        val baseline = FamilyCalendarChanges.snapshot(listOf(original, event("remove")), today)
        val current = FamilyCalendarChanges.snapshot(listOf(moved, event("add")), today)
        val changes = FamilyCalendarChanges.compare(baseline, current, today).associateBy { it.id }

        assertNull(changes.getValue("add").before)
        assertNull(changes.getValue("remove").after)
        val changed = changes.getValue("move")
        assertTrue(changed.isMoved)
        assertTrue(changed.before!!.schedule().endsWith("kl. 17:00–18:00"))
        assertTrue(changed.after!!.schedule().endsWith("kl. 18:30–19:30"))
    }

    @Test fun excludesPrivateAndReminderRowsFromSnapshot() {
        val events = listOf(
            event("private", source = "private_event"),
            event("swedish", source = "PRIVAT"),
            event("reminder", source = "reminder_persistent"),
            event("legacy", title = " 🔔 Gammal påminnelse"),
            event("shared"),
        )
        assertEquals(listOf("shared"), FamilyCalendarChanges.snapshot(events, today).map { it.id })
    }

    @Test fun comparesNamesAndMemberWithoutCallingItATimeChange() {
        val original = event("event", memberId = ALL_FAMILY_MEMBER_ID)
        val renamed = original.copy(title = "Simskola", memberId = "selected")
        val before = FamilyCalendarChanges.snapshot(listOf(original), today)
        val after = FamilyCalendarChanges.snapshot(listOf(renamed), today)
        val change = FamilyCalendarChanges.compare(before, after, today).single()
        assertFalse(change.isMoved)
        assertEquals("Simning", change.before!!.title)
        assertEquals("Simskola", change.after!!.title)
        assertNull(change.before!!.memberId)
        assertEquals("selected", change.after!!.memberId)
    }

    @Test fun timeNoLongerInWindowCanStillBeAMoveNotACancellation() {
        val old = FamilyCalendarChanges.snapshot(listOf(event("same")), today)
        val current = FamilyCalendarChanges.snapshot(
            listOf(event("same", date = today.minusDays(21))), today, setOf("same"),
        )
        val change = FamilyCalendarChanges.compare(old, current, today).single()
        assertTrue(change.isMoved)
        assertEquals(today.minusDays(21), change.after!!.date)
    }

    @Test fun anEventAgingOutIsNotACancellation() {
        val baseline = FamilyCalendarChanges.snapshot(listOf(event("old", date = today.minusDays(14))), today)
        val current = FamilyCalendarChanges.snapshot(emptyList(), today.plusDays(1))
        assertTrue(FamilyCalendarChanges.compare(baseline, current, today.plusDays(1)).isEmpty())
    }

    @Test fun noTimeAndOvernightEventsHaveReadableSchedules() {
        val untimed = event("day", time = "", endTime = null, endDate = null)
        val overnight = event("overnight", endDate = today.plusDays(1), endTime = "01:00")
        val rows = FamilyCalendarChanges.snapshot(listOf(untimed, overnight), today).associateBy { it.id }
        assertFalse(rows.getValue("day").schedule().contains("00:00"))
        assertTrue(rows.getValue("overnight").schedule().contains("kl. 17:00 – "))
        assertTrue(rows.getValue("overnight").schedule().endsWith("kl. 01:00"))
    }
}
