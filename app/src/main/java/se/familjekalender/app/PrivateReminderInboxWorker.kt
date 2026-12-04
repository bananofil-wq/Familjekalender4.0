package se.familjekalender.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/** Fetch encrypted recipient data without relying on any home screen widget. */
internal object PrivateReminderInboxRefresh {
    private const val WORK = "family-private-reminder-inbox"

    fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<PrivateReminderInboxWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }
}

class PrivateReminderInboxWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
        val id = prefs.getString("family_id", null) ?: return Result.success()
        val code = prefs.getString("family_code", null) ?: return Result.success()
        val member = prefs.getString("device_member_id", null)
        if (member.isNullOrBlank() || member == ALL_FAMILY_MEMBER_ID ||
            !prefs.getBoolean(identityConfirmationKey(id), false)
        ) return Result.success()

        val session = FamilySession(id, prefs.getString("family_name", null) ?: "Min familj", code)
        return try {
            PrivateReminderSync.refreshInbox(applicationContext, session)
            if (prefs.getString("family_id", null) == id &&
                prefs.getString("device_member_id", null) == member
            ) FamilyCalendarWidget.refreshFromCache(applicationContext)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: SupabaseHttpError) {
            if (failure.status in setOf(401, 403, 404)) Result.success() else retryBounded()
        } catch (_: Exception) {
            retryBounded()
        }
    }

    private fun retryBounded() = if (runAttemptCount >= 4) Result.failure() else Result.retry()
}
