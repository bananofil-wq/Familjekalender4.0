package se.familjekalender.app

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.json.JSONArray

internal data class WidgetAgendaSlot(
    val index: Int,
    val date: LocalDate,
    val time: String,
    val endDate: LocalDate? = null,
) {
    private val range = time.split('–', '-', limit = 2)
    val startTime: LocalTime? get() = widgetAgendaTime(range.firstOrNull())
    val end: LocalDateTime?
        get() {
            val endTime = widgetAgendaTime(range.getOrNull(1)) ?: return null
            val start = startTime
            return (endDate ?: if (start != null && endTime <= start) date.plusDays(1) else date)
                .atTime(endTime)
        }
}

internal data class WidgetAgendaPreview(
    val remainingToday: List<WidgetAgendaSlot>,
    val tomorrow: List<WidgetAgendaSlot>,
    val finishedToday: Boolean,
    val nextChange: LocalDateTime?,
)

internal fun widgetAgendaPreview(now: LocalDateTime, slots: List<WidgetAgendaSlot>): WidgetAgendaPreview {
    val today = now.toLocalDate()
    val tomorrow = today.plusDays(1)
    val eligibleToday = slots.filter {
        it.date == today || (it.date < today && it.end?.toLocalDate()?.let { end -> end >= today } == true)
    }
    val remaining = eligibleToday.filter { it.end?.isAfter(now) ?: (it.date == today) }
    val sort = compareBy<WidgetAgendaSlot> { it.date }.thenBy { it.startTime ?: LocalTime.MIN }.thenBy { it.index }
    return WidgetAgendaPreview(
        remainingToday = remaining.sortedWith(sort),
        tomorrow = slots.filter { it.date == tomorrow }.sortedWith(sort),
        finishedToday = eligibleToday.isNotEmpty() && remaining.isEmpty(),
        nextChange = remaining.mapNotNull { it.end }.filter { it.toLocalDate() == today }.minOrNull(),
    )
}

internal fun readWidgetAgendaSlots(rows: JSONArray): List<WidgetAgendaSlot> = buildList {
    repeat(rows.length()) { index ->
        val row = rows.optJSONObject(index) ?: return@repeat
        val title = row.optString("activity").trimStart()
        if (row.optBoolean("reminder", title.startsWith("🔔")) || row.optBoolean("birthday", false)) return@repeat
        val date = runCatching { LocalDate.parse(row.optString("date")) }.getOrNull() ?: return@repeat
        val endDate = runCatching { LocalDate.parse(row.optString("endDate")) }.getOrNull()
        add(WidgetAgendaSlot(index, date, row.optString("time"), endDate))
    }
}

internal fun widgetAgendaTime(raw: String?): LocalTime? {
    val parts = raw?.trim()?.split(':') ?: return null
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    return if (hour in 0..23 && minute in 0..59) LocalTime.of(hour, minute) else null
}

internal fun widgetConfirmedPickup(event: SyncEvent, handoffs: List<EventHandoff>, names: Map<String, String>): String? {
    if (event.source.contains("privat", true) || event.source.contains("reminder", true) ||
        event.title.trimStart().startsWith("🔔") || isBirthdayEvent(event)
    ) return null
    val pickup = handoffs.firstOrNull { it.task == HandoffTask.PICKUP && it.status(event) == HandoffStatus.ACCEPTED }
        ?: return null
    return pickup.assignee?.let(names::get)?.replace(Regex("""\s+"""), " ")?.trim()
        ?.takeIf { it.isNotBlank() }?.let { "$it hämtar" }
}

/** The cache needs spanning events as well as future starts and permanent reminders. */
internal fun widgetEventInCacheWindow(event: SyncEvent, from: LocalDate, through: LocalDate): Boolean =
    event.date <= through && (event.date >= from ||
        event.endDate?.let { it >= from } == true || isPermanentReminderSource(event.source))
