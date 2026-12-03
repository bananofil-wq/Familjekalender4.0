package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class UpcomingCalendarOverviewTest {
    private val monday = LocalDate.of(2026, 11, 30)
    private val thursday = monday.plusDays(3)
    private val member = SyncMember("member", "Test", "", 0L)

    private fun event(
        id: String, date: LocalDate, time: String = "08:00", endTime: String = "15:00", source: String = "manual",
    ) = SyncEvent(id, id, date, time, member.id, source, endTime = endTime)

    @Test fun thursdayDoesNotShowMondaysClashOrActivity() {
        val school = event("Skola", monday)
        val appointment = event("Drop in", monday, "14:30", "16:30")
        val today = event("Dagens aktivitet", thursday)
        val saturday = event("Lördag", monday.plusDays(5))
        val events = listOf(school, appointment, today, saturday)
        val clashes = analyzeCalendarConflicts(events, listOf(member))
        assertEquals(1, clashes.count { it.date == monday })
        val result = upcomingCalendarWeek(events, clashes, monday, thursday)
        assertTrue(result.conflicts.isEmpty())
        assertEquals(listOf(today, saturday), result.activities)
        assertEquals(2, events.count { it.date == monday }) // History is not deleted or rewritten.
    }

    @Test fun datedRemindersDisappearAfterTheirDayButPerpetualDoesNotExpire() {
        val datedPast = event("Gammal", monday, source = "reminder")
        val datedToday = event("Idag", thursday, source = "reminder_no_time")
        val perpetual = event("Utan slutdatum", monday, source = "reminder_persistent")
        val events = listOf(datedPast, datedToday, perpetual)
        assertEquals(listOf(perpetual, datedToday), upcomingCalendarWeek(events, emptyList(), monday, thursday).reminders)
        assertTrue(upcomingCalendarWeek(events, emptyList(), monday, monday.plusDays(7)).reminders.isEmpty())
    }

    @Test fun stillShowsClashesTodayAndInSelectedFutureWeeks() {
        val futureMonday = monday.plusDays(7)
        val events = listOf(
            event("Nu1", thursday), event("Nu2", thursday, "14:30", "16:30"),
            event("Sedan1", futureMonday), event("Sedan2", futureMonday, "14:30", "16:30"),
        )
        val clashes = analyzeCalendarConflicts(events, listOf(member))
        assertEquals(listOf(thursday), upcomingCalendarWeek(events, clashes, monday, thursday).conflicts.map { it.date })
        assertEquals(listOf(futureMonday), upcomingCalendarWeek(events, clashes, futureMonday, thursday).conflicts.map { it.date })
        assertFalse(isUpcomingOverviewDate(monday, monday, thursday))
    }
}
