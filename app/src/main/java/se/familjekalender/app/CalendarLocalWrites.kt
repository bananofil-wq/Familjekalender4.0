package se.familjekalender.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Bridge confirmed or durably queued saves to an already open calendar, including
 * events created in the separate widget quick-add screen. A network read that
 * started before a write must not erase the new row when its response arrives.
 */
internal class CalendarLocalWriteLog(private val capacity: Int = 512) {
    private data class Key(val familyId: String, val familyCode: String, val eventId: String)
    private data class Write(val revision: Long, val event: SyncEvent)
    private val writes = LinkedHashMap<Key, Write>()
    private val mutableRevision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = mutableRevision

    @Synchronized
    fun saved(session: FamilySession, event: SyncEvent) {
        val next = mutableRevision.value + 1
        val key = Key(session.id, session.code,event.id)
        writes.remove(key)
        writes[key] = Write(next, event)
        if (writes.size > capacity) writes.remove(writes.keys.first())
        mutableRevision.value = next
    }

    @Synchronized
    fun mergeAfter(session: FamilySession, readRevision: Long, baseline: List<SyncEvent>): List<SyncEvent> {
        val newerRows = writes.asSequence().filter { (key, write) ->
            key.familyId == session.id && key.familyCode == session.code && write.revision > readRevision
        }.map { it.value }.toList()
        if (newerRows.isEmpty()) return baseline
        return LinkedHashMap(baseline.associateBy { it.id }).apply {
            newerRows.forEach { write -> put(write.event.id, write.event) }
        }.values.toList()
    }
}

internal val calendarLocalWrites = CalendarLocalWriteLog()
