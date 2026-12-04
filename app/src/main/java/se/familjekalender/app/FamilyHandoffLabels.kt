package se.familjekalender.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal val LocalCalendarHandoffs = staticCompositionLocalOf<Map<String, List<EventHandoff>>> { emptyMap() }
internal val LocalCalendarHandoffNames = staticCompositionLocalOf<Map<String, String>> { emptyMap() }

internal object FamilyHandoffLabels {
    private val reads = FamilyReadCoordinator<FamilySession, Map<String, List<EventHandoff>>>()

    suspend fun load(session: FamilySession, fresh: Boolean = false): Map<String, List<EventHandoff>> =
        if (fresh) fetch(session) else reads.read(session) { fetch(session) }

    private suspend fun fetch(session: FamilySession): Map<String, List<EventHandoff>> = withContext(Dispatchers.IO) {
        val family = UUID.fromString(session.id).toString()
        val rows = mutableMapOf<String, MutableList<EventHandoff>>()
        val limit = 500
        var offset = 0
        do {
            val page = JSONArray(SupabaseSync.request(
                "GET",
                "/rest/v1/calendar_event_handoffs?family_id=eq.$family" +
                    "&select=event_id,task,assignee_id,accepted,event_slot,version" +
                    "&order=event_id.asc,task.asc&limit=$limit&offset=$offset",
                familyCode = session.code,
            ))
            repeat(page.length()) { index ->
                val row = page.getJSONObject(index)
                val task = HandoffTask.entries.firstOrNull { it.name == row.optString("task") } ?: return@repeat
                val assignee = row.optString("assignee_id").takeIf { !row.isNull("assignee_id") && it.isNotBlank() }
                if (assignee == null && task != HandoffTask.PICKUP) return@repeat
                val id = row.getString("event_id")
                rows.getOrPut(id) { mutableListOf() }.add(EventHandoff(task, assignee,
                    row.getBoolean("accepted"), row.getString("event_slot"), row.getString("version")))
            }
            offset += page.length()
        } while (page.length() == limit)
        rows
    }

    /** Display-only caption; never alter the saved activity title. */
    fun caption(event: SyncEvent, handoffs: List<EventHandoff>, names: Map<String, String>): String? {
        if (handoffs.isEmpty() || event.source.contains("privat", true) || event.source.contains("reminder", true) ||
            event.title.trimStart().startsWith("🔔") || isBirthdayEvent(event)
        ) return null

        val parts = handoffs.distinctBy { it.task }.sortedBy { it.task.ordinal }.mapNotNull { handoff ->
            val name = handoff.assignee?.let(names::get)?.replace(Regex("""\s+"""), " ")?.trim()?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val task = when (handoff.task) {
                HandoffTask.PICKUP -> "hämtning"
                HandoffTask.DROPOFF -> "lämning"
                HandoffTask.PREPARE -> "förberedelser"
            }
            when (handoff.status(event)) {
                HandoffStatus.OPEN -> null
                HandoffStatus.REQUESTED -> "$name tillfrågad om $task"
                HandoffStatus.RECONFIRM -> "$name behöver bekräfta $task"
                HandoffStatus.ACCEPTED -> when (handoff.task) {
                    HandoffTask.PICKUP -> "$name hämtar"
                    HandoffTask.DROPOFF -> "$name lämnar"
                    HandoffTask.PREPARE -> "$name förbereder"
                }
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("; ", prefix = "(", postfix = ")")
    }

    fun title(base: String, event: SyncEvent, handoffs: List<EventHandoff>, names: Map<String, String>): String =
        caption(event, handoffs, names)?.let { "${base.ifBlank { "Aktivitet" }} $it" } ?: base
}

@Composable
internal fun eventHandoffCaption(event: SyncEvent): String? =
    FamilyHandoffLabels.caption(event, LocalCalendarHandoffs.current[event.id].orEmpty(),
        LocalCalendarHandoffNames.current)

@Composable
internal fun eventTitleWithHandoffs(event: SyncEvent, title: String = event.title): String =
    FamilyHandoffLabels.title(title, event, LocalCalendarHandoffs.current[event.id].orEmpty(),
        LocalCalendarHandoffNames.current)


@Composable
internal fun eventLabelWithHandoffs(event: SyncEvent, title: String = event.title): AnnotatedString {
    val base = title.ifBlank { "Aktivitet" }
    val caption = eventHandoffCaption(event)
    return buildAnnotatedString {
        append(base)
        if (caption != null) withStyle(SpanStyle(fontSize = 0.82f.em)) { append(" $caption") }
    }
}

@Composable
internal fun eventTitleMaxLines(event: SyncEvent): Int =
    if (LocalCalendarHandoffs.current[event.id].isNullOrEmpty()) 1 else 2
