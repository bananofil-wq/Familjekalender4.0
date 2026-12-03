package se.familjekalender.app

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

internal data class HandoffPushRecipient(val memberId: String, val body: String)
internal data class HandoffPushPlan(val key: String, val recipients: List<HandoffPushRecipient>)

private enum class HandoffPushChange { REQUESTED, ACCEPTED, RECONFIRMED, DECLINED, WITHDRAWN, RELEASED }

internal object FamilyHandoffPushPolicy {
    private val idPattern = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    private val keyPattern = Regex("calendar:($idPattern)#handoff-(?:save|remove)-$idPattern", RegexOption.IGNORE_CASE)

    /** Covers the calendar-only payload emitted by the existing notify-family backend. */
    fun eventId(key: String): String? = keyPattern.matchEntire(key)?.groupValues?.get(1)

    fun plan(
        event: SyncEvent,
        actorId: String,
        familyMemberIds: List<String>,
        before: EventHandoff?,
        after: EventHandoff?,
    ): HandoffPushPlan? {
        val task = after?.task ?: before?.task ?: return null
        val version = after?.version ?: before?.version ?: return null
        if (actorId.isBlank() || actorId == ALL_FAMILY_MEMBER_ID || actorId !in familyMemberIds) return null
        if (before?.assignee == after?.assignee && before?.status(event) == after?.status(event)) return null

        val previousStatus = before?.status(event) ?: HandoffStatus.OPEN
        val newStatus = after?.status(event) ?: HandoffStatus.OPEN
        val change = when (newStatus) {
            HandoffStatus.REQUESTED -> HandoffPushChange.REQUESTED
            HandoffStatus.ACCEPTED -> if (previousStatus == HandoffStatus.RECONFIRM && before?.assignee == after?.assignee) {
                HandoffPushChange.RECONFIRMED
            } else {
                HandoffPushChange.ACCEPTED
            }
            HandoffStatus.OPEN -> when (previousStatus) {
                HandoffStatus.REQUESTED -> if (before?.assignee == actorId) {
                    HandoffPushChange.DECLINED
                } else {
                    HandoffPushChange.WITHDRAWN
                }
                HandoffStatus.ACCEPTED, HandoffStatus.RECONFIRM -> HandoffPushChange.RELEASED
                HandoffStatus.OPEN -> return null
            }
            HandoffStatus.RECONFIRM -> return null
        }
        val operation = if (after == null) "remove" else "save"
        val key = "calendar:${event.id}#handoff-$operation-$version"
        if (eventId(key) == null) return null
        val subject = when (task) {
            HandoffTask.PICKUP -> "Hämtning"
            HandoffTask.DROPOFF -> "Lämning"
            HandoffTask.PREPARE -> "Förberedelser"
        }
        val recipients = familyMemberIds.asSequence()
            .filter { it.isNotBlank() && it != actorId && it != ALL_FAMILY_MEMBER_ID }
            .distinct()
            .map { target ->
                val body = when (change) {
                    HandoffPushChange.REQUESTED -> if (target == after?.assignee) {
                        "Du har blivit tillfrågad."
                    } else {
                        "En familjemedlem har blivit tillfrågad."
                    }
                    HandoffPushChange.ACCEPTED -> "En familjemedlem har tagit ansvaret."
                    HandoffPushChange.RECONFIRMED -> "En familjemedlem har bekräftat ansvaret på nytt."
                    HandoffPushChange.DECLINED -> "En familjemedlem har tackat nej. Ansvaret är ledigt igen."
                    HandoffPushChange.WITHDRAWN -> "En förfrågan har tagits tillbaka."
                    HandoffPushChange.RELEASED -> "Ansvaret är ledigt igen."
                }
                HandoffPushRecipient(target, "$subject: $body")
            }.toList()
        return recipients.takeIf { it.isNotEmpty() }?.let { HandoffPushPlan(key, it) }
    }
}

/** Only an acknowledged, conditional cloud write can produce post-write effects. */
internal suspend fun afterConfirmedHandoffWrite(
    write: suspend () -> EventHandoff?,
    onCommitted: (EventHandoff?) -> Unit,
): Boolean {
    val result = try {
        write()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return false
    }
    onCommitted(result)
    return true
}

internal object FamilyHandoffPush {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrentRequests = Semaphore(4)

    fun enqueue(session: FamilySession, plan: HandoffPushPlan, senderDeviceId: String?) {
        val sender = senderDeviceId?.takeIf { it.isNotBlank() } ?: return
        // Explicit per-member delivery excludes all of the actor's devices. No retry:
        // a transport timeout may still mean OneSignal accepted the notification.
        plan.recipients.forEach { recipient ->
            scope.launch {
                concurrentRequests.withPermit {
                    try {
                        SupabaseSync.request(
                            "POST", "/functions/v1/notify-family",
                            JSONObject()
                                .put("family_id", session.id)
                                .put("title", "Ansvar i kalendern")
                                .put("body", recipient.body)
                                .put("target_member_id", recipient.memberId)
                                .put("sender_device_id", sender)
                                .put("dedupe_key", plan.key),
                            session.code,
                            preferRepresentation = false,
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        Log.w("FamilyHandoffPush", "Handoff saved; notification could not be confirmed")
                    }
                }
            }
        }
    }
}
