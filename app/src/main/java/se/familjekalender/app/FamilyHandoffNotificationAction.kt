package se.familjekalender.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.onesignal.notifications.INotificationReceivedEvent
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class FamilyHandoffUpdate(val familyId: String, val revision: Long)

internal object FamilyHandoffUpdates {
    private val sequence = AtomicLong()
    private val mutable = MutableStateFlow<FamilyHandoffUpdate?>(null)
    val lastChange = mutable.asStateFlow()

    @Synchronized
    fun signal(familyId: String) {
        mutable.value = FamilyHandoffUpdate(familyId, sequence.incrementAndGet())
    }
}

internal data class HandoffNotificationRequest(
    val eventId: String,
    val task: HandoffTask,
    val version: String,
    val memberId: String,
) {
    val actionLabel: String get() = when (task) {
        HandoffTask.PICKUP -> "Jag hämtar"
        HandoffTask.DROPOFF -> "Jag lämnar"
        HandoffTask.PREPARE -> "Jag förbereder"
    }

    /** Old alerts must never accept another person's assignment or a moved activity. */
    fun matches(event: SyncEvent, row: EventHandoff): Boolean =
        event.id.equals(eventId, ignoreCase = true) && row.task == task &&
            row.assignee.equals(memberId, ignoreCase = true) && !row.accepted &&
            row.version.equals(version, ignoreCase = true) && row.slot == handoffSlot(event)
}

internal object FamilyHandoffNotificationAction {
    const val FAMILY = "handoff_family"
    const val KEY = "handoff_key"
    const val NOTIFICATION_ID = "handoff_notification_id"

    fun requestForDevice(
        activeFamilyId: String?,
        notificationFamilyId: String?,
        key: String,
        memberId: String?,
    ): HandoffNotificationRequest? =
        if (activeFamilyId.isNullOrBlank() || activeFamilyId != notificationFamilyId) null
        else FamilyHandoffPushPolicy.requestAction(key, memberId)

