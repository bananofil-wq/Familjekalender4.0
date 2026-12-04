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

internal data class HandoffPushRecipient(val memberId: String, val body: String, val actionKey: String? = null)
internal data class HandoffPushPlan(val key: String, val recipients: List<HandoffPushRecipient>)

private enum class HandoffPushChange { REQUESTED, ACCEPTED, RECONFIRMED, DECLINED, WITHDRAWN, RELEASED }

internal object FamilyHandoffPushPolicy {
    private val idPattern = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    private val keyPattern = Regex("calendar:($idPattern)#handoff-(?:save|remove)-$idPattern", RegexOption.IGNORE_CASE)

    private val requestPattern = Regex(
        "calendar:($idPattern)#handoff-request-(pickup|dropoff|prepare)-($idPattern)-($idPattern)",
        RegexOption.IGNORE_CASE,
    )
    private val validId = Regex(idPattern, RegexOption.IGNORE_CASE)

    /** Covers the calendar-only payload emitted by the existing notify-family backend. */
    fun eventId(key: String): String? =
        keyPattern.matchEntire(key)?.groupValues?.get(1)
            ?: requestPattern.matchEntire(key)?.groupValues?.get(1)

    fun requestAction(key: String, memberId: String?): HandoffNotificationRequest? {
        val match = requestPattern.matchEntire(key) ?: return null
        val (eventId, task, version, assignee) = match.destructured
        if (!assignee.equals(memberId, ignoreCase = true)) return null
        return HandoffNotificationRequest(eventId, HandoffTask.valueOf(task.uppercase(java.util.Locale.ROOT)), version, assignee)
    }

    fun plan(
        event: SyncEvent,
        actorId: String,
        familyMemberIds: List<String>,
        before: EventHandoff?,
        after: EventHandoff?,
        names: Map<String, String> = emptyMap(),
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
        fun name(id: String?): String? = id?.let(names::get)
            ?.replace(Regex("""[\p{Cntrl}\s]+"""), " ")?.trim()?.take(50)?.takeIf(String::isNotBlank)
        val requestedName = name(after?.assignee)
        val ownerName = name(after?.assignee ?: before?.assignee)
        val verb = when (task) {
            HandoffTask.PICKUP -> "hämtar"
            HandoffTask.DROPOFF -> "lämnar"
            HandoffTask.PREPARE -> "förbereder"
        }
        val ask = when (task) {
            HandoffTask.PICKUP -> "hämta"
            HandoffTask.DROPOFF -> "lämna"
            HandoffTask.PREPARE -> "förbereda"
        }
        val recipients = familyMemberIds.asSequence()
            .filter { it.isNotBlank() && it != actorId && it != ALL_FAMILY_MEMBER_ID }
            .distinct()
            .map { target ->
                val body = when (change) {
                    HandoffPushChange.REQUESTED -> if (target == after?.assignee) {
                        requestedName?.let { "$it, kan du $ask?" } ?: "Du har blivit tillfrågad."
                    } else {
                        "${requestedName ?: "En familjemedlem"} har blivit tillfrågad."
                    }
                    HandoffPushChange.ACCEPTED -> ownerName?.let { "$it $verb." } ?: "En familjemedlem har tagit ansvaret."
                    HandoffPushChange.RECONFIRMED -> ownerName?.let { "$it $verb och har bekräftat den nya tiden." }
                        ?: "En familjemedlem har bekräftat ansvaret på nytt."
                    HandoffPushChange.DECLINED -> "${ownerName ?: "En familjemedlem"} har tackat nej. Ansvaret är ledigt igen."
                    HandoffPushChange.WITHDRAWN -> "En förfrågan har tagits tillbaka."
                    HandoffPushChange.RELEASED -> "Ansvaret är ledigt igen."
                }
                // Only the intended person's requested notification has an action.
                // The data-only key travels through the existing notify-family function.
                val actionKey = if (change == HandoffPushChange.REQUESTED && target == after?.assignee &&
                    validId.matches(target) && validId.matches(version)
                ) "calendar:${event.id}#handoff-request-${task.name.lowercase(java.util.Locale.ROOT)}-$version-$target"
                else null
                HandoffPushRecipient(target, "$subject: $body", actionKey)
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
                                .put("dedupe_key", recipient.actionKey ?: plan.key),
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
