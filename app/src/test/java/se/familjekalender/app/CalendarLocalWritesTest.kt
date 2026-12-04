package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class CalendarLocalWritesTest {
    private val family = FamilySession("test-family", "Test", "TEST")
    private fun event(id: String, title: String = id) =
        SyncEvent(id, title, LocalDate.of(2026, 12, 4), "18:00", null, "manual")

    @Test
    fun savedRowSurvivesOlderReadAndRemainsUnique() {
        val log = CalendarLocalWriteLog()
        val start = log.revision.value
        val first = event("one")
        val edited = first.copy(title = "Edited")
        log.saved(family, first)
        log.saved(family, edited)
        assertEquals(listOf(edited), log.mergeAfter(family, start, listOf(first)))
        assertEquals(listOf(edited), log.mergeAfter(family, start, emptyList()))
        // A later authoritative read is free to remove a previously saved row.
        assertEquals(emptyList<SyncEvent>(), log.mergeAfter(family, log.revision.value, emptyList()))
    }

    @Test
    fun unrelatedFamilyAndOldCredentialsCannotSeeLocalEvents() {
        val log = CalendarLocalWriteLog()
        log.saved(family, event("one"))
        assertEquals(emptyList<SyncEvent>(), log.mergeAfter(family.copy(id = "other"), 0L, emptyList()))
        assertEquals(emptyList<SyncEvent>(), log.mergeAfter(family.copy(code = "OTHER"), 0L, emptyList()))
        assertEquals(listOf(event("one")), log.mergeAfter(family, 0L, emptyList()))
    }

    @Test
    fun aLocalSaveChangesTheListAdapterWithoutChangingTheme() {
        assertEquals(
            "familjekalender://widget/list/42?theme=MIDNATT_WIDGET&revision=1&localData=4",
            widgetListIdentity(42, "MIDNATT_WIDGET", 1, 4),
        )
    }
}
