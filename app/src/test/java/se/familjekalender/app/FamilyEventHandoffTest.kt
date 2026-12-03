package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class FamilyEventHandoffTest {
    private val date = LocalDate.of(2026, 12, 8)
    private val activity = SyncEvent("event", "Simning", date, "17:00", null, "manual", date, "18:00")
    private val accepted = EventHandoff(HandoffTask.PICKUP, "member", true, handoffSlot(activity), "version")

    @Test fun timeOrDayChangesRequireReconfirmation() {
        assertEquals(HandoffStatus.ACCEPTED, accepted.status(activity))
        assertEquals(HandoffStatus.RECONFIRM, accepted.status(activity.copy(time = "17:30")))
        assertEquals(HandoffStatus.RECONFIRM, accepted.status(activity.copy(date = date.plusDays(1))))
    }

    @Test fun changesToTitleAloneDoNotResetResponsibility() {
        assertEquals(HandoffStatus.ACCEPTED, accepted.status(activity.copy(title = "Simning i stora bassängen")))
    }

    @Test fun unacceptedRequestDoesNotLookConfirmed() {
        assertEquals(HandoffStatus.REQUESTED, accepted.copy(accepted = false).status(activity))
        assertEquals(HandoffStatus.OPEN, accepted.copy(assignee = null, accepted = false).status(activity))
    }
}
