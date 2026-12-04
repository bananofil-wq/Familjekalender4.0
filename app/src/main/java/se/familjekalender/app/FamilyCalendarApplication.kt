package se.familjekalender.app

import android.app.Application
import android.content.SharedPreferences
import com.onesignal.OneSignal
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class FamilyCalendarApplication : Application() {
    private lateinit var prefs: SharedPreferences
    private val appScope = CoroutineScope(Dispatchers.IO)
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "family_id" || key == "device_member_id") attachPushIdentity()
    }

    override fun onCreate() {
        super.onCreate()
        WidgetCalendarLocalUpdates.initialize(this)
        OfflineMutationQueue.initialize(this)
        FamilyNotificationChannels.ensureCreated(this)
        FamilyEventPopup.initialize(this)
        OneSignal.initWithContext(this, "220bbe78-fd9a-4e5a-8d57-b84399821f7c")
        OneSignal.Notifications.addForegroundLifecycleListener(FamilyEventPopup.foregroundListener)
        OneSignal.Notifications.addClickListener(FamilyEventPopup.clickListener)

        prefs = getSharedPreferences("family_calendar", 0)
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        attachPushIdentity()
        HealthConnectSyncScheduler.schedule(this)
    }

    private fun attachPushIdentity() {
        val familyId = prefs.getString("family_id", null) ?: return
        var deviceId = prefs.getString("push_device_id", null)
        if (deviceId.isNullOrBlank()) {
            deviceId = UUID.randomUUID().toString()
            prefs.edit().putString("push_device_id", deviceId).apply()
        }

        OneSignal.login(deviceId)
        val memberId = prefs.getString("device_member_id", null)
        appScope.launch {
            repeat(4) { attempt ->
                if (attempt > 0) delay(1500L * attempt)
                val tags =
                    mutableMapOf(
                        "family_id" to familyId,
                        "device_id" to deviceId,
                        "platform" to "android",
                        "family_push_channel_v1" to "1",
                    )
                if (!memberId.isNullOrBlank()) {
                    tags["member_id"] = memberId
                }
                OneSignal.User.addTags(tags)
            }
        }
    }
}
