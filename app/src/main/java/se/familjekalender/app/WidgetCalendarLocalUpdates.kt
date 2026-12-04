package se.familjekalender.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import org.json.JSONArray
import org.json.JSONObject

/** Render a committed save (or a durably queued new activity) without waiting for WorkManager. */
internal object WidgetCalendarLocalUpdates {
    private var app: Context? = null
    private var revision = 0L

    fun initialize(context: Context) {
        app = context.applicationContext
    }

    @Synchronized
    fun currentRevision(): Long = revision

    @Synchronized
    fun isCurrentRevision(beforeFetch: Long): Boolean = revision == beforeFetch

    fun isCurrentFamily(context: Context, session: FamilySession): Boolean {
        val prefs = context.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
        return prefs.getString("family_id", null) == session.id &&
            prefs.getString("family_code", null) == session.code
    }

    @Synchronized
    fun publish(session: FamilySession, saved: SyncEvent) {
        val context = app ?: return
        if (!isCurrentFamily(context, session)) return
        val ids = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, FamilyCalendarWidget::class.java))
        if (ids.isEmpty()) return
        val prefs = context.getSharedPreferences(FamilyCalendarWidget.WIDGET_PREFS, Context.MODE_PRIVATE)
        val week = LocalDate.now(ZoneId.of("Europe/Stockholm"))
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val belongsInCache = widgetEventInCacheWindow(saved, week.minusDays(1), week.plusDays(13)) &&
            !saved.source.contains("privat", ignoreCase = true)
        val members = if (belongsInCache)
            FamilyOfflineCache.loadMembers(context, session).orEmpty().associateBy { it.id }
        else emptyMap()

        // In-flight older reads must not replace the row just saved.
        revision++
        val edit = prefs.edit()
        var changed = false
        ids.forEach { id ->
            val rowsKey = FamilyCalendarWidget.cachedRowsPrefKey(id)
            val familyKey = FamilyCalendarWidget.cachedFamilyPrefKey(id)
            val storedFamily = prefs.getString(familyKey, null)
            val previous = if (storedFamily == session.id) {
                runCatching { JSONArray(prefs.getString(rowsKey, "[]") ?: "[]") }.getOrElse { JSONArray() }
            } else JSONArray()
            val oldRows = (0 until previous.length()).mapNotNull(previous::optJSONObject)
            val old = oldRows.firstOrNull { it.optString("eventId") == saved.id }
            if (old == null && !belongsInCache) return@forEach
            val row = if (belongsInCache) {
                val previousPickup = old?.let {
                    val slot = it.optString("slot")
                    val pickup = it.optString("pickup")
                    val assignee = it.optString("pickupAssignee")
                    if (slot.isBlank() || pickup.isBlank() || assignee.isBlank()) emptyMap()
                    else mapOf(saved.id to WidgetPickup(slot, pickup, assignee))
                }.orEmpty()
                JSONArray().apply {
                    // Carry an accepted pickup only when the time/member slot
                    // is still identical. Changing a time must not show a stale label.
                    appendWidgetEvents(listOf(saved), saved.date, members, emptyMap(), emptyMap(),
                        previousPickup, handoffsFailed = true, membersFailed = false)
                }.getJSONObject(0).apply {
                    val member = optString("memberKey")
                    if (old != null && member !in members && old.optString("memberKey") == member) {
                        put("who", old.optString("who", optString("who")))
                        put("color", old.optInt("color", optInt("color")))
                    }
                }
            } else null
            val next = JSONArray()
            widgetRowsAfterSave(oldRows, saved.id, row) { it.optString("eventId") }.forEach { next.put(it) }
            val serialized = next.toString()
            if (storedFamily == session.id && serialized == previous.toString()) return@forEach
            if (storedFamily != session.id) edit.remove(FamilyCalendarWidget.cachedSummaryPrefKey(id))
            // Some launchers keep a bound ListView's old row content even after
            // notifyAppWidgetViewDataChanged(). A local save gets a fresh adapter.
            val revisionKey = FamilyCalendarWidget.localDataRevisionPrefKey(id)
            edit.putString(familyKey, session.id).putString(rowsKey, serialized)
                .putLong(revisionKey, prefs.getLong(revisionKey, 0L) + 1L)
            changed = true
        }
        if (!changed || !isCurrentFamily(context, session)) return
        edit.apply()
        FamilyCalendarWidget.refreshFromCache(context)
        WidgetAgendaRefresh.schedule(context)
    }
}

/** Replace the existing row by stable ID, or remove it if the saved date moved outside the widget. */
internal fun <Row> widgetRowsAfterSave(
    rows: List<Row>, savedId: String, replacement: Row?, id: (Row) -> String,
): List<Row> = buildList {
    var matched = false
    for (row in rows) {
        if (id(row) == savedId) {
            if (!matched && replacement != null) add(replacement)
            matched = true
        } else add(row)
    }
    if (!matched && replacement != null) add(replacement)
}
