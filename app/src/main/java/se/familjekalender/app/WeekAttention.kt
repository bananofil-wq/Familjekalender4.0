package se.familjekalender.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val LocalWeekCalendarChanges = compositionLocalOf<List<FamilyCalendarChanges.Change>> { emptyList() }

internal enum class WeekAttentionKind(val label: String) {
    PICKUP("Hämtning"), CONFLICT("Krock"), MOVED("Flyttad tid"),
}
internal data class WeekAttention(
    val kind: WeekAttentionKind, val date: LocalDate, val title: String, val detail: String,
    val event: SyncEvent? = null, val assignPickup: Boolean = false,
    val openDate: LocalDate = date,
)

internal fun weekAttention(
    events: List<SyncEvent>,
    conflicts: List<CalendarConflict>,
    changes: List<FamilyCalendarChanges.Change>,
    handoffs: Map<String, List<EventHandoff>>,
    names: Map<String, String>,
    today: LocalDate,
    start: LocalDate,
    end: LocalDate,
): List<WeekAttention> {
    val valid = maxOf(start, today)..end
    val visible = events.filterNot(FamilyCalendarChanges::isRestricted).associateBy { it.id }
    val pickups = visible.values.mapNotNull { event ->
        if (event.date !in valid) return@mapNotNull null
        val slot = handoffs[event.id].orEmpty()
        if (slot.firstOrNull { it.task == HandoffTask.PICKUP }?.status(event) == HandoffStatus.ACCEPTED)
            return@mapNotNull null
        val status = dayAgendaPickup(event, slot, names, today) ?: return@mapNotNull null
        WeekAttention(WeekAttentionKind.PICKUP, event.date, event.title, status.text, event, status.canAssign)
    }
    val overlapping = conflicts.asSequence()
        .filter { it.date in valid && !FamilyCalendarChanges.isRestricted(it.first) && !FamilyCalendarChanges.isRestricted(it.second) }
        .distinctBy { Triple(it.date, minOf(it.first.id, it.second.id), maxOf(it.first.id, it.second.id)) }
        .map { WeekAttention(WeekAttentionKind.CONFLICT, it.date, "${it.first.title} och ${it.second.title}", it.message) }
        .toList()
    val moved = changes.asSequence().filter { it.isMoved }.mapNotNull { change ->
        val before = change.before ?: return@mapNotNull null
        val after = change.after ?: return@mapNotNull null
        if (before.date !in valid && after.date !in valid) return@mapNotNull null
        if (after.date.isBefore(today)) return@mapNotNull null
        WeekAttention(WeekAttentionKind.MOVED, after.date.takeIf { it in valid } ?: before.date, after.title,
            "${before.schedule()} → ${after.schedule()}", visible[after.id], openDate = after.date)
    }.toList()
    return (pickups + overlapping + moved)
        .sortedWith(compareBy<WeekAttention> { it.date }.thenBy { it.kind }.thenBy { it.title })
}

@Composable
internal fun WeekAttentionSection(
    items: List<WeekAttention>,
    locale: Locale,
    textColor: Color,
    muted: Color,
    accent: Color,
    border: Color,
    onOpenRow: (WeekAttention) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Behöver ses över", color = textColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        if (items.isEmpty()) {
            Text("Inga kända krockar, flyttade tider eller hämtningar som behöver en åtgärd.",
                color = muted, fontSize = 12.sp)
        }
        val format = remember(locale) { DateTimeFormatter.ofPattern("EEE d MMM", locale) }
        items.forEach { item ->
            Surface(
                modifier = Modifier.fillMaxWidth()
                    .clickable(onClickLabel = "Öppna ${item.kind.label.lowercase(locale)}") { onOpenRow(item) }
                    .heightIn(min = 48.dp),
                color = accent.copy(alpha = .07f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, border),
            ) {
                Column(Modifier.padding(horizontal = 11.dp, vertical = 8.dp)) {
                    Text("${item.kind.label} · ${item.date.format(format)}", color = accent,
                        fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Text(item.title, color = textColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(item.detail, color = muted, fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("Veckans aktiviteter", color = textColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}
