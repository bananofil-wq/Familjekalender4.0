package se.familjekalender.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

/** The selected week can be browsed in the calendar, but the live summary
 * never treats a date before today as still upcoming. */
internal fun isUpcomingOverviewDate(date: LocalDate, weekStart: LocalDate, today: LocalDate): Boolean =
    date >= maxOf(weekStart, today) && date <= weekStart.plusDays(6)

internal data class UpcomingCalendarWeek(
    val activities: List<SyncEvent>,
    val conflicts: List<CalendarConflict>,
    val reminders: List<SyncEvent>,
)

internal fun upcomingCalendarWeek(
    events: List<SyncEvent>,
    conflicts: List<CalendarConflict>,
    weekStart: LocalDate,
    today: LocalDate,
): UpcomingCalendarWeek {
    val weekEnd = weekStart.plusDays(6)
    val firstUpcoming = maxOf(weekStart, today)
    val activities = mutableListOf<SyncEvent>()
    val reminders = mutableListOf<SyncEvent>()
    if (firstUpcoming <= weekEnd) {
        for (event in events) {
            if (event.date < weekStart || event.date > weekEnd) continue
            if (isOverviewReminder(event)) {
                if (event.date >= firstUpcoming || isPermanentReminderSource(event.source)) reminders.add(event)
            } else if (event.date >= firstUpcoming) {
                activities.add(event)
            }
        }
    }
    val order = compareBy<SyncEvent> { it.date }.thenBy { it.time }.thenBy { it.title }
    activities.sortWith(order)
    reminders.sortWith(order)
    return UpcomingCalendarWeek(
        activities = activities,
        conflicts = conflicts.filter { it.date in firstUpcoming..weekEnd },
        reminders = reminders,
    )
}

internal fun isOverviewReminder(event: SyncEvent): Boolean =
    event.source.contains("reminder", ignoreCase = true) || event.title.trimStart().startsWith("🔔")

@Composable
internal fun rememberCalendarOverviewToday(): State<LocalDate> = produceState(initialValue = LocalDate.now()) {
    // Re-evaluate the summary at midnight even when no sync or user action occurs.
    while (true) {
        val now = ZonedDateTime.now()
        value = now.toLocalDate()
        val untilMidnight = Duration.between(now, value.plusDays(1).atStartOfDay(now.zone)).toMillis()
        delay(untilMidnight.coerceIn(1L, 60_000L))
    }
}
