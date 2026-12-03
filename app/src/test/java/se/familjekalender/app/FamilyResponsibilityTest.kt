package se.familjekalender.app

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class FamilyResponsibilityTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val members = listOf(
        SyncMember("a", "Person A", "mamma", 0L),
        SyncMember("b", "Person B", "pappa", 0L),
        SyncMember("c", "Person C", "barn", 0L),
    )

    @Test fun onlyAdultsAndActualOverlaps() {
        val events = listOf(SyncEvent("1", "Jobb", today, "16:30", "a", "manual", endTime = "17:15"))
        val result = FamilyPlanningInsights.responsibility(events, members, today, LocalTime.of(17, 0))
        assertTrue(result.contains("Person A: bokad"))
        assertTrue(result.contains("Person B: möjlig"))
        assertFalse(result.contains("Person C"))
    }

    @Test fun missingTimeIsNotAssumedFree() {
        val events = listOf(SyncEvent("1", "Möte", today, "", "a", "manual"))
        val result = FamilyPlanningInsights.responsibility(events, members, today, LocalTime.of(17, 0))
        assertTrue(result.contains("Person A: osäkert"))
    }

    @Test fun sharedActivitiesAndPrivateReminders() {
        val events = listOf(
            SyncEvent("1", "Gemensamt", today, "17:00", null, "manual", endTime = "18:00"),
            SyncEvent("2", "Hemlig", today, "17:00", "a", "private_reminder", endTime = "18:00"),
        )
        val result = FamilyPlanningInsights.responsibility(events, members, today, LocalTime.of(17, 0))
        assertTrue(result.contains("Person A: bokad"))
        assertTrue(result.contains("Person B: bokad"))
        assertFalse(result.contains("Hemlig"))
    }

    @Test fun assistantRoutesAndRejectsBadTime() {
        val valid = FamilyIntelligenceEngine.answer("Vem kan handla imorgon kl 17:00?", emptyList(), members, emptyList(), today)
        assertTrue(valid.text.contains("Person A: möjlig"))
        assertNull(valid.draft)
        val invalid = FamilyIntelligenceEngine.answer("Vem kan hämta imorgon kl 99:00?", emptyList(), members, emptyList(), today)
        assertTrue(invalid.text.contains("inte giltigt"))
    }
}
