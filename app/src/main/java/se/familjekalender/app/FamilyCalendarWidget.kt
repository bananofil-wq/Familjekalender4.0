package se.familjekalender.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import android.view.View
import org.json.JSONArray
import androidx.compose.ui.graphics.toArgb
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Android launcher caches RemoteViewsService adapters by Intent identity.
 * Extras alone do not count; theme and revision must be in Intent.data to
 * ensure activity rows are re-rendered after switching widget appearance.
 */
internal fun widgetListIdentity(appWidgetId: Int, choice: String, revision: Int): String =
    "familjekalender://widget/list/$appWidgetId?theme=$choice&revision=$revision"

class FamilyCalendarWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { appWidgetId ->
            val views = baseViews(context, appWidgetId)
            manager.updateAppWidget(appWidgetId, views)
            manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_event_list)
        }
        schedulePeriodicRefresh(context)
        WidgetAgendaRefresh.schedule(context)
        enqueueRefresh(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, appWidgetId: Int, newOptions: android.os.Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, manager, appWidgetId, newOptions)
        if (WidgetThemeColors.savedChoice(context) == WidgetThemeColors.LOPPAN) {
            manager.updateAppWidget(appWidgetId, baseViews(context, appWidgetId, newOptions))
            manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_event_list)
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        schedulePeriodicRefresh(context)
        enqueueRefresh(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
        WidgetAgendaRefresh.cancel(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                // New local day / timezone: expire yesterday's reminders
                // immediately from the widget, without waiting for network sync.
                // Events remain in storage and in the calendar history.
                refreshAllWidgetsFromCache(context)
                WidgetAgendaRefresh.schedule(context)
            }

            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                refreshAllWidgetsFromCache(context)
                schedulePeriodicRefresh(context)
                WidgetAgendaRefresh.schedule(context)
                enqueueRefresh(context)
            }

            ACTION_REFRESH -> {
                showUpdating(context)
                enqueueRefresh(context)
            }

            ACTION_ITEM -> {
                val appWidgetId =
                    intent.getIntExtra(
                        EXTRA_WIDGET_ID,
                        AppWidgetManager.INVALID_APPWIDGET_ID,
                    )
                val groupKey = intent.getStringExtra(EXTRA_GROUP_KEY)
                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID && !groupKey.isNullOrBlank()) {
                    when (intent.getStringExtra(EXTRA_ITEM_ACTION)) {
                        ITEM_ACTION_TOGGLE -> toggleGroup(context, appWidgetId, groupKey)
                        ITEM_ACTION_TOGGLE_DAY -> toggleDay(context, appWidgetId, groupKey)
                    }
                }
            }

            // Behålls för redan utplacerade widgetar som kan ha ett äldre PendingIntent cacheat.
            ACTION_TOGGLE_GROUP -> {
                val appWidgetId =
                    intent.getIntExtra(
                        EXTRA_WIDGET_ID,
                        AppWidgetManager.INVALID_APPWIDGET_ID,
                    )
                val groupKey = intent.getStringExtra(EXTRA_GROUP_KEY)
                if (
                    appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
                    !groupKey.isNullOrBlank()
                ) {
                    toggleGroup(context, appWidgetId, groupKey)
                }
            }
        }
    }

    companion object {
        private const val ACTION_REFRESH = "se.familjekalender.app.WIDGET_REFRESH"
        private const val ACTION_TOGGLE_GROUP = "se.familjekalender.app.WIDGET_TOGGLE_GROUP"
        internal const val ACTION_ITEM = "se.familjekalender.app.WIDGET_ITEM"
        internal const val EXTRA_WIDGET_ID = "widget_id"
        internal const val EXTRA_GROUP_KEY = "group_key"
        internal const val EXTRA_ITEM_ACTION = "item_action"
        internal const val ITEM_ACTION_TOGGLE = "toggle"
        internal const val ITEM_ACTION_TOGGLE_DAY = "toggle_day"
        internal const val WIDGET_PREFS = "family_calendar_widget"
        private const val IMMEDIATE_WORK_NAME = "family_calendar_widget_refresh"
        private const val PERIODIC_WORK_NAME = "family_calendar_widget_periodic_refresh"

        internal fun expandedGroupPrefKey(appWidgetId: Int) = "expanded_group_$appWidgetId"

        internal fun expandedDayPrefKey(appWidgetId: Int) = "expanded_day_$appWidgetId"

        internal fun expandedDayUpdatedOnPrefKey(appWidgetId: Int) = "expanded_day_updated_on_$appWidgetId"

        internal fun collapsedTodayPrefKey(appWidgetId: Int) = "collapsed_today_$appWidgetId"

        internal fun cachedSummaryPrefKey(appWidgetId: Int) = "cached_summary_$appWidgetId"

        internal fun cachedRowsPrefKey(appWidgetId: Int) = "cached_rows_$appWidgetId"

        internal fun cachedFamilyPrefKey(appWidgetId: Int) = "cached_family_$appWidgetId"

        /**
         * Publish the same validated list count shown by the app immediately,
         * without waiting for the periodic widget worker.
         * An empty successful list intentionally writes 0 (not the old cached count).
         */
        fun publishTodoSnapshot(
            context: Context, session: FamilySession, items: List<SyncTodoItem>,
        ) {
            publishCounter(context, session, "todo", widgetTodoLabel(widgetOpenTodoCount(items)))
        }

        fun publishShoppingSnapshot(
            context: Context, session: FamilySession, items: List<SyncShoppingItem>,
        ) {
            publishCounter(context, session, "shopping",
                widgetShoppingLabel(widgetOpenShoppingCount(items)))
        }

        private fun publishCounter(
            context: Context, session: FamilySession, key: String, label: String,
        ) {
            val appFamilyId = context.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
                .getString("family_id", null)
            if (appFamilyId != session.id) return

            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, FamilyCalendarWidget::class.java)
            val prefs = context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            val viewId = if (key == "todo") R.id.widget_todo else R.id.widget_shopping
            manager.getAppWidgetIds(component).forEach { widgetId ->
                val cacheFamilyId = prefs.getString(cachedFamilyPrefKey(widgetId), null)
                if (cacheFamilyId != null && cacheFamilyId != session.id) return@forEach

                val old = prefs.getString(cachedSummaryPrefKey(widgetId), null)
                val values = old?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                    ?: org.json.JSONObject()
                if (values.optString(key) == label) return@forEach
                values.put(key, label)
                prefs.edit().putString(cachedSummaryPrefKey(widgetId), values.toString()).apply()
                // A partial RemoteViews update MUST use the layout currently
                // installed for that widget. Publishing counters with the old
                // classic layout against a premium widget could invalidate
                // touch targets and leave the selected skin visually stale.
                val theme = WidgetThemeColors.savedChoice(context)
                val views = RemoteViews(context.packageName, layoutFor(theme))
                views.setTextViewText(viewId, shortcutLabel(theme, label))
                manager.partiallyUpdateAppWidget(widgetId, views)
            }
        }


        private fun networkConstraints() =
            Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun enqueueRefresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, FamilyCalendarWidget::class.java)
            if (manager.getAppWidgetIds(component).isEmpty()) return
            val request =
                OneTimeWorkRequestBuilder<FamilyCalendarWidgetWorker>()
                    .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(
                    IMMEDIATE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
        }

        fun schedulePeriodicRefresh(context: Context) {
            val request =
                PeriodicWorkRequestBuilder<FamilyCalendarWidgetWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(networkConstraints())
                    .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
        }

        private fun layoutFor(theme: String): Int = when {
            theme == WidgetThemeColors.LOPPAN -> R.layout.widget_family_calendar_loppan
            theme == WidgetThemeColors.SALVIA -> R.layout.widget_family_calendar_salvia
            WidgetThemeColors.premiumLook(theme) != null -> R.layout.widget_family_calendar_premium
            else -> R.layout.widget_family_calendar
        }

        private fun shortcutLabel(theme: String, label: String): String =
            if (theme == WidgetThemeColors.SALVIA || WidgetThemeColors.premiumLook(theme) != null)
                widgetPremiumShortcutLabel(label) else label

        fun baseViews(context: Context, appWidgetId: Int, reportedOptions: android.os.Bundle? = null): RemoteViews {
            val theme = WidgetThemeColors.savedChoice(context)
            val salvia = theme == WidgetThemeColors.SALVIA
            val views = RemoteViews(context.packageName, layoutFor(theme))
            val prefs = context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            val activeFamily = context.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
                .getString("family_id", null)
            val cachedFamily = prefs.getString(cachedFamilyPrefKey(appWidgetId), null)
            val summary = prefs.getString(cachedSummaryPrefKey(appWidgetId), null)
                ?.takeIf { !activeFamily.isNullOrBlank() && activeFamily == cachedFamily }
            val values = summary?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
            val today = LocalDate.now()
            val savedDate = values?.optString("date").orEmpty()
            val summaryStatus = if (savedDate.isEmpty() || savedDate == today.toString())
                values?.optString("status") else null
            val agenda = prefs.getString(cachedRowsPrefKey(appWidgetId), null)
                ?.takeIf { !activeFamily.isNullOrBlank() && activeFamily == cachedFamily }
                ?.let { json ->
                    runCatching {
                        widgetAgendaPreview(java.time.LocalDateTime.now(), readWidgetAgendaSlots(JSONArray(json)))
                    }.getOrNull()
                }
            val count = agenda?.remainingToday?.size
                ?: Regex("""(\d+)\s+aktiviteter?""")
                    .find(summaryStatus.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            val statusText = when {
                agenda?.finishedToday == true -> "Klart för idag"
                count == 1 -> "1 aktivitet kvar idag"
                count != null && count > 0 -> "$count aktiviteter kvar idag"
                count == 0 -> "Inga aktiviteter idag"
                else -> "Uppdaterar…"
            }
            val weekPrefix = if (WidgetFeatureSettings.enabled(
                    context, WidgetFeatureSettings.WEEK_NUMBER
                )) "Vecka ${today.get(WeekFields.ISO.weekOfWeekBasedYear())} · " else ""
            views.setTextViewText(R.id.widget_status, weekPrefix + statusText)
            // Sync diagnostics belong in app settings; not in the widget's title.
            views.setViewVisibility(R.id.widget_warning, View.GONE)
            val todoLabel = values?.optString("todo") ?: "✓  To-Do    ›"
            val shoppingLabel = values?.optString("shopping") ?: "🛒  Inköp    ›"
            views.setTextViewText(R.id.widget_todo,
                shortcutLabel(theme, todoLabel))
            views.setTextViewText(R.id.widget_shopping,
                shortcutLabel(theme, shoppingLabel))
            val dateText =
                today
                    .format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale("sv", "SE")))
                    .replaceFirstChar { it.uppercase() }

            views.setTextViewText(
                R.id.widget_badge_day,
                today.dayOfWeek
                    .getDisplayName(java.time.format.TextStyle.SHORT, Locale("sv", "SE"))
                    .uppercase(Locale("sv", "SE")).let { if (theme == WidgetThemeColors.LOPPAN) it.trimEnd('.') else it },
            )
            views.setTextViewText(R.id.widget_badge_number, today.dayOfMonth.toString())
            views.setTextViewText(R.id.widget_date, dateText)

            // Använd den etablerade RemoteViewsService-vägen på alla Android-versioner.
            // Då får Pixel Launcher en vanlig scrollbar ListView utan den inline-adapter
            // som tidigare gjorde hela widgeten oläsbar.
            val serviceIntent =
                Intent(context, FamilyCalendarWidgetService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    val identity = widgetListIdentity(
                        appWidgetId, theme, WidgetThemeColors.revision(context),
                    )
                    // Invalidate any host-side cached rows from the older click binding.
                    data = Uri.parse(if (salvia) "$identity&tapRoute=2" else identity)
                }
            views.setRemoteAdapter(R.id.widget_event_list, serviceIntent)

            // Deliver the widget click directly to a visible Activity rather than
            // routing it through the old no-display activity.
            val templateIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                val route = if (salvia) "salvia" else "event"
                data = Uri.parse("familjekalender://widget/$route/$appWidgetId")
                putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (salvia || theme == WidgetThemeColors.SATIN || theme == WidgetThemeColors.LOPPAN) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val templatePending =
                PendingIntent.getActivity(
                    context,
                    40_000 + appWidgetId,
                    templateIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
            views.setPendingIntentTemplate(R.id.widget_event_list, templatePending)

            bindActions(context, views, appWidgetId)
            var loppanFooterRows = 0
            if (!salvia) showWeeklyReminders(context, appWidgetId, views, today,
                runCatching { JSONArray(prefs.getString(cachedRowsPrefKey(appWidgetId), "[]") ?: "[]") }
                    .getOrElse { JSONArray() },
                onPinnedRowCount = { loppanFooterRows = it })
            val aiHint = FamilyWidgetIntelligence.cachedHint(context, appWidgetId, today)
            views.setTextViewText(R.id.widget_ai_insight, aiHint.orEmpty())
            views.setViewVisibility(R.id.widget_ai_insight, if (aiHint == null) View.GONE else View.VISIBLE)
            if (!salvia) WidgetThemeColors.apply(context, views)
            views.setViewVisibility(
                if (salvia) R.id.widget_salvia_quick_add_group else R.id.widget_quick_add,
                if (WidgetFeatureSettings.enabled(context, WidgetFeatureSettings.QUICK_ADD))
                    View.VISIBLE else View.GONE,
            )
            if (theme == WidgetThemeColors.LOPPAN) {
                val options = reportedOptions ?: AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)
                val landscape = context.resources.configuration.orientation ==
                    android.content.res.Configuration.ORIENTATION_LANDSCAPE
                val legacyHeight = options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                    else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                    .takeIf { it > 0 } ?: options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                val legacyWidth = options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH
                    else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                    .takeIf { it > 0 } ?: options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    @Suppress("DEPRECATION")
                    val sizes = options.getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                        .orEmpty().filter {
                            it.width.isFinite() && it.height.isFinite() &&
                                it.width in 1f..1600f && it.height in 1f..1600f
                        }.distinct().take(16)
                    val fallback = resolveLoppanSlot(legacyWidth, legacyHeight, landscape, emptyList())
                    val hasRoomForPortrait = if (sizes.isEmpty()) loppanPortraitFits(fallback.heightDp) else
                        sizes.any { loppanPortraitFits(kotlin.math.ceil(it.height).toInt()) }
                    val portrait = if (hasRoomForPortrait) LoppanWidgetPhoto.load(context) else null
                    val visible = agenda?.let { preview ->
                        if (preview.remainingToday.isNotEmpty()) preview.remainingToday
                        else preview.tomorrow.take(3)
                    }.orEmpty()
                    val rangedRows = visible.take(3).count { slot ->
                        slot.time.contains('–') || slot.time.contains('-')
                    }
                    fun bindSize(target: RemoteViews, width: Int, height: Int): RemoteViews {
                        val dimensions = loppanWidgetDimensions(
                            width, height, visible.size, loppanFooterRows, aiHint != null,
                            portrait != null && loppanPortraitFits(height), rangedRows,
                        )
                        // Fill the same launcher bounds as Nuvarande. The agenda takes
                        // leftover space; only the photo needs a capped height.
                        target.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_loppan_shell)
                        target.setViewLayoutHeight(R.id.widget_loppan_portrait_panel,
                            dimensions.portraitDp.toFloat(), android.util.TypedValue.COMPLEX_UNIT_DIP)
                        target.setViewVisibility(R.id.widget_premium_art, View.GONE)
                        val showPortrait = portrait != null && dimensions.portraitDp > 0
                        target.setViewVisibility(R.id.widget_loppan_portrait_panel,
                            if (showPortrait) View.VISIBLE else View.GONE)
                        if (showPortrait) target.setImageViewBitmap(R.id.widget_loppan_portrait, portrait)
                        return target
                    }
                    // Let the host select the view that fits its *current* widget size.
                    // An orientation guess made by the provider can go stale during resize.
                    if (sizes.isNotEmpty()) {
                        val alternatives = sizes.associateWith {
                            bindSize(RemoteViews(views), kotlin.math.ceil(it.width).toInt(),
                                kotlin.math.ceil(it.height).toInt())
                        }
                        return RemoteViews(alternatives)
                    }
                    return bindSize(views, fallback.widthDp, fallback.heightDp)
                }
                val portrait = if (loppanPortraitFits(legacyHeight)) LoppanWidgetPhoto.load(context) else null
                views.setViewVisibility(
                    R.id.widget_loppan_portrait_panel, if (portrait == null) View.GONE else View.VISIBLE,
                )
                if (portrait != null) views.setImageViewBitmap(R.id.widget_loppan_portrait, portrait)
            }
            return views
        }

        /**
         * Keep a compact week preview pinned below the scrollable daily agenda.
         * Uses the existing (family-scoped) widget cache: no second network request
         * and the content remains available during temporary sync failures.
         */
        internal fun salviaReminderPanel(
            context: Context, appWidgetId: Int, today: LocalDate, rows: JSONArray,
        ): RemoteViews? {
            val views = RemoteViews(context.packageName, R.layout.widget_salvia_reminder_panel)
            return views.takeIf {
                showWeeklyReminders(context, appWidgetId, views, today, rows, inCollection = true)
            }
        }

        private fun loppanReminderLabel(today: LocalDate, reminder: WidgetWeeklyReminder): CharSequence {
            val label = weeklyReminderLabel(reminder)
            val split = label.indexOf(" · ")
            if (split < 0) return label
            val date = label.substring(0, split)
            val day = if (reminder.date == today) "Idag" + date.substringAfter(' ', "").let {
                if (it.isEmpty()) "" else " $it"
            } else date
            return android.text.SpannableString("$day    ${label.substring(split + 3)}").apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, day.length, 0)
                setSpan(android.text.style.ForegroundColorSpan(0xffefca93.toInt()), 0, day.length, 0)
            }
        }

        private fun showWeeklyReminders(
            context: Context,
            appWidgetId: Int,
            views: RemoteViews,
            today: LocalDate,
            json: JSONArray,
            inCollection: Boolean = false,
            onPinnedRowCount: (Int) -> Unit = {},
        ): Boolean {
            // Collection actions must use the parent ListView's PendingIntent
            // template, while pinned legacy panels use standalone PendingIntents.
            fun bindReminder(
                viewId: Int, offset: Int, eventId: String? = null, privateInbox: Boolean = false,
            ) {
                if (inCollection) {
                    views.setOnClickFillInIntent(viewId, Intent().apply {
                        putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
                        if (eventId != null) putExtra(MainActivity.EXTRA_OPEN_EVENT_ID, eventId)
                        if (privateInbox) putExtra(WidgetQuickAddActivity.EXTRA_PRIVATE_INBOX, true)
                    })
                } else {
                    val pending = when {
                        privateInbox -> openPrivateInboxIntent(context, appWidgetId, offset)
                        eventId != null -> openCalendarEventPendingIntent(context, appWidgetId, eventId, offset)
                        else -> openCalendarPendingIntent(context, appWidgetId, offset)
                    }
                    views.setOnClickPendingIntent(viewId, pending)
                }
            }
            val reminders = buildList {
                repeat(json.length()) { index ->
                    val row = json.optJSONObject(index) ?: return@repeat
                    val title = row.optString("activity").trim()
                    if (!row.optBoolean("reminder", title.startsWith("🔔")) ||
                        row.optBoolean("persistent", false)) return@repeat
                    val date = runCatching { LocalDate.parse(row.optString("date")) }
                        .getOrNull() ?: return@repeat
                    val cleaned = title.removePrefix("🔔").trim()
                    if (cleaned.isBlank()) return@repeat
                    add(
                        WidgetWeeklyReminder(
                            date = date,
                            title = cleaned,
                            time = row.optString("time"),
                            person = row.optString("who"),
                            eventId = row.optString("eventId").takeIf { it.isNotBlank() },
                        )
                    )
                }
            }

            val showReminders = WidgetFeatureSettings.enabled(
                context, WidgetFeatureSettings.WEEK_REMINDERS
            )
            val privateReminders = if (showReminders) {
                val main = context.getSharedPreferences("family_calendar", Context.MODE_PRIVATE)
                val familyId = main.getString("family_id", null)
                val familyCode = main.getString("family_code", null)
                if (!familyId.isNullOrBlank() && !familyCode.isNullOrBlank()) {
                    PrivateReminderSync.visibleThisWeek(
                        PrivateReminderSync.cached(context, FamilySession(
                            familyId, main.getString("family_name", "Min familj") ?: "Min familj",
                            familyCode,
                        )), today
                    )
                } else emptyList()
            } else emptyList()
            val privateIds = intArrayOf(
                R.id.widget_private_reminder_1, R.id.widget_private_reminder_2
            )
            privateIds.forEachIndexed { index, viewId ->
                val entry = privateReminders.getOrNull(index)
                views.setViewVisibility(
                    viewId, if (entry == null) View.GONE else View.VISIBLE
                )
                views.setTextViewText(
                    viewId, entry?.let { "🔒 " + it.text + if (it.from.isNotBlank())
                        " · Från " + it.from else "" } ?: ""
                )
                bindReminder(viewId, 1_060 + index, privateInbox = true)
            }
            val extraPrivate = (privateReminders.size - 2).coerceAtLeast(0)
            views.setViewVisibility(
                R.id.widget_private_reminder_more,
                if (extraPrivate > 0) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(
                R.id.widget_private_reminder_more,
                if (extraPrivate > 0) "+$extraPrivate fler privata påminnelser" else "",
            )
            bindReminder(R.id.widget_private_reminder_more, 1_062, privateInbox = true)
            val preview = if (showReminders) weeklyReminderPreview(today, reminders, maxVisible = 3)
                else WidgetWeeklyReminderPreview(emptyList(), 0)

            // A persistent reminder remains in the footer after its start date.
            // Only one canonical calendar event is stored.
            val permanent = buildList {
                repeat(json.length()) { index ->
                    val row = json.optJSONObject(index) ?: return@repeat
                    if (!row.optBoolean("persistent", false)) return@repeat
                    val date = runCatching { LocalDate.parse(row.optString("date")) }
                        .getOrNull() ?: return@repeat
                    val id = row.optString("eventId")
                    val title = row.optString("activity").trim()
                    if (id.isBlank() || title.isBlank()) return@repeat
                    add(WidgetPermanentReminder(
                        eventId = id,
                        startDate = date,
                        title = title,
                        person = row.optString("who"),
                        time = row.optString("time"),
                    ))
                }
            }
            val activePermanent = if (showReminders) activePermanentReminders(today, permanent)
                else emptyList()
            val permanentIds = intArrayOf(
                R.id.widget_persistent_reminder_1, R.id.widget_persistent_reminder_2
            )
            permanentIds.forEachIndexed { index, viewId ->
                val reminder = activePermanent.getOrNull(index)
                views.setViewVisibility(
                    viewId, if (reminder == null) View.GONE else View.VISIBLE
                )
                views.setTextViewText(viewId, reminder?.let(::permanentReminderLabel) ?: "")
                if (reminder != null) {
                    bindReminder(viewId, 1_050 + index, eventId = reminder.eventId)
                }
            }
            val extraPermanent = (activePermanent.size - permanentIds.size).coerceAtLeast(0)
            views.setViewVisibility(
                R.id.widget_persistent_reminder_more,
                if (extraPermanent > 0) View.VISIBLE else View.GONE
            )
            views.setTextViewText(
                R.id.widget_persistent_reminder_more,
                if (extraPermanent > 0) "+$extraPermanent permanenta påminnelser" else ""
            )
            bindReminder(R.id.widget_persistent_reminder_more, 1_054)

            val birthdays = buildList {
                repeat(json.length()) { index ->
                    val row = json.optJSONObject(index) ?: return@repeat
                    if (!row.optBoolean("birthday", false)) return@repeat
                    val date = runCatching { LocalDate.parse(row.optString("date")) }
                        .getOrNull() ?: return@repeat
                    val title = row.optString("activity").trim()
                    if (title.isBlank()) return@repeat
                    add(WidgetUpcomingBirthday(date, title, row.optString("who")))
                }
            }
            val visibleBirthdays = if (WidgetFeatureSettings.enabled(
                    context, WidgetFeatureSettings.BIRTHDAYS
                )) widgetUpcomingBirthdays(today, birthdays).take(2) else emptyList()

            // Premium images are accurate only when content is constrained to
            // three rows. Merge real entries instead of stacking independent
            // birthday/private/permanent/week sections on the same backdrop.
            if (!inCollection && WidgetThemeColors.premiumLook(
                    WidgetThemeColors.savedChoice(context)
                ) != null) {
                val loppan = WidgetThemeColors.savedChoice(context) == WidgetThemeColors.LOPPAN
                val compact = mutableListOf<Triple<CharSequence, PendingIntent, Boolean>>()
                visibleBirthdays.forEachIndexed { index, birthday ->
                    compact += Triple(
                        widgetBirthdayLabel(birthday),
                        openCalendarPendingIntent(context, appWidgetId, 1_230 + index),
                        false,
                    )
                }
                privateReminders.forEachIndexed { index, reminder ->
                    compact += Triple(
                        "🔒 " + reminder.text +
                            (if (reminder.from.isNotBlank()) " · Från " + reminder.from else ""),
                        openPrivateInboxIntent(context, appWidgetId, 1_250 + index),
                        true,
                    )
                }
                activePermanent.forEachIndexed { index, reminder ->
                    compact += Triple(
                        permanentReminderLabel(reminder),
                        openCalendarEventPendingIntent(
                            context, appWidgetId, reminder.eventId, 1_270 + index,
                        ),
                        false,
                    )
                }
                if (showReminders) {
                    upcomingWeekReminders(today, reminders).forEachIndexed { index, reminder ->
                        compact += Triple(
                            if (loppan) loppanReminderLabel(today, reminder) else weeklyReminderLabel(reminder),
                            if (loppan && !reminder.eventId.isNullOrBlank()) openCalendarEventPendingIntent(context, appWidgetId, reminder.eventId, 1_300 + index)
                            else openCalendarPendingIntent(context, appWidgetId, 1_300 + index),
                            false,
                        )
                    }
                }

                views.setViewVisibility(
                    R.id.widget_week_reminders,
                    if (showReminders || compact.isNotEmpty()) View.VISIBLE else View.GONE,
                )
                views.setTextViewText(
                    R.id.widget_week_reminders_title,
                    if (visibleBirthdays.isEmpty()) "Veckans påminnelser"
                    else "Påminnelser & födelsedagar",
                )
                views.setTextViewText(
                    R.id.widget_week_reminders_week,
                    "V${today.get(WeekFields.ISO.weekOfWeekBasedYear())}",
                )
                views.setViewVisibility(
                    R.id.widget_week_reminder_empty,
                    if (showReminders && compact.isEmpty()) View.VISIBLE else View.GONE,
                )
                views.setTextViewText(
                    R.id.widget_week_reminder_empty,
                    "Inga påminnelser denna vecka",
                )
                val visibleIds = intArrayOf(
                    R.id.widget_week_reminder_1,
                    R.id.widget_week_reminder_2,
                    R.id.widget_week_reminder_3,
                )
                visibleIds.forEachIndexed { index, viewId ->
                    val entry = compact.getOrNull(index)
                    views.setViewVisibility(
                        viewId, if (entry == null) View.GONE else View.VISIBLE,
                    )
                    views.setTextViewText(viewId, entry?.first ?: "")
                    if (entry != null) views.setOnClickPendingIntent(viewId, entry.second)
                }
                val hidden = compact.drop(visibleIds.size)
                if (showReminders || compact.isNotEmpty()) {
                    onPinnedRowCount(compact.size.coerceIn(1, visibleIds.size) + if (hidden.isEmpty()) 0 else 1)
                }
                views.setViewVisibility(
                    R.id.widget_week_reminder_more,
                    if (hidden.isEmpty()) View.GONE else View.VISIBLE,
                )
                views.setTextViewText(
                    R.id.widget_week_reminder_more,
                    if (hidden.isEmpty()) "" else "+${hidden.size} fler  ›",
                )
                views.setOnClickPendingIntent(
                    R.id.widget_week_reminder_more,
                    if (hidden.any { it.third })
                        openPrivateInboxIntent(context, appWidgetId, 1_320)
                    else openCalendarPendingIntent(context, appWidgetId, 1_321),
                )
                views.setOnClickPendingIntent(
                    R.id.widget_week_reminders_title,
                    openCalendarPendingIntent(context, appWidgetId, 1_322),
                )
                views.setOnClickPendingIntent(
                    R.id.widget_week_reminders_week,
                    openCalendarPendingIntent(context, appWidgetId, 1_323),
                )
                return showReminders || compact.isNotEmpty()
            }

            val visible = showReminders || visibleBirthdays.isNotEmpty() || privateReminders.isNotEmpty()
            views.setViewVisibility(
                R.id.widget_week_reminders, if (visible) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(
                R.id.widget_week_reminders_title,
                if (visibleBirthdays.isEmpty()) "Veckans påminnelser"
                else "Påminnelser & födelsedagar",
            )
            views.setTextViewText(
                R.id.widget_week_reminders_week,
                "V${today.get(WeekFields.ISO.weekOfWeekBasedYear())}",
            )
            val empty = showReminders && preview.visible.isEmpty() &&
                activePermanent.isEmpty() && visibleBirthdays.isEmpty() &&
                privateReminders.isEmpty()
            views.setViewVisibility(
                R.id.widget_week_reminder_empty,
                if (empty) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(
                R.id.widget_week_reminder_empty,
                "Inga påminnelser denna vecka",
            )
            val birthdayIds = intArrayOf(R.id.widget_birthday_1, R.id.widget_birthday_2)
            birthdayIds.forEachIndexed { index, viewId ->
                val birthday = visibleBirthdays.getOrNull(index)
                views.setViewVisibility(viewId, if (birthday == null) View.GONE else View.VISIBLE)
                views.setTextViewText(viewId, birthday?.let(::widgetBirthdayLabel) ?: "")
                bindReminder(viewId, 1_030 + index)
            }
            val rowIds = intArrayOf(
                R.id.widget_week_reminder_1,
                R.id.widget_week_reminder_2,
                R.id.widget_week_reminder_3,
            )
            rowIds.forEachIndexed { index, viewId ->
                val reminder = preview.visible.getOrNull(index)
                views.setViewVisibility(
                    viewId, if (reminder == null) View.GONE else View.VISIBLE,
                )
                views.setTextViewText(
                    viewId, reminder?.let { weeklyReminderLabel(it) } ?: "",
                )
            }
            val hasMore = preview.extraCount > 0
            views.setViewVisibility(
                R.id.widget_week_reminder_more,
                if (hasMore) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(
                R.id.widget_week_reminder_more,
                if (hasMore) "+${preview.extraCount} fler i kalendern  ›" else "",
            )

            if (inCollection) {
                // In Salvia the whole heading (including the bell) and the
                // empty-week message both offer a way into the calendar.
                bindReminder(R.id.widget_salvia_reminder_summary, 1_020)
                bindReminder(R.id.widget_week_reminder_empty, 1_028)
            } else {
                bindReminder(R.id.widget_week_reminders_title, 1_020)
                bindReminder(R.id.widget_week_reminders_week, 1_026)
            }
            rowIds.forEachIndexed { index, viewId ->
                val eventId = if (inCollection) preview.visible.getOrNull(index)?.eventId else null
                bindReminder(viewId, 1_021 + index, eventId = eventId)
            }
            bindReminder(R.id.widget_week_reminder_more, 1_025)
            return visible
        }

        private fun toggleGroup(context: Context, appWidgetId: Int, groupKey: String) {
            val prefs = context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            val prefKey = expandedGroupPrefKey(appWidgetId)
            val current = prefs.getString(prefKey, null)
            prefs.edit()
                .putString(prefKey, if (current == groupKey) null else groupKey)
                .apply()

            AppWidgetManager.getInstance(context)
                .notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_event_list)
        }

        private fun toggleDay(context: Context, appWidgetId: Int, dateKey: String) {
            val prefs = context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            val todayKey = LocalDate.now().toString()
            val key = expandedDayPrefKey(appWidgetId)
            val expanded = prefs.getString(key, null)
            val editor = prefs.edit()

            // Today's activities stay visible even when another day is manually opened.
            // A deliberate tap on Today may still collapse/expand them until midnight.
            val hasTodayActivities = runCatching {
                val rows = org.json.JSONArray(
                    prefs.getString(cachedRowsPrefKey(appWidgetId), "[]") ?: "[]"
                )
                (0 until rows.length()).any { index ->
                    rows.optJSONObject(index)?.optString("date") == todayKey
                }
            }.getOrDefault(false)

            if (dateKey == todayKey && hasTodayActivities) {
                val collapsedKey = collapsedTodayPrefKey(appWidgetId)
                if (prefs.getString(collapsedKey, null) == todayKey) {
                    editor.remove(collapsedKey)
                } else {
                    editor.putString(collapsedKey, todayKey)
                }
                // Legacy manual Today selection must not defeat the explicit collapse.
                if (expanded == todayKey) {
                    editor.remove(key).remove(expandedDayUpdatedOnPrefKey(appWidgetId))
                }
            } else if (expanded == dateKey) {
                editor.remove(key).remove(expandedDayUpdatedOnPrefKey(appWidgetId))
            } else {
                editor.putString(key, dateKey)
                    .putString(expandedDayUpdatedOnPrefKey(appWidgetId), todayKey)
            }
            editor.apply()
            AppWidgetManager.getInstance(context)
                .notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_event_list)
        }

        /**
         * Restyle existing widgets WITHOUT rebuilding their RemoteViews or blanking their
         * To-Do/shopping counts, date status and pending click intents.
         */
        /**
         * Force a full host-side widget replacement after theme selection.
         * Return the actual number of installed widgets refreshed, rather than
         * silently reporting success when no widget is installed.
         */
        fun refreshTheme(context: Context): Int {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val component = ComponentName(appContext, FamilyCalendarWidget::class.java)
            val widgetIds = manager.getAppWidgetIds(component)
            widgetIds.forEach { appWidgetId ->
                // Layouts are different between Nuvarande and Solnedgång. Always
                // replace the COMPLETE RemoteViews, then invalidate the adapter.
                // The data URI carries the new theme revision, preventing Android
                // from reusing the old themed list when switching back and forth.
                manager.updateAppWidget(appWidgetId, baseViews(appContext, appWidgetId))
                manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_event_list)
            }
            if (widgetIds.isNotEmpty()) {
                // Cancel any ongoing stale worker and re-render with the current
                // persisted theme. This prevents a previous refresh from
                // overwriting the freshly selected layout.
                enqueueRefresh(appContext)
            }
            return widgetIds.size
        }

        fun refreshFromCache(context: Context) = refreshAllWidgetsFromCache(context)

        internal fun notifyPackingRowsChanged(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, FamilyCalendarWidget::class.java))
            if (ids.isNotEmpty()) manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_event_list)
        }

        private fun refreshAllWidgetsFromCache(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, FamilyCalendarWidget::class.java)
            manager.getAppWidgetIds(component).forEach { appWidgetId ->
                manager.updateAppWidget(appWidgetId, baseViews(context, appWidgetId))
                manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_event_list)
            }
        }

        private fun showUpdating(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, FamilyCalendarWidget::class.java)
            manager.getAppWidgetIds(component).forEach { appWidgetId ->
                val views = baseViews(context, appWidgetId)
                // Keep existing activities and counts visible during a manual refresh.
                manager.updateAppWidget(appWidgetId, views)
                manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_event_list)
            }
        }

        internal fun openCalendarPendingIntent(
            context: Context,
            appWidgetId: Int,
            requestOffset: Int,
        ): PendingIntent {
            val intent =
                Intent(context, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            return PendingIntent.getActivity(
                context,
                appWidgetId + requestOffset,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun openPrivateInboxIntent(
            context: Context,
            appWidgetId: Int,
            requestOffset: Int,
        ): PendingIntent {
            val intent = Intent(context, WidgetQuickAddActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("familjekalender://widget/private/$appWidgetId/$requestOffset")
                putExtra(WidgetQuickAddActivity.EXTRA_PRIVATE_INBOX, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context, appWidgetId + requestOffset, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun openCalendarEventPendingIntent(
            context: Context,
            appWidgetId: Int,
            eventId: String,
            requestOffset: Int,
        ): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("familjekalender://widget/reminder/$appWidgetId/" + Uri.encode(eventId))
                putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
                putExtra(MainActivity.EXTRA_OPEN_EVENT_ID, eventId)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            return PendingIntent.getActivity(
                context, appWidgetId + requestOffset, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun bindActions(context: Context, views: RemoteViews, appWidgetId: Int) {
            // Bara datumdelen öppnar kalendern. Root och aktivitetslistan är medvetet
            // utan generellt kalenderklick så att scroll/expand inte kapas av launcher.
            views.setOnClickPendingIntent(
                R.id.widget_badge_day,
                openCalendarPendingIntent(context, appWidgetId, 1_000),
            )
            views.setOnClickPendingIntent(
                R.id.widget_badge_number,
                openCalendarPendingIntent(context, appWidgetId, 1_001),
            )
            views.setOnClickPendingIntent(
                R.id.widget_date,
                openCalendarPendingIntent(context, appWidgetId, 1_002),
            )

            fun openTabPendingIntent(tab: Int, requestOffset: Int): PendingIntent {
                val intent =
                    Intent(context, MainActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse("familjekalender://widget/shortcut/$appWidgetId/$tab")
                        putExtra(MainActivity.EXTRA_OPEN_TAB, tab)
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                return PendingIntent.getActivity(
                    context,
                    appWidgetId + requestOffset,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }

            val quickAddIntent = Intent(context, WidgetQuickAddActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("familjekalender://widget/quickadd/$appWidgetId")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            views.setOnClickPendingIntent(
                R.id.widget_quick_add,
                PendingIntent.getActivity(
                    context, appWidgetId + 15_000, quickAddIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            views.setOnClickPendingIntent(R.id.widget_todo, openTabPendingIntent(2, 20_000))
            views.setOnClickPendingIntent(R.id.widget_shopping, openTabPendingIntent(1, 30_000))

            val refreshIntent =
                Intent(context, FamilyCalendarWidget::class.java).apply {
                    action = ACTION_REFRESH
                }
            val refreshPending =
                PendingIntent.getBroadcast(
                    context,
                    appWidgetId + 10_000,
                    refreshIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            views.setOnClickPendingIntent(R.id.widget_refresh, refreshPending)
        }
    }
}
