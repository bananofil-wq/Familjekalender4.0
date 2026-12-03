package se.familjekalender.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import org.json.JSONArray

/** Re-render from local data at the next activity end or midnight. Android
 * can delay background work, so the existing periodic refresh is a fallback. */
internal object WidgetAgendaRefresh {
    private const val WORK = "family-widget-agenda-transition"

    fun schedule(context: Context, fromWorker: Boolean = false) {
        val app = context.applicationContext
        val ids = AppWidgetManager.getInstance(app).getAppWidgetIds(ComponentName(app, FamilyCalendarWidget::class.java))
        if (ids.isEmpty()) return
        val prefs = app.getSharedPreferences(FamilyCalendarWidget.WIDGET_PREFS, Context.MODE_PRIVATE)
        val now = ZonedDateTime.now()
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        val nextEvent: ZonedDateTime? = ids.asSequence().mapNotNull { id ->
            val rows = prefs.getString(FamilyCalendarWidget.cachedRowsPrefKey(id), null) ?: return@mapNotNull null
            runCatching {
                widgetAgendaPreview(now.toLocalDateTime(), readWidgetAgendaSlots(JSONArray(rows))).nextChange
                    ?.atZone(now.zone)
            }.getOrNull()
        }.minByOrNull { it.toInstant() }
        val next = if (nextEvent != null && nextEvent.isBefore(midnight)) nextEvent else midnight
        val delayMillis = Duration.between(now, next).toMillis().coerceAtLeast(1L)
        val request = OneTimeWorkRequestBuilder<WidgetAgendaRefreshWorker>()
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(
            WORK, if (fromWorker) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request,
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK)
    }
}

class WidgetAgendaRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        FamilyCalendarWidget.refreshFromCache(applicationContext)
        WidgetAgendaRefresh.schedule(applicationContext, fromWorker = true)
        return Result.success()
    }
}
