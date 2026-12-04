package se.familjekalender.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class HandoffNotificationActionTest {
    private val id = "e07dc1b0-a4e0-4b13-958a-deadbeef0001"
    private val version = "e07dc1b0-a4e0-4b13-958a-deadbeef0002"
    private val actor = "e07dc1b0-a4e0-4b13-958a-deadbeef0003"
    private val assignee = "e07dc1b0-a4e0-4b13-958a-deadbeef0004"
    private val sibling = "e07dc1b0-a4e0-4b13-958a-deadbeef0005"
    private val event = SyncEvent(id, "Privat exempelrubrik", LocalDate.of(2026, 12, 9), "16:30", sibling, "manual")
    private val pending = EventHandoff(HandoffTask.PICKUP, assignee, false, handoffSlot(event), version)
    private val family = listOf(actor, assignee, sibling)
    private val names = mapOf(actor to "Alex", assignee to "  Robin\n ", sibling to "Sam")

    @Test fun onlyAssignedMemberGetsActionAndFamilyGetsNamedCopy() {
        val plan = FamilyHandoffPushPolicy.plan(event, actor, family, null, pending, names)!!
        val target = plan.recipients.single { it.memberId == assignee }
        val onlooker = plan.recipients.single { it.memberId == sibling }
        assertEquals("Hämtning: Robin, kan du hämta?", target.body)
        assertEquals("Hämtning: Robin har blivit tillfrågad.", onlooker.body)
        assertNull(onlooker.actionKey)
        assertFalse(plan.recipients.any { it.body.contains(event.title) })
        val key = target.actionKey!!
        assertEquals(event.id, FamilyHandoffPushPolicy.eventId(key))
        assertEquals("Jag hämtar", FamilyHandoffNotificationAction.requestForDevice("family", "family", key, assignee)!!.actionLabel)
        assertNull(FamilyHandoffNotificationAction.requestForDevice("family", "family", key, sibling))
        assertNull(FamilyHandoffNotificationAction.requestForDevice("family", "other", key, assignee))
        assertNull(FamilyHandoffNotificationAction.requestForDevice(null, "family", key, assignee))
        assertNull(FamilyHandoffNotificationAction.requestForDevice("family", "family", plan.key, assignee))
    }

    @Test fun normalNotificationTapRetainsTheHandoffRoutingKey() {
        val key = FamilyHandoffPushPolicy.plan(event, actor, family, null, pending, names)!!
            .recipients.first { it.memberId == assignee }.actionKey!!
        assertEquals(key, FamilyEventPopup.routingId(key.removePrefix("calendar:"), key, "push-id"))
        assertEquals(key, FamilyEventPopup.routingId(key.removePrefix("calendar:"), "", "push-id"))
        assertEquals(id, FamilyEventPopup.routingId(id, "calendar:$id", "push-id"))
    }

    @Test fun notificationCanOnlyConfirmOriginalTaskMemberVersionAndTime() {
        val key = FamilyHandoffPushPolicy.plan(event, actor, family, null, pending, names)!!
            .recipients.first { it.memberId == assignee }.actionKey!!
        val request = FamilyHandoffPushPolicy.requestAction(key, assignee)!!
        assertTrue(request.matches(event, pending))
        assertFalse(request.matches(event.copy(time = "17:00"), pending))
        assertFalse(request.matches(event, pending.copy(accepted = true)))
        assertFalse(request.matches(event, pending.copy(task = HandoffTask.DROPOFF)))
        assertFalse(request.matches(event, pending.copy(assignee = sibling)))
        assertFalse(request.matches(event, pending.copy(version = actor)))
    }

    @Test fun acceptanceShowsPersonAndActionInFamilyNotification() {
        val pickup = pending.copy(accepted = true, version = sibling)
        val accepted = FamilyHandoffPushPolicy.plan(event, assignee, family, pending, pickup, names)!!
        assertEquals(setOf(actor, sibling), accepted.recipients.map { it.memberId }.toSet())
        assertTrue(accepted.recipients.all { it.body == "Hämtning: Robin hämtar." && it.actionKey == null })
        val dropoff = pending.copy(task = HandoffTask.DROPOFF)
        val dropoffAccepted = FamilyHandoffPushPolicy.plan(event, assignee, family, dropoff,
            dropoff.copy(accepted = true, version = sibling), names)!!
        assertTrue(dropoffAccepted.recipients.all { it.body == "Lämning: Robin lämnar." })
    }
}
