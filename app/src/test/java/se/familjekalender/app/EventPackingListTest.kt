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
}
