package se.familjekalender.app

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException

internal enum class SeriesEditScope {
    THIS,
    THIS_AND_FUTURE,
    WHOLE_SERIES,
}

private val occurrenceOrder = compareBy<SyncEvent>({ it.date }, { it.time }, { it.id })

/** A matching title/time is not evidence that separately booked events are a series. */
internal fun SyncEvent.editableSeriesId(): String? =
    seriesId?.takeIf { it.isNotBlank() && !source.equals("sportadmin", ignoreCase = true) }

internal fun recurringEventTargets(
    occurrence: SyncEvent,
    series: List<SyncEvent>,
    editScope: SeriesEditScope,
): List<SyncEvent> {
    val seriesId = occurrence.editableSeriesId()
    if (editScope == SeriesEditScope.THIS || seriesId == null) return listOf(occurrence)
    return (series.filter { it.editableSeriesId() == seriesId && it.id != occurrence.id } + occurrence)
        .distinctBy { it.id }
        .filter { editScope != SeriesEditScope.THIS_AND_FUTURE || occurrenceOrder.compare(it, occurrence) >= 0 }
        .sortedWith(occurrenceOrder)
}

internal data class RecurringOccurrencePatch(
    val event: SyncEvent,
    val title: String,
    val date: LocalDate,
    val time: String,
    val endTime: String?,
    val memberId: String?,
    val source: String,
    val detachFromSeries: Boolean,
)

/** Only fields the user changed propagate to other dates. Keep the series ID
 * for future edits so reminder links and pause rules continue to work. A one-off
 * edit is detached to protect that exception from later series-wide edits. */
internal fun planRecurringOccurrenceEdit(
    occurrence: SyncEvent,
    series: List<SyncEvent>,
    scope: SeriesEditScope,
    title: String,
    date: LocalDate,
    time: String,
    endTime: String?,
    memberId: String?,
    source: String,
): List<RecurringOccurrencePatch> {
    val dayShift = ChronoUnit.DAYS.between(occurrence.date, date)
    fun normalizedMember(value: String?) = value?.takeUnless { it == ALL_FAMILY_MEMBER_ID }
    val editTitle = occurrence.title != title
    val editTime = occurrence.time != time
    val editEndTime = occurrence.endTime.orEmpty() != endTime.orEmpty()
    val editMember = normalizedMember(occurrence.memberId) != normalizedMember(memberId)
    val editSource = occurrence.source != source
    if (dayShift == 0L && !editTitle && !editTime && !editEndTime && !editMember && !editSource) return emptyList()

    return recurringEventTargets(occurrence, series, scope).mapNotNull { target ->
        val newTitle = if (editTitle) title else target.title
        val newDate = target.date.plusDays(dayShift)
        val newTime = if (editTime) time else target.time
        val newEnd = if (newTime.isBlank()) null else if (editEndTime) endTime else target.endTime
        val newMember = if (editMember) memberId else target.memberId
        val newSource = if (editSource) {
            calendarEventSource(kindForCalendarSource(source, newTitle), newTime.isNotBlank())
        } else target.source
        if (target.title == newTitle && target.date == newDate && target.time == newTime &&
            target.endTime.orEmpty() == newEnd.orEmpty() &&
            normalizedMember(target.memberId) == normalizedMember(newMember) && target.source == newSource
        ) null else RecurringOccurrencePatch(
            target, newTitle, newDate, newTime, newEnd, newMember, newSource,
            detachFromSeries = scope == SeriesEditScope.THIS && target.editableSeriesId() != null,
        )
    }
}

private fun kindForCalendarSource(source: String, title: String): CalendarEntryKind = when {
    source.startsWith("reminder") || title.startsWith("🔔") -> CalendarEntryKind.REMINDER
    source.startsWith("laundry") -> CalendarEntryKind.LAUNDRY
    else -> CalendarEntryKind.ACTIVITY
}

/** Resolve larger edits from current server/pending state, not only the UI-filtered
 * calendar: temporarily paused dates can still belong to the series. */
internal suspend fun loadRecurringEventTargets(
    session: FamilySession,
    occurrence: SyncEvent,
    editScope: SeriesEditScope,
): List<SyncEvent> {
    if (editScope == SeriesEditScope.THIS || occurrence.editableSeriesId() == null) return listOf(occurrence)
    val rows = SupabaseSync.loadEvents(session)
    val current = rows.firstOrNull { it.id == occurrence.id }
    check(current != null && current.date == occurrence.date && current.time == occurrence.time &&
        current.editableSeriesId() == occurrence.editableSeriesId()) {
        "Tillfället har ändrats på en annan enhet. Öppna kalendern igen."
    }
    return recurringEventTargets(current, rows, editScope)
}

internal suspend fun saveCalendarOccurrenceChanges(
    session: FamilySession,
    occurrence: SyncEvent,
    scope: SeriesEditScope,
    title: String,
    date: LocalDate,
    time: String,
    endTime: String?,
    memberId: String?,
    entryKind: CalendarEntryKind,
) {
    val source = calendarEventSource(entryKind, time.isNotBlank())
    val series = loadRecurringEventTargets(session, occurrence, scope)
    val patches = planRecurringOccurrenceEdit(occurrence, series, scope, title, date, time, endTime, memberId, source)
        // Save the selected occurrence last. If an earlier request fails, its
        // original date remains a safe anchor when the user reopens the editor.
        .sortedBy { it.event.id == occurrence.id }
    var saved = 0
    patches.forEach { patch ->
        try {
            SupabaseSync.updateEvent(
                session, patch.event.id, patch.title, patch.date, patch.time, patch.endTime, patch.memberId, patch.source,
                detachSeriesId = patch.detachFromSeries,
                expectedSeriesId = patch.event.editableSeriesId(),
            )
            saved++
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (saved == 0) throw error
            throw IllegalStateException(
                "$saved av ${patches.size} tillfällen sparades. Kontrollera serien innan du försöker igen.",
                error,
            )
        }
    }
}
