package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class EventPackingListTest {
    @Test fun markingOneOccurrenceDoesNotChangeTheNextOccurrence() {
        val template = PackingItem("item", "Handduk", sharedSeries = true)
        val first = PackingList(listOf(template), emptySet())
        val next = PackingList(listOf(template), emptySet())
        assertEquals(setOf("item"), first.withCheck("item", true).checkedIds)
        assertTrue(next.checkedIds.isEmpty())
        assertTrue(first.withCheck("item", true).withCheck("item", false).checkedIds.isEmpty())
    }

    @Test fun labelsAreTrimmedAndBounded() {
        assertEquals("Badkläder och handduk", normalizePackingLabel(" Badkläder   och handduk "))
        assertNull(normalizePackingLabel("   "))
        assertNull(normalizePackingLabel("a".repeat(81)))
    }

    @Test fun excludesPrivateRemindersBirthdaysAndImportedEvents() {
        val activity = SyncEvent("20000000-0000-4000-8000-000000000001", "Simning",
            LocalDate.of(2026, 12, 4), "17:00", null, "manual")
        assertTrue(supportsEventPackingList(activity))
        assertFalse(supportsEventPackingList(activity.copy(source = "manual_private")))
        assertFalse(supportsEventPackingList(activity.copy(source = "reminder")))
        assertFalse(supportsEventPackingList(activity.copy(source = "sportadmin")))
        assertFalse(supportsEventPackingList(activity.copy(title = "🌈 Födelsedag")))
    }

    @Test fun agendaPreviewKeepsSingleItemsAndOccurrenceChecksSeparate() {
        val today = LocalDate.of(2026, 12, 6)
        val series = "20000000-0000-4000-8000-000000000010"
        val first = SyncEvent("20000000-0000-4000-8000-000000000001", "Simning",
            today, "17:00", null, "manual", seriesId = series)
        val second = first.copy(id = "20000000-0000-4000-8000-000000000002", date = today.plusDays(1))
        val private = first.copy(id = "20000000-0000-4000-8000-000000000003", source = "manual_private")
        val unrelated = first.copy(id = "20000000-0000-4000-8000-000000000004", seriesId = null)
        val items = listOf(
            PackingPreviewItem("one", "Badkläder", null, series),
            PackingPreviewItem("two", "Handduk", first.id, null),
        )
        val events = listOf(first, second, private, unrelated)
        assertEquals(mapOf(first.id to "Packa: Badkläder (+1)", second.id to "Packa: Badkläder",
            unrelated.id to null), packingPreviewsFor(events, items, emptyMap()))
        assertEquals(mapOf(first.id to "Packat 2/2", second.id to "Packa: Badkläder",
            unrelated.id to null), packingPreviewsFor(events, items, mapOf(first.id to setOf("one", "two"))))
        assertEquals(listOf(first, unrelated), packingEventsFor(events, today, today))
        assertEquals(mapOf(first.id to null), packingPreviewsFor(listOf(first), emptyList(), emptyMap()))
    }
}
