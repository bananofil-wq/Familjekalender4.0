package se.familjekalender.app

import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FamilyHandoffPushTest {
    private val event = SyncEvent(
        id = "e07dc1b0-a4e0-4b13-958a-deadbeef0001",
        title = "Känslig aktivitet",
        date = LocalDate.of(2026, 12, 8),
        time = "16:30",
        memberId = "participant",
        source = "manual",
    )
    private val version = "e07dc1b0-a4e0-4b13-958a-deadbeef0002"
    private val nextVersion = "e07dc1b0-a4e0-4b13-958a-deadbeef0003"
    private val family = listOf("kim", "bella", "hugo", "bella", ALL_FAMILY_MEMBER_ID)
    private val pending = EventHandoff(HandoffTask.PICKUP, "bella", false, handoffSlot(event), version)

    @Test fun alertAllOtherMembersWhenSomeoneIsAskedAndPersonalizeOnlyTheAssignee() {
        val plan = FamilyHandoffPushPolicy.plan(event, "kim", family, null, pending)!!
        assertEquals(
            listOf(
                HandoffPushRecipient("bella", "Hämtning: Du har blivit tillfrågad."),
                HandoffPushRecipient("hugo", "Hämtning: En familjemedlem har blivit tillfrågad."),
            ),
            plan.recipients,
        )
        assertFalse(plan.recipients.any { it.body.contains(event.title) })
        assertEquals(event.id, FamilyHandoffPushPolicy.eventId(plan.key))
        assertEquals(event.id, plan.key.removePrefix("calendar:").substringBefore("#"))
        assertNull(FamilyHandoffPushPolicy.eventId("calendar:${event.id}"))
        assertNull(FamilyHandoffPushPolicy.eventId(plan.key + "#unexpected"))
    }

    @Test fun acceptanceAndReconfirmationHaveHonestCopyAndExcludeActor() {
        val accepted = pending.copy(accepted = true, version = nextVersion)
        val acceptedPlan = FamilyHandoffPushPolicy.plan(event, "bella", family, pending, accepted)!!
        assertEquals(listOf("kim", "hugo"), acceptedPlan.recipients.map { it.memberId })
        assertTrue(acceptedPlan.recipients.all { it.body.contains("har tagit ansvaret") })

        val moved = event.copy(time = "17:00")
        val reconfirmed = accepted.copy(slot = handoffSlot(moved), version = version)
        val newPlan = FamilyHandoffPushPolicy.plan(moved, "bella", family, accepted, reconfirmed)!!
        assertTrue(newPlan.recipients.all { it.body.contains("bekräftat ansvaret på nytt") })
    }

    @Test fun declineWithdrawalAndReleaseAreDistinctAndUseRemovalKeys() {
        val declined = FamilyHandoffPushPolicy.plan(event, "bella", family, pending, null)!!
        val withdrawn = FamilyHandoffPushPolicy.plan(event, "kim", family, pending, null)!!
        val released = FamilyHandoffPushPolicy.plan(event, "bella", family, pending.copy(accepted = true), null)!!
        assertTrue(declined.recipients.all { it.body.contains("tackat nej") })
        assertTrue(withdrawn.recipients.all { it.body.contains("tagits tillbaka") })
        assertTrue(released.recipients.all { it.body == "Hämtning: Ansvaret är ledigt igen." })
        val requested = FamilyHandoffPushPolicy.plan(event, "kim", family, null, pending)!!
        assertNotEquals(requested.key, declined.key)
        assertEquals(event.id, FamilyHandoffPushPolicy.eventId(declined.key))
    }

    @Test fun sameStateAndUnrecognizedActorDoNotNotify() {
        assertNull(FamilyHandoffPushPolicy.plan(event, "kim", family, pending, pending.copy(version = nextVersion)))
        assertNull(FamilyHandoffPushPolicy.plan(event, "unknown", family, null, pending))
        assertNull(FamilyHandoffPushPolicy.plan(event, "kim", listOf("kim"), null, pending))
    }

    @Test fun postWriteEffectsOnlyRunOnceAfterAcknowledgment() = runBlocking {
        var callbacks = 0
        assertFalse(afterConfirmedHandoffWrite(
            write = { throw IllegalStateException("Conflict") },
            onCommitted = { callbacks++ },
        ))
        assertEquals(0, callbacks)
        val steps = mutableListOf<String>()
        assertTrue(afterConfirmedHandoffWrite(
            write = { steps += "saved"; pending },
            onCommitted = { row -> assertEquals(pending, row); steps += "queued"; callbacks++ },
        ))
        assertEquals(listOf("saved", "queued"), steps)
        assertEquals(1, callbacks)
    }

    @Test fun coroutineCancellationIsNotConvertedIntoSuccess() = runBlocking {
        try {
            afterConfirmedHandoffWrite(
                write = { throw CancellationException("dismissed") },
                onCommitted = { fail("Must not enqueue after cancellation") },
            )
            fail("Expected cancellation to propagate")
        } catch (_: CancellationException) {
            // Expected.
        }
    }
}
