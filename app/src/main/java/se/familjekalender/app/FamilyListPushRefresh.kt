package se.familjekalender.app

import android.content.Context
import com.onesignal.notifications.INotificationReceivedEvent
import com.onesignal.notifications.INotificationServiceExtension
import androidx.annotation.Keep
import org.json.JSONObject

/**
 * Receive family list changes even when the calendar Activity isn't open.
 *
 * OneSignal may start the app in the background for a notification. This callback
 * must stay short: WorkManager performs network requests outside the SDK callback.
 * We deliberately don't suppress or replace the user's normal notifications.
 */
@Keep
class FamilyListNotificationServiceExtension : INotificationServiceExtension {
    override fun onNotificationReceived(event: INotificationReceivedEvent) {
        FamilyListPushRefresh.onIncomingPush(event.context, event.notification.additionalData)
        FamilyHandoffNotificationAction.decorate(event)
    }
}

/**
 * Routing intentionally ignores untrusted notifications for other families,
 * unrelated notifications and calendar event popups. Recipient-only private
 * reminder pushes refresh the local encrypted inbox independently;
 * no push content is copied into widget cache.
 */
internal object FamilyListPushRefresh {
    private const val LAST_FAMILY_ID = "family_id"
    internal fun isPrivateReminderPush(dedupeKey: String?): Boolean =
        dedupeKey.orEmpty().startsWith("private-reminder:")

    private val listPrefixes = listOf(
        "shopping:", "todo:", "shopping-change:", "todo-change:",
    )

    internal fun shouldRefresh(
        activeFamilyId: String?,
        notificationFamilyId: String?,
        dedupeKey: String?,
        notificationType: String?,
    ): Boolean {
        if (activeFamilyId.isNullOrBlank() || notificationFamilyId != activeFamilyId) {
            return false
        }
        return notificationType == "family_list_changed" ||
            isPrivateReminderPush(dedupeKey) ||
            FamilyHandoffPushPolicy.eventId(dedupeKey.orEmpty()) != null ||
            listPrefixes.any { dedupeKey.orEmpty().startsWith(it) }
    }

    fun onIncomingPush(context: Context, payload: JSONObject?) {
        if (payload == null) return
        val appContext = context.applicationContext
        val id = appContext.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
            .getString(LAST_FAMILY_ID, null)
        if (!shouldRefresh(
                id, payload.optString("family_id"),
                payload.optString("dedupe_key"), payload.optString("type"),
            )
        ) return
        if (FamilyHandoffPushPolicy.eventId(payload.optString("dedupe_key")) != null && id != null) {
            FamilyHandoffUpdates.signal(id)
        }
        if (isPrivateReminderPush(payload.optString("dedupe_key"))) {
            PrivateReminderInboxRefresh.enqueue(appContext)
        } else {
            FamilyCalendarWidget.enqueueRefresh(appContext)
        }
    }
}
