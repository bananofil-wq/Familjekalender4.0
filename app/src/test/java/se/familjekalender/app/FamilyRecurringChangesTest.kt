package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class FamilyRecurringChangesTest {
    private val date = LocalDate.of(2026, 12, 8)
    private fun occurrence(id: String, offset: Long = 0, series: String? = "swimming", time: String = "17:00") =
        SyncEvent(id, "Simning", date.plusDays(offset), time, "hugo", "manual", endTime = "18:00", seriesId = series)

    private fun edit(
        occurrence: SyncEvent,
        others: List<SyncEvent>,
        scope: SeriesEditScope,
        time: String = occurrence.time,
        date: LocalDate = occurrence.date,
        title: String = occurrence.title,
    ) = planRecurringOccurrenceEdit(
        occurrence, others, scope, title, date, time, occurrence.endTime, occurrence.memberId, occurrence.source,
    )

    @Test fun oneOffSkipCannotRemoveAnAdjacentOccurrence() {
        val selected = occurrence("this")
        val past = occurrence("past", -7)
        val next = occurrence("next", 7)
        assertEquals(listOf(selected), recurringEventTargets(selected, listOf(past, next, selected), SeriesEditScope.THIS))
    }

    @Test fun changingOneOccurrenceDetachesOnlyThatOccurrence() {
        val selected = occurrence("this")
        val next = occurrence("next", 7)
        val patches = edit(selected, listOf(selected, next), SeriesEditScope.THIS, time = "16:00")
        assertEquals(listOf(selected), patches.map { it.event })
        assertTrue(patches.single().detachFromSeries)
        assertEquals("16:00", patches.single().time)
    }

    @Test fun changingFromHereKeepsHistoryEvenOnSameDay() {
        val selected = occurrence("this")
        val earlier = occurrence("earlier", time = "15:00")
        val past = occurrence("past", -7)
        val next = occurrence("next", 7)
        val otherSeries = occurrence("other", 14, series = "not-swimming")
        val patches = edit(selected, listOf(earlier, past, next, otherSeries), SeriesEditScope.THIS_AND_FUTURE, date = date.plusDays(2))
        assertEquals(listOf(selected, next), patches.map { it.event })
        assertEquals(listOf(date.plusDays(2), date.plusDays(9)), patches.map { it.date })
        assertFalse(patches.any { it.detachFromSeries })
    }

    @Test fun editingOnlyTitleLeavesOtherDatesOwnTimesAndPeopleUntouched() {
        val selected = occurrence("this")
        val next = occurrence("next", 7, time = "16:00").copy(memberId = "else", endTime = "17:00")
        val patches = edit(selected, listOf(next), SeriesEditScope.THIS_AND_FUTURE, title = "Simskola")
        assertEquals("Simskola", patches.last().title)
        assertEquals("16:00", patches.last().time)
        assertEquals("17:00", patches.last().endTime)
        assertEquals("else", patches.last().memberId)
    }

    @Test fun similarStandaloneRowsAndImportedEventsAreNeverBulkEdited() {
        val standalone = occurrence("this", series = null)
        val sameTitle = occurrence("next", 7, series = null)
        assertEquals(listOf(standalone), recurringEventTargets(standalone, listOf(sameTitle), SeriesEditScope.WHOLE_SERIES))
        val selected = occurrence("explicit")
        val imported = occurrence("imported", 7).copy(source = "sportadmin")
        assertEquals(listOf(selected), recurringEventTargets(selected, listOf(imported), SeriesEditScope.WHOLE_SERIES))
    }

    @Test fun merelySavingDoesNotDetachAnOccurrence() {
        val selected = occurrence("this")
        assertTrue(edit(selected, emptyList(), SeriesEditScope.THIS).isEmpty())
    }
}
