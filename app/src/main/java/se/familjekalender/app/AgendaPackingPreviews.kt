package se.familjekalender.app

import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal val LocalAgendaPacking = compositionLocalOf<Map<String, String>> { emptyMap() }

@Composable
internal fun AgendaPackingLabel(event: SyncEvent, color: Color) {
    if (!supportsEventPackingList(event)) return
    LocalAgendaPacking.current[event.id]?.let {
        Text(it, color = color, fontSize = 11.sp, lineHeight = 14.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal data class PackingPreviewItem(
    val id: String, val label: String, val eventId: String?, val seriesId: String?,
)

internal fun packingPreviewCaption(items: List<PackingItem>, checked: Set<String>): String? {
    if (items.isEmpty()) return null
    val remaining = items.filterNot { it.id in checked }
    if (remaining.isEmpty()) return "Packat ${items.size}/${items.size}"
    val extra = if (remaining.size > 1) " (+${remaining.size - 1})" else ""
    return "Packa: ${remaining.first().label}$extra"
}

internal fun packingPreviewsFor(
    events: List<SyncEvent>,
    items: List<PackingPreviewItem>,
    checks: Map<String, Set<String>>,
): Map<String, String?> {
    val eventItems = items.filter { it.eventId != null }.groupBy { it.eventId }
    val seriesItems = items.filter { it.seriesId != null }.groupBy { it.seriesId }
    val order = items.mapIndexed { index, item -> item.id to index }.toMap()
    return events.filter(::supportsEventPackingList).associate { event ->
        val matching = (eventItems[event.id].orEmpty() +
            event.editableSeriesId()?.let { seriesItems[it] }.orEmpty())
        // Keep the same created_at/id order and limit as the list dialog.
        val selected = matching.sortedBy { order[it.id] }.take(100)
        event.id to packingPreviewCaption(
            selected.map { PackingItem(it.id, it.label, it.seriesId != null) },
            checks[event.id].orEmpty(),
        )
    }
}

internal fun packingEventsFor(events: List<SyncEvent>, first: LocalDate, last: LocalDate): List<SyncEvent> =
    events.asSequence().filter {
        !it.date.isAfter(last) && !(it.endDate ?: it.date).isBefore(first) && supportsEventPackingList(it)
    }.distinctBy { it.id }.toList()

/** Last good previews stay local and are shared by the app and widget. A stale
 * request must never overwrite a pack-list edit that has just been saved. */
internal object AgendaPackingPreviews {
    private val changes = MutableStateFlow(0L)
    val changed = changes.asStateFlow()
    private var writeRevision = 0L

    @Synchronized
    private fun revision() = writeRevision

    suspend fun reload(context: Context, session: FamilySession, events: List<SyncEvent>): Boolean {
        if (events.isEmpty() || !WidgetCalendarLocalUpdates.isCurrentFamily(context, session)) return false
        val before = revision()
        val previews = EventPackingStore.loadPreviews(session, events)
        return withContext(Dispatchers.IO) { apply(context, session, previews, before) }
    }

    suspend fun onSaved(context: Context, session: FamilySession, event: SyncEvent, list: PackingList) {
        withContext(Dispatchers.IO) {
            apply(context, session, mapOf(event.id to packingPreviewCaption(list.items, list.checkedIds)), null)
        }
    }

    @Synchronized
    private fun apply(context: Context, session: FamilySession, values: Map<String, String?>, expected: Long?): Boolean {
        if (expected != null && expected != writeRevision) return false
        if (!WidgetCalendarLocalUpdates.isCurrentFamily(context, session)) return false
        if (expected == null) writeRevision++
        val before = FamilyOfflineCache.loadPackingPreviews(context, session)
        val after = before.toMutableMap()
        values.forEach { (event, caption) ->
            after.remove(event)
            if (caption != null) after[event] = caption
        }
        val bounded = after.entries.toList().takeLast(300).associate { it.toPair() }
        if (before == bounded) return false
        FamilyOfflineCache.savePackingPreviews(context, session, bounded)
        changes.value++
        return true
    }
}
