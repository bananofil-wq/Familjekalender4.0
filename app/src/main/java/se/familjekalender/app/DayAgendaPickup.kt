package se.familjekalender.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

internal val LocalOpenAgendaPickup = compositionLocalOf<((SyncEvent) -> Unit)?> { null }
internal val LocalAgendaWaitingForSync = compositionLocalOf<Set<String>> { emptySet() }

internal data class DayAgendaPickup(val text: String, val canAssign: Boolean = false)

internal fun dayAgendaPickup(
    event: SyncEvent,
    rows: List<EventHandoff>,
    names: Map<String, String>,
    today: LocalDate,
): DayAgendaPickup? {
    if (!supportsEventHandoff(event)) return null
    val pickup = rows.firstOrNull { it.task == HandoffTask.PICKUP } ?: return null
    val name = pickup.assignee?.let(names::get)?.trim()?.takeIf(String::isNotBlank)
    // Keep confirmed ownership visible when viewing old dates, but don't prompt
    // anyone to assign or re-confirm yesterday's transport.
    val upcoming = !(event.endDate ?: event.date).isBefore(today)
    return when (pickup.status(event)) {
        HandoffStatus.OPEN -> if (upcoming) DayAgendaPickup("Hämtare saknas", canAssign = true) else null
        HandoffStatus.REQUESTED -> if (upcoming) {
            DayAgendaPickup(if (name == null) "Väntar på svar om hämtning" else "Väntar på svar från $name")
        } else null
        HandoffStatus.ACCEPTED -> DayAgendaPickup(if (name == null) "Hämtning bekräftad" else "$name hämtar")
        HandoffStatus.RECONFIRM -> if (upcoming) {
            DayAgendaPickup(if (name == null) "Ny tid: hämtningen behöver bekräftas" else "Ny tid: $name behöver bekräfta")
        } else null
    }
}

@Composable
internal fun agendaPickupFor(event: SyncEvent, today: LocalDate): DayAgendaPickup? =
    dayAgendaPickup(event, LocalCalendarHandoffs.current[event.id].orEmpty(),
        LocalCalendarHandoffNames.current, today)

@Composable
internal fun otherAgendaHandoffCaption(event: SyncEvent): String? =
    FamilyHandoffLabels.caption(event,
        LocalCalendarHandoffs.current[event.id].orEmpty().filterNot { it.task == HandoffTask.PICKUP },
        LocalCalendarHandoffNames.current)

@Composable
internal fun ChooseAgendaPickup(
    event: SyncEvent, status: DayAgendaPickup?, accent: Color, modifier: Modifier = Modifier,
) {
    val open = LocalOpenAgendaPickup.current ?: return
    if (status?.canAssign != true || event.id in LocalAgendaWaitingForSync.current) return
    OutlinedButton(
        onClick = { open(event) }, modifier = modifier.heightIn(min = 48.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = .46f)),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text("Välj hämtare", color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun AgendaSyncLabel(event: SyncEvent, color: Color) {
    if (event.id in LocalAgendaWaitingForSync.current) {
        Text("Sparad här, väntar på synk", color = color, fontSize = 11.sp, lineHeight = 14.sp)
    }
}
