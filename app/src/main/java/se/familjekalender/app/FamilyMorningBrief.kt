package se.familjekalender.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/** Opt-in, device-local morning nudge. No private inbox or remote AI service. */
internal object FamilyMorningBrief {
    private const val WORK = "family_ai_morning_brief"
    private const val CHANNEL = "family_ai_morning"
    private const val NOTIFICATION_ID = 78104
    private fun prefs(context: Context) = context.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
    private fun key(context: Context): String? {
        val p = prefs(context)
        val family = p.getString("family_id", null)?.takeIf { it.isNotBlank() } ?: return null
        val member = p.getString("device_member_id", null)?.takeIf { it.isNotBlank() } ?: return null
        return "family_ai_morning_${family}_${member}"
    }
    fun enabled(context: Context) = key(context)?.let { prefs(context).getBoolean(it, false) } ?: false
    fun available(context: Context) = key(context) != null
    fun notificationsAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }
    fun setEnabled(context: Context, enabled: Boolean) {
        val prefKey = key(context) ?: return
        prefs(context).edit().putBoolean(prefKey, enabled).apply()
        val manager = WorkManager.getInstance(context)
        if (enabled) {
            val request = PeriodicWorkRequestBuilder<FamilyMorningBriefWorker>(1, TimeUnit.HOURS).build()
            manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            manager.cancelUniqueWork(WORK)
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
    }
    internal fun deliver(context: Context, date: LocalDate = LocalDate.now(), time: LocalTime = LocalTime.now()) {
        val p = prefs(context)
        val prefKey = key(context) ?: return
        if (!p.getBoolean(prefKey, false) || p.getString("ui_layout_mode", "") == "HUGO_CHILD") return
        if (time.hour !in 7..10 || p.getString("${prefKey}_last", "") == date.toString()) return
        if (!notificationsAllowed(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Familje-AI · morgonrapport", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_TAB, 4)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(context, NOTIFICATION_ID, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // Keep calendar contents and family identities out of notifications and lock screens.
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("God morgon från Familje-AI")
            .setContentText("Öppna Familje-AI under Inställningar för dagens personliga rapport.")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        if (key(context) != prefKey || !enabled(context)) return
        manager.notify(NOTIFICATION_ID, notification)
        p.edit().putString("${prefKey}_last", date.toString()).apply()
    }
}

class FamilyMorningBriefWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        return try {
            FamilyMorningBrief.deliver(applicationContext)
            Result.success()
        } catch (_: SecurityException) {
            Result.success()
        }
    }
}
