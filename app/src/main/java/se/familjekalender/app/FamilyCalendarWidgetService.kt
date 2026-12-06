package se.familjekalender.app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray

/**
 * Today's agenda only. Future days remain available inside the calendar app.
 * Uses the ordinary RemoteViewsService adapter so scrolling works on Pixel Launcher.
 */
class FamilyCalendarWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        return Factory(applicationContext, widgetId)
    }

    private class Factory(
        private val context: Context,
        private val widgetId: Int,
    ) : RemoteViewsFactory {

        private data class CachedEvent(
            val eventId: String,
            val date: String,
            val who: String,
            val activity: String,
            val time: String,
            val laundry: Boolean,
            val reminder: Boolean,
            val birthday: Boolean,
            val color: Int,
            val pickup: String = "",
            val packing: String = "",
        )

        private sealed interface Item {
            data class Header(val text: String) : Item

            data class Event(val event: CachedEvent) : Item

            data class Reminder(val event: CachedEvent) : Item

            data class ReminderPanel(val views: RemoteViews) : Item
        }

        private val items = mutableListOf<Item>()
        private var choice = WidgetThemeColors.ORIGINAL

        override fun onCreate() = Unit

        override fun onDestroy() {
            items.clear()
        }

        override fun onDataSetChanged() {
            items.clear()
            choice = WidgetThemeColors.savedChoice(context)
            val prefs = context.getSharedPreferences(FamilyCalendarWidget.WIDGET_PREFS, Context.MODE_PRIVATE)
            val appPrefs = context.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
            val family = appPrefs.getString("family_id", null)
            val familyCode = appPrefs.getString("family_code", null)
            val cached = prefs.getString(FamilyCalendarWidget.cachedRowsPrefKey(widgetId), "[]") ?: "[]"
            val savedFamily = prefs.getString(FamilyCalendarWidget.cachedFamilyPrefKey(widgetId), null)
            val now = java.time.LocalDateTime.now()
            val today = now.toLocalDate()
            val rows = if (family.isNullOrBlank() || family != savedFamily) JSONArray()
                else runCatching { JSONArray(cached) }.getOrElse { JSONArray() }
            val packing = if (family != null && family == savedFamily && !familyCode.isNullOrBlank() &&
                !appPrefs.getString("device_member_id", null).isNullOrBlank()
            ) FamilyOfflineCache.loadPackingPreviews(context, FamilySession(family, "", familyCode))
                else emptyMap()
            val agenda = widgetAgendaPreview(now, readWidgetAgendaSlots(rows))
            val showTomorrow = agenda.remainingToday.isEmpty() && (agenda.finishedToday || agenda.tomorrow.isNotEmpty())
            val day = if (showTomorrow) today.plusDays(1) else today
            val activities = if (showTomorrow) agenda.tomorrow.take(3) else agenda.remainingToday
            val count = if (showTomorrow) agenda.tomorrow.size else activities.size
            val countLabel = if (count == 1) "1 aktivitet" else "$count aktiviteter"
            val dayLabel = if (showTomorrow) "Imorgon" else "Idag"
            items += Item.Header("$dayLabel ${day.dayOfMonth}/${day.monthValue}  ·  $countLabel")

            activities.forEach { slot ->
                val row = rows.optJSONObject(slot.index) ?: return@forEach
                items += Item.Event(CachedEvent(
                    eventId = row.optString("eventId"),
                    date = slot.date.toString(),
                    who = row.optString("who"),
                    activity = row.optString("activity"),
                    time = row.optString("time"),
                    laundry = row.optBoolean("laundry", false),
                    reminder = false,
                    birthday = false,
                    color = row.optInt("color", 0xFF69B9F4.toInt()),
                    pickup = row.optString("pickup"),
                    packing = if (row.optBoolean("packingEligible")) packing[row.optString("eventId")].orEmpty() else "",
                ))
            }
            if (activities.isEmpty()) {
                items += Item.Event(CachedEvent(
                    eventId = "", date = day.toString(), who = "",
                    activity = if (showTomorrow) "Inget planerat imorgon" else "Inga aktiviteter idag",
                    time = "", laundry = false, reminder = false, birthday = false, color = 0xFF758595.toInt(),
                ))
            }
            if (choice == WidgetThemeColors.SALVIA) {
                FamilyCalendarWidget.salviaReminderPanel(context, widgetId, today, rows)?.let {
                    items += Item.ReminderPanel(it)
                }
            }
        }

        override fun getCount(): Int = items.size

        override fun getViewAt(position: Int): RemoteViews {
            if (position !in items.indices) {
                return RemoteViews(context.packageName, R.layout.widget_event_item)
            }
            val premium = WidgetThemeColors.premiumLook(choice) != null
            val salvia = choice == WidgetThemeColors.SALVIA
            val satin = choice == WidgetThemeColors.SATIN
            val loppan = choice == WidgetThemeColors.LOPPAN
            return when (val item = items[position]) {
                is Item.Header ->
                    RemoteViews(context.packageName, when {
                        salvia -> R.layout.widget_salvia_agenda_header
                        loppan -> R.layout.widget_loppan_header
                        satin -> R.layout.widget_satin_header
                        premium -> R.layout.widget_event_header_premium
                        else -> R.layout.widget_event_header
                    }).apply {
                        setTextViewText(R.id.widget_list_header, item.text)
                        // Header navigates to the calendar; it is never decorative.
                        setOnClickFillInIntent(R.id.widget_list_header_root, Intent().apply {
                            putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
                        })
                        if (!salvia) WidgetThemeColors.applyHeader(context, this)
                    }

                is Item.Event ->
                    RemoteViews(context.packageName, when {
                        salvia -> R.layout.widget_salvia_event
                        loppan -> R.layout.widget_loppan_event
                        satin -> R.layout.widget_satin_event
                        premium -> R.layout.widget_event_item_premium
                        else -> R.layout.widget_event_item
                    }).apply {
                        val event = item.event
                        // The launcher requires item-specific fill-in intents on
                        // collection views. Without this, row tap targets are inert.
                        setOnClickFillInIntent(R.id.widget_item_root, Intent().apply {
                            putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
                            if (event.eventId.isNotBlank()) {
                                putExtra(MainActivity.EXTRA_OPEN_EVENT_ID, event.eventId)
                            }
                        })
                        setTextViewText(R.id.widget_item_who, event.who)
                        val isLaundry = event.laundry ||
                            event.activity.trimStart().startsWith("tvätt", ignoreCase = true)
                        val baseTitle = if (isLaundry) event.activity
                            .replace(Regex("^(\\s*🧺\\s*)+"), "").trimStart() else event.activity
                        val displayTitle: CharSequence = if (event.pickup.isBlank()) baseTitle else
                            android.text.SpannableString("$baseTitle (${event.pickup})").apply {
                                setSpan(android.text.style.RelativeSizeSpan(.82f), baseTitle.length, length,
                                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            }
                        setTextViewText(R.id.widget_item_activity, displayTitle)
                        setViewVisibility(
                            R.id.widget_item_laundry_icon,
                            if (isLaundry) View.VISIBLE else View.GONE,
                        )
                        setTextViewText(R.id.widget_item_time, event.time)
                        val liveStatus = if (event.date == LocalDate.now().toString() && WidgetFeatureSettings.enabled(
                                context, WidgetFeatureSettings.LIVE_STATUS
                            )) widgetLiveStatus(event.time, LocalTime.now()) else ""
                        val detail = listOf(event.packing, liveStatus).filter(String::isNotBlank).joinToString(" · ")
                        setTextViewText(R.id.widget_item_live_status, detail)
                        setViewVisibility(
                            R.id.widget_item_live_status,
                            if (detail.isBlank()) View.GONE else View.VISIBLE,
                        )
                        setViewVisibility(
                            R.id.widget_item_time,
                            if (event.time.isBlank()) View.GONE else View.VISIBLE,
                        )
                        if (salvia) {
                            setInt(R.id.widget_item_root, "setBackgroundResource",
                                if (position % 2 == 0) R.drawable.widget_salvia_event_lavender
                                else R.drawable.widget_salvia_event_peach)
                        } else WidgetThemeColors.applyEvent(context, this)
                        setInt(R.id.widget_item_accent, "setColorFilter", event.color)
                    }

                is Item.ReminderPanel -> item.views

                is Item.Reminder ->
                    RemoteViews(context.packageName, R.layout.widget_reminder_item).apply {
                        val event = item.event
                        setOnClickFillInIntent(R.id.widget_reminder_root, Intent().apply {
                            putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
                            if (event.eventId.isNotBlank()) {
                                putExtra(MainActivity.EXTRA_OPEN_EVENT_ID, event.eventId)
                            }
                        })
                        val clean = event.activity.trimStart()
                            .removePrefix("🔔").trimStart()
                        val who = event.who.takeIf { it.isNotBlank() && it != "Alla" }
                        setTextViewText(
                            R.id.widget_reminder_activity,
                            if (who == null) clean else "$who · $clean",
                        )
                        setTextViewText(R.id.widget_reminder_time, event.time)
                        setViewVisibility(
                            R.id.widget_reminder_time,
                            if (event.time.isBlank()) View.GONE else View.VISIBLE,
                        )
                    }
            }
        }

        override fun getLoadingView(): RemoteViews? = null

        override fun getViewTypeCount(): Int = 4

        override fun getItemId(position: Int): Long =
            when (val item = items[position]) {
                is Item.Header -> ("today:" + item.text).hashCode().toLong()
                is Item.Event -> {
                    val event = item.event
                    ("event:" + event.who + ":" + event.activity + ":" +
                        event.time + ":" + position).hashCode().toLong()
                }
                is Item.ReminderPanel -> Long.MIN_VALUE
                is Item.Reminder -> {
                    val event = item.event
                    ("reminder:" + event.who + ":" + event.activity + ":" +
                        event.time + ":" + position).hashCode().toLong()
                }
            }

        override fun hasStableIds(): Boolean = true
    }
}
