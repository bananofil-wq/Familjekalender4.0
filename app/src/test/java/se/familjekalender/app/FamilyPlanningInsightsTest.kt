package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class FamilyPlanningInsightsTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val a = SyncMember("a", "Person A", "vuxen", 0L)
    private val b = SyncMember("b", "Person B", "vuxen", 0L)
    private fun event(id: String, title: String, date: LocalDate = today, member: String? = "a",
                      time: String = "17:00", source: String = "manual") =
        SyncEvent(id, title, date, time, member, source, endTime = "18:00")

    @Test fun personalReportShowsOnlyRelevantSharedEvents() {
        val events = listOf(event("1", "Möte A"), event("2", "Möte B", member = "b"),
            event("3", "Gemensam aktivitet", member = null), event("4", "Hemlig påminnelse", source = "private_reminder"))
        val text = FamilyPlanningInsights.dailyReport(events, a, today)
        assertTrue(text.contains("Möte A"))
        assertTrue(text.contains("Gemensam aktivitet"))
        assertFalse(text.contains("Möte B"))
        assertFalse(text.contains("Hemlig"))
    }
    @Test fun routineSuggestionRequiresThreeDistinctDatesAndMissingNextEvent() {
        val history = (1L..3L).map { event(it.toString(), "Simning", today.minusWeeks(it)) }
        assertEquals(1, FamilyPlanningInsights.routineSuggestions(history, listOf(a,b), today).size)
        assertTrue(FamilyPlanningInsights.routineSuggestions(history.take(2), listOf(a,b), today).isEmpty())
        assertTrue(FamilyPlanningInsights.routineSuggestions(history + event("next", "Simning"), listOf(a,b), today).isEmpty())
    }
    @Test fun menuChoosesQuickDinnerWhenEveningBusy() {
        val result = FamilyPlanningInsights.menu(listOf(event("1","Träning")), today)
        assertEquals(7, result.size)
        assertEquals(15, result.first().minutes)
        assertEquals(today.plusDays(6), result.last().date)
        assertTrue(result.all { it.ingredients.isNotEmpty() })
        assertTrue(FamilyPlanningInsights.menu(emptyList(),today).first().minutes > 15)
    }
    @Test fun assistantRoutesPlanningQuestions() {
        val events = listOf(event("1","Möte A"),event("2","Möte B",member="b"))
        val reply = FamilyIntelligenceEngine.answer("Min dagsrapport",events,listOf(a,b),emptyList(),today,"a")
        assertTrue(reply.text.contains("Möte A"))
        assertFalse(reply.text.contains("Möte B"))
        assertTrue(FamilyIntelligenceEngine.answer("Föreslå veckomeny",events,listOf(a,b),emptyList(),today).text.contains("Middagsförslag"))
    }
}
