package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class FamilyIntelligenceEngineTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val members = listOf(SyncMember("a", "Person A", "vuxen", 0L))
    private fun event(id: String, title: String, day: LocalDate = today, time: String = "10:00",
                      end: String? = "11:00", source: String = "manual") =
        SyncEvent(id, title, day, time, "a", source, endTime = end)

    @Test fun activityDraftRequiresReviewAndValidDate() {
        val result = FamilyIntelligenceEngine.answer("Lägg till simning imorgon", emptyList(), members, emptyList(), today)
        assertEquals(FamilyIntelligenceDraft("simning", today.plusDays(1)), result.draft)
        assertNull(FamilyIntelligenceEngine.answer("Lägg till simning 2026-02-30", emptyList(), members, emptyList(), today).draft)
        assertNull(FamilyIntelligenceEngine.answer("Lägg till simning varje tisdag imorgon", emptyList(), members, emptyList(), today).draft)
    }
    @Test fun privateItemsNeverAppear() {
        val privateItem = event("p", "hemligt", source = "private_reminder")
        val response = FamilyIntelligenceEngine.answer("Vad händer idag?", listOf(privateItem), members, emptyList(), today)
        assertFalse(response.text.contains("hemligt"))
        assertEquals(0, FamilyIntelligenceEngine.report(listOf(privateItem), members, today).activityCount)
    }
    @Test fun gapsAndPackingAreSeparateFromConfirmedConflicts() {
        val first = event("1", "Möte")
        val next = event("2", "Träning", time = "11:15", end = "12:00")
        val tomorrow = event("3", "Simning", today.plusDays(1))
        val birthday = event("4", "🌈 Födelsedag")
        val reminder = event("5", "🔔 Ring", source = "reminder")
        val result = FamilyIntelligenceEngine.report(listOf(first, next, tomorrow, birthday, reminder), members, today)
        assertEquals(3, result.activityCount)
        assertEquals(0, result.conflictCount)
        assertTrue(result.insights.any { it.contains("15 min") })
        assertTrue(result.insights.any { it.contains("badkläder") })
    }
    @Test fun overlappingActivitiesAreDetected() {
        val result = FamilyIntelligenceEngine.report(listOf(event("1", "Möte"), event("2", "Träning", time = "10:30", end = "11:30")), members, today)
        assertEquals(1, result.conflictCount)
    }
    @Test fun shoppingOnlyShowsUncheckedItems() {
        val reply = FamilyIntelligenceEngine.answer("Vad behöver vi handla?", emptyList(), members,
            listOf(SyncShoppingItem("1", "Mjölk", false), SyncShoppingItem("2", "Bröd", true)), today)
        assertTrue(reply.text.contains("Mjölk"))
        assertFalse(reply.text.contains("Bröd"))
    }
}
