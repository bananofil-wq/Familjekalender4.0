package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class FamilyHandoffLabelsTest {
    private val date = LocalDate.of(2026, 12, 8)
    private val event = SyncEvent("activity", "Simning", date, "17:00", null, "manual", date, "18:00")
    private val pickup = EventHandoff(HandoffTask.PICKUP, "bella", true, handoffSlot(event), "v1")
    private val dropoff = EventHandoff(HandoffTask.DROPOFF, "kim", true, handoffSlot(event), "v3")
    private val prepare = EventHandoff(HandoffTask.PREPARE, "kim", true, handoffSlot(event), "v2")
    private val people = mapOf("bella" to "Bella", "kim" to "Kim")

    @Test fun followsDisplayTitleWithoutRenamingTheSavedActivity() {
        assertEquals("Simning (Bella hämtar; Kim förbereder)",
            FamilyHandoffLabels.title("Simning", event, listOf(prepare, pickup), people))
        assertEquals("Simning", event.title)
    }

    @Test fun compactCalendarCaptionKeepsBothHandoffsAndPendingStatus() {
        assertEquals("(Bella hämtar; Kim lämnar)",
            FamilyHandoffLabels.caption(event, listOf(dropoff, pickup), people))
        assertEquals("(Bella hämtar; Kim tillfrågad om lämning)",
            FamilyHandoffLabels.caption(event, listOf(pickup, dropoff.copy(accepted = false)), people))
        assertEquals(null, FamilyHandoffLabels.caption(
            event.copy(source = "private_reminder"), listOf(pickup, dropoff), people))
    }

    @Test fun requestsAndMovedTimesAreNotShownAsConfirmed() {
        assertEquals("Simning (Bella tillfrågad om hämtning)",
            FamilyHandoffLabels.title("Simning", event, listOf(pickup.copy(accepted = false)), people))
        assertEquals("Simning (Bella behöver bekräfta hämtning)",
            FamilyHandoffLabels.title("Simning", event.copy(time = "17:30"), listOf(pickup), people))
    }

    @Test fun privateItemsAndUnknownMembersDoNotGetLabels() {
        assertEquals("Hemligt", FamilyHandoffLabels.title("Hemligt", event.copy(source = "private_reminder"), listOf(pickup), people))
        assertEquals("Simning", FamilyHandoffLabels.title("Simning", event, listOf(pickup), emptyMap()))
    }
}