    fun decorate(event: INotificationReceivedEvent) {
        val notification = event.notification
        val data = notification.additionalData ?: return
        val context = event.context.applicationContext
        val prefs = context.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
        val familyId = data.optString("family_id").takeIf { it.isNotBlank() } ?: return
        val key = data.optString("dedupe_key")
        val request = requestForDevice(prefs.getString("family_id", null), familyId, key,
            prefs.getString("device_member_id", null)) ?: return
        val pending = PendingIntent.getActivity(
            context, 0,
            Intent(context, HandoffNotificationActionActivity::class.java).apply {
                // PendingIntent identity includes data, not extras. Each request gets
                // its own immutable token and never points at a different assignment.
                this.data = Uri.Builder().scheme("familjekalendern").authority("handoff")
                    .appendPath(familyId).appendPath(key).build()
                putExtra(FAMILY, familyId)
                putExtra(KEY, key)
                putExtra(NOTIFICATION_ID, notification.androidNotificationId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        notification.setExtender(NotificationCompat.Extender { builder ->
            builder.addAction(0, request.actionLabel, pending)
        })
    }
}

/** Only an explicit tap on the private activity's immutable intent attempts to write. */
class HandoffNotificationActionActivity : ComponentActivity() {
    private enum class Result { SAVING, SAVED, ALREADY_SAVED, STALE, WRONG_MEMBER, FAILED }
    private var result by mutableStateOf(Result.SAVING)
    private var eventId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val status = when (result) {
                    Result.SAVING -> "Sparar ditt svar…"
                    Result.SAVED -> "Ditt svar har sparats i familjekalendern."
                    Result.ALREADY_SAVED -> "Du har redan bekräftat det här ansvaret."
                    Result.STALE -> "Förfrågan eller tiden har ändrats. Öppna aktiviteten för att se vad som gäller."
                    Result.WRONG_MEMBER -> "Förfrågan gäller inte den familjemedlem som är vald på den här telefonen."
                    Result.FAILED -> "Svaret kunde inte sparas. Kontrollera anslutningen och försök igen."
                }
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text("Ansvar i kalendern") },
                    text = { Text(status) },
                    confirmButton = {
                        when {
                            result == Result.FAILED ->
                                TextButton(onClick = { saveResponse() }) { Text("Försök igen") }
                            eventId != null && result != Result.SAVING && result != Result.WRONG_MEMBER ->
                                TextButton(onClick = { openCalendar() }) { Text("Visa i kalendern") }
                            else -> TextButton(onClick = { finish() }) { Text("Stäng") }
                        }
                    },
                    dismissButton = {
                        if (result == Result.FAILED || (eventId != null && result != Result.SAVING &&
                            result != Result.WRONG_MEMBER)) TextButton(onClick = { finish() }) { Text("Stäng") }
                    },
                )
            }
        }
        saveResponse()
    }

    private fun openCalendar() {
        val id = eventId ?: return
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
            putExtra(MainActivity.EXTRA_OPEN_EVENT_ID, id)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        })
        finish()
    }

    private fun saveResponse() {
        result = Result.SAVING
        lifecycleScope.launch {
            result = try {
                confirm()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Result.FAILED
            }
        }
    }

    private suspend fun confirm(): Result {
        val prefs = getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
        val requiredFamily = intent.getStringExtra(FamilyHandoffNotificationAction.FAMILY)
            ?: return Result.WRONG_MEMBER
        val request = FamilyHandoffPushPolicy.requestAction(
            intent.getStringExtra(FamilyHandoffNotificationAction.KEY).orEmpty(),
            prefs.getString("device_member_id", null),
        ) ?: return Result.WRONG_MEMBER
        val family = prefs.getString("family_id", null)?.takeIf { it == requiredFamily } ?: return Result.WRONG_MEMBER
        val code = prefs.getString("family_code", null)?.takeIf { it.isNotBlank() } ?: return Result.WRONG_MEMBER
        val session = FamilySession(family, prefs.getString("family_name", "").orEmpty(), code)
        eventId = request.eventId
        val event = SupabaseSync.loadHandoffEvent(session, request.eventId) ?: return Result.STALE
        if (event.source.contains("privat", true) || event.source.contains("reminder", true) ||
            event.title.trimStart().startsWith("🔔") || isBirthdayEvent(event)
        ) return Result.STALE
        val previous = FamilyEventHandoffStore.load(session, event).firstOrNull { it.task == request.task }
            ?: return Result.STALE
        if (previous.assignee.equals(request.memberId, ignoreCase = true) &&
            previous.status(event) == HandoffStatus.ACCEPTED
        ) {
            FamilyHandoffUpdates.signal(session.id)
            runCatching { FamilyCalendarWidget.enqueueRefresh(this) }
            dismissNotification()
            return Result.ALREADY_SAVED
        }
        if (!request.matches(event, previous)) return Result.STALE
        val members = SupabaseSync.loadMembers(session)
        if (members.none { it.id.equals(request.memberId, ignoreCase = true) } ||
            prefs.getString("family_id", null) != session.id ||
            !request.memberId.equals(prefs.getString("device_member_id", null), ignoreCase = true)
        ) return Result.WRONG_MEMBER
        // The store PATCH is conditional on the precise version we just read.
        val changed = afterConfirmedHandoffWrite(
            write = { FamilyEventHandoffStore.save(session, event, request.task, previous, request.memberId, true) },
            onCommitted = { updated ->
                FamilyHandoffPushPolicy.plan(event, request.memberId, members.map { it.id }, previous, updated,
                    members.associate { it.id to it.name })
                    ?.let { FamilyHandoffPush.enqueue(session, it, prefs.getString("push_device_id", null)) }
                FamilyHandoffUpdates.signal(session.id)
                runCatching { FamilyCalendarWidget.enqueueRefresh(this) }
            },
        )
        if (!changed) return Result.FAILED
        dismissNotification()
        return Result.SAVED
    }

    private fun dismissNotification() {
        val id = intent.getIntExtra(FamilyHandoffNotificationAction.NOTIFICATION_ID, 0)
        if (id != 0) runCatching { NotificationManagerCompat.from(this).cancel(id) }
    }
}
