package se.familjekalender.app

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

internal enum class CalendarConflictKind {
    SAME_START,
    OVERLAP,
}

internal data class CalendarConflict(
    val date: LocalDate,
    val memberId: String?,
    val memberName: String,
    val first: SyncEvent,
    val second: SyncEvent,
    val kind: CalendarConflictKind,
    val message: String,
)

private data class ConflictInterval(
    val start: Int,
    val end: Int?,
)

private fun isNonActivityConflictExempt(event: SyncEvent): Boolean {
    val source = event.source.trim().lowercase()
    val title = event.title.trimStart()

    // Reminders are notifications, not time reservations. Keep both the canonical
    // source marker and the bell-title fallback so older reminder rows also stay
    // out of double-booking/overlap analysis.
    val isReminder =
        source == "reminder" ||
            source.startsWith("reminder:") ||
            source.contains("reminder") ||
            title.startsWith("🔔")

    return title.startsWith("🌈") || isReminder
}

private fun conflictMinutes(value: String?): Int? {
    if (value.isNullOrBlank()) return null
    val parsed = runCatching { LocalTime.parse(value) }.getOrNull() ?: return null
    return parsed.hour * 60 + parsed.minute
}

private data class TimedConflictEvent(
    val index: Int,
    val event: SyncEvent,
    val startMinutes: Int?,
    val endMinutes: Int?,
    val lastDate: LocalDate,
) {
    fun intervalOn(date: LocalDate): ConflictInterval? {
        val start = startMinutes ?: return null
        return ConflictInterval(
            ChronoUnit.DAYS.between(date, event.date).toInt() * 1440 + start,
            endMinutes?.let { ChronoUnit.DAYS.between(date, lastDate).toInt() * 1440 + it },
        )
    }
}

private fun prepareConflictEvent(index: Int, event: SyncEvent): TimedConflictEvent {
    val start = conflictMinutes(event.time)
    val end = conflictMinutes(event.endTime)
    val explicit = event.endDate?.takeUnless { it.isBefore(event.date) }
    val lastDate = when {
        start == null || end == null -> event.date
        explicit != null -> explicit
        end <= start -> event.date.plusDays(1)
        else -> event.date
    }
    return TimedConflictEvent(index, event, start, end, lastDate)
}

private fun conflictTitle(event: SyncEvent): String =
    event.title.removePrefix("🌈").removePrefix("🧺").substringBefore(" · ").trim()

private fun conflictClock(minutes: Int): String {
    val normalized = ((minutes % (24 * 60)) + 24 * 60) % (24 * 60)
    return "%02d:%02d".format(normalized / 60, normalized % 60)
}

internal fun analyzeCalendarConflicts(
    events: List<SyncEvent>,
    members: List<SyncMember>,
    date: LocalDate? = null,
): List<CalendarConflict> {
    val realMembers = members.filter { it.id != ALL_FAMILY_MEMBER_ID }
    val memberContexts =
        if (realMembers.isEmpty()) listOf(ALL_FAMILY_MEMBER_ID to "Hela familjen")
        else realMembers.map { it.id to it.name }
    val prepared = events.mapIndexedNotNull { index, event ->
        if (isNonActivityConflictExempt(event)) null else prepareConflictEvent(index, event)
    }

    // Only multi-day activities need additional candidate dates. Iterate each
    // date once and keep just the active events instead of rescanning history.
    val dates =
        if (date != null) listOf(date)
        else buildSet {
            prepared.forEach { item ->
                add(item.event.date)
                var current = item.event.date
                repeat(minOf(365L, ChronoUnit.DAYS.between(current, item.lastDate)).toInt()) {
                    current = current.plusDays(1)
                    add(current)
                }
            }
        }.sorted()

    val conflicts = mutableListOf<CalendarConflict>()
    val seen = mutableSetOf<String>()
    val starts = prepared.sortedBy { it.event.date }
    val active = java.util.TreeMap<Int, TimedConflictEvent>()
    val endings = java.util.PriorityQueue(compareBy<TimedConflictEvent> { it.lastDate })
    val eventOrder =
        compareBy<TimedConflictEvent> { it.event.time }.thenBy { it.event.title }
    var cursor = 0

    dates.forEach { currentDate ->
        while (cursor < starts.size && !starts[cursor].event.date.isAfter(currentDate)) {
            val item = starts[cursor++]
            if (!item.lastDate.isBefore(currentDate)) {
                active[item.index] = item
                endings.add(item)
            }
        }
        while (endings.peek()?.lastDate?.isBefore(currentDate) == true) {
            active.remove(endings.remove().index)
        }
        if (active.size < 2) return@forEach

        memberContexts.forEach { (memberId, memberName) ->
            val relevant = active.values
                .filter {
                    it.event.memberId == memberId ||
                        it.event.memberId == ALL_FAMILY_MEMBER_ID ||
                        it.event.memberId == null
                }
                .distinctBy { it.event.id }
                .sortedWith(eventOrder)
                .mapNotNull { item -> item.intervalOn(currentDate)?.let { item.event to it } }

            for (firstIndex in 0 until relevant.lastIndex) {
                val (first, firstInterval) = relevant[firstIndex]
                for (secondIndex in firstIndex + 1..relevant.lastIndex) {
                    val (second, secondInterval) = relevant[secondIndex]

                    val sameStart = firstInterval.start == secondInterval.start && first.date == currentDate
                    val overlaps =
                        !sameStart &&
                                firstInterval.end != null &&
                                secondInterval.end != null &&
                                firstInterval.start < secondInterval.end &&
                                secondInterval.start < firstInterval.end

                    if (!sameStart && !overlaps) continue

                    val pair = listOf(first.id, second.id).sorted().joinToString(":")
                    val kind =
                        if (sameStart) CalendarConflictKind.SAME_START
                        else CalendarConflictKind.OVERLAP
                    val key = "${currentDate}:${memberId}:${pair}:${kind}"
                    if (!seen.add(key)) continue

                    val message =
                        if (sameStart) {
                            "${memberName} har två aktiviteter kl. ${conflictClock(firstInterval.start)}: " +
                                    "${conflictTitle(first)} och ${conflictTitle(second)}."
                        } else {
                            "${memberName} har överlappande aktiviteter: " +
                                    "${conflictTitle(first)} ${conflictClock(firstInterval.start)}–" +
                                    "${conflictClock(firstInterval.end!!)} och " +
                                    "${conflictTitle(second)} ${conflictClock(secondInterval.start)}–" +
                                    "${conflictClock(secondInterval.end!!)}."
                        }

                    conflicts +=
                        CalendarConflict(
                            date = currentDate,
                            memberId = memberId,
                            memberName = memberName,
                            first = first,
                            second = second,
                            kind = kind,
                            message = message,
                        )
                }
            }
        }
    }

    return conflicts.sortedWith(
        compareBy<CalendarConflict> { it.date }
            .thenBy { it.first.time }
            .thenBy { it.memberName }
    )
}
