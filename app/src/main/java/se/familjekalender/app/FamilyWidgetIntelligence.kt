package se.familjekalender.app

import android.content.Context
import org.json.JSONArray
import java.time.LocalDate
import java.util.Locale

internal object FamilyWidgetIntelligence {
    private fun prefs(context: Context) = context.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
    private fun key(context: Context): String? {
        val p = prefs(context)
        val family = p.getString("family_id", null)?.takeIf { it.isNotBlank() } ?: return null
        val member = p.getString("device_member_id", null)?.takeIf { it.isNotBlank() } ?: return null
        if (p.getString("ui_layout_mode", "") == "HUGO_CHILD") return null
        return "family_ai_widget_${family}_${member}"
    }
    fun available(context: Context) = key(context) != null
    fun enabled(context: Context) = key(context)?.let { prefs(context).getBoolean(it, false) } ?: false
    fun setEnabled(context: Context, enabled: Boolean) {
        val prefKey = key(context) ?: return
        prefs(context).edit().putBoolean(prefKey, enabled).apply()
        FamilyCalendarWidget.refreshFromCache(context)
    }

    internal fun hint(todayCount: Int, tomorrowTitles: List<String>): String? {
        val titles = tomorrowTitles.map { it.lowercase(Locale("sv", "SE")) }
        return when {
            titles.any { "simning" in it || "simskola" in it } -> "AI · Packa badkläder inför imorgon"
            titles.any { "innebandy" in it || "handboll" in it || "fotboll" in it || "träning" in it } -> "AI · Förbered träningsväskan"
            titles.any { "utflykt" in it } -> "AI · Kontrollera utflyktens packning"
            tomorrowTitles.size >= 3 -> "AI · Planera inför en intensiv morgondag"
            todayCount >= 3 -> "AI · Många aktiviteter idag"
            else -> null
        }
    }

    fun cachedHint(context: Context, widgetId: Int, today: LocalDate): String? {
        if (!enabled(context)) return null
        val family = prefs(context).getString("family_id", null) ?: return null
        val cache = context.getSharedPreferences(FamilyCalendarWidget.WIDGET_PREFS, Context.MODE_PRIVATE)
        if (cache.getString(FamilyCalendarWidget.cachedFamilyPrefKey(widgetId), null) != family) return null
        val raw = cache.getString(FamilyCalendarWidget.cachedRowsPrefKey(widgetId), null) ?: return null
        val rows = runCatching { JSONArray(raw) }.getOrNull() ?: return null
        val tomorrow = today.plusDays(1).toString()
        var count = 0
        val titles = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        repeat(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: return@repeat
            if (row.optBoolean("reminder", false) || row.optBoolean("birthday", false) ||
                row.optBoolean("persistent", false)) return@repeat
            val id = row.optString("eventId").takeIf { it.isNotBlank() } ?: return@repeat
            if (!seen.add(id)) return@repeat
            when (row.optString("date")) {
                today.toString() -> count++
                tomorrow -> titles.add(row.optString("activity"))
            }
        }
        // Only generic preparation advice, never names, event titles or private inbox text.
        return hint(count, titles)
    }
}
