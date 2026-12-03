package se.familjekalender.app

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class FamilyIntelligenceFinalTest {
    @Test fun scanExtractsSwedishDatesAndTimes() {
        val result = FamilyDocumentParser.drafts("Simning 5 december 2026 kl 10:30–11:30\nKalas 06/12/2026 14:00")
        assertEquals(2, result.size)
        assertEquals("Simning", result[0].title)
        assertEquals(LocalDate.of(2026,12,5), result[0].date)
        assertEquals(LocalTime.of(10,30), result[0].start)
        assertEquals(LocalTime.of(11,30), result[0].end)
        assertEquals(LocalTime.of(14,0), result[1].start)
        assertNull(result[1].end)
    }
    @Test fun scanDoesNotInventDatesOrTimes() {
        assertTrue(FamilyDocumentParser.drafts("Simning på tisdag kl 17:00").isEmpty())
        assertTrue(FamilyDocumentParser.drafts("Möte 2026-02-30").isEmpty())
        assertTrue(FamilyDocumentParser.drafts("2026-12-01 till 2026-12-02").isEmpty())
        val result = FamilyDocumentParser.drafts("Kalas 2026-12-05").single()
        assertNull(result.start)
        assertNull(result.end)
    }
    @Test fun widgetOnlyShowsUsefulGenericTips() {
        assertNull(FamilyWidgetIntelligence.hint(0, emptyList()))
        assertEquals("AI · Packa badkläder inför imorgon", FamilyWidgetIntelligence.hint(0, listOf("Hugo simning")))
        assertEquals("AI · Många aktiviteter idag", FamilyWidgetIntelligence.hint(3, emptyList()))
        assertFalse(FamilyWidgetIntelligence.hint(0, listOf("Hugo simning"))!!.contains("Hugo"))
    }
    @Test fun cloudEndpointRequiresHttpsWithoutCredentialsOrQuery() {
        assertTrue(FamilyLanguageGateway.validEndpoint("https://example.com/ask"))
        assertFalse(FamilyLanguageGateway.validEndpoint("http://example.com/ask"))
        assertFalse(FamilyLanguageGateway.validEndpoint("https://user:pass@example.com/ask"))
        assertFalse(FamilyLanguageGateway.validEndpoint("https://example.com/ask?key=secret"))
        assertFalse(FamilyLanguageGateway.validEndpoint("https://example.com/ask#other"))
    }
}
