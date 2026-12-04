package se.familjekalender.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class HandoffTask(val label: String, val missingLabel: String) {
    PICKUP("Hämtning", "Ingen har tagit hämtningen än"),
    DROPOFF("Lämning", "Ingen har tagit lämningen än"),
    PREPARE("Packa / förbereda", "Ingen har tagit förberedelserna än"),
}

internal enum class HandoffStatus { OPEN, REQUESTED, ACCEPTED, RECONFIRM }

internal data class EventHandoff(
    val task: HandoffTask,
    val assignee: String?,
    val accepted: Boolean,
    val slot: String,
    val version: String,
) {
    fun status(event: SyncEvent): HandoffStatus = when {
        assignee == null -> HandoffStatus.OPEN
        !accepted -> HandoffStatus.REQUESTED
        slot != handoffSlot(event) -> HandoffStatus.RECONFIRM
        else -> HandoffStatus.ACCEPTED
    }
}

internal fun handoffSlot(event: SyncEvent): String =
    listOf(event.date.toString(), event.time, event.endDate?.toString().orEmpty(), event.endTime.orEmpty())
        .joinToString("|")

internal interface HandoffEditorStore {
    suspend fun load(session: FamilySession, event: SyncEvent): List<EventHandoff>
    suspend fun save(session: FamilySession, event: SyncEvent, task: HandoffTask, previous: EventHandoff?,
        assignee: String?, accepted: Boolean): EventHandoff
    suspend fun remove(session: FamilySession, event: SyncEvent, previous: EventHandoff)
}

internal object FamilyEventHandoffStore : HandoffEditorStore {
    private fun path(session: FamilySession, eventId: String): String =
        "/rest/v1/calendar_event_handoffs?family_id=eq.${UUID.fromString(session.id)}" +
            "&event_id=eq.${UUID.fromString(eventId)}"

    suspend fun inbox(session: FamilySession, memberId: String): List<Pair<String, EventHandoff>> =
        withContext(Dispatchers.IO) {
            val result = JSONArray(SupabaseSync.request(
                "GET",
                "/rest/v1/calendar_event_handoffs?family_id=eq.${UUID.fromString(session.id)}" +
                    "&assignee_id=eq.${UUID.fromString(memberId)}" +
                    "&select=event_id,task,assignee_id,accepted,event_slot,version",
                familyCode = session.code,
            ))
            buildList {
                repeat(result.length()) { index ->
                    val row = result.getJSONObject(index)
                    parseRow(row)?.let { add(row.getString("event_id") to it) }
                }
            }
        }

    suspend fun snapshot(session: FamilySession, ids: List<String>): List<Pair<String, EventHandoff>> =
        withContext(Dispatchers.IO) {
            buildList {
                ids.distinct().chunked(100).forEach { batch ->
                    val eventList = batch.joinToString(",") { UUID.fromString(it).toString() }
                    val result = JSONArray(SupabaseSync.request(
                        "GET",
                        "/rest/v1/calendar_event_handoffs?family_id=eq.${UUID.fromString(session.id)}" +
                            "&event_id=in.($eventList)&select=event_id,task,assignee_id,accepted,event_slot,version",
                        familyCode = session.code,
                    ))
                    repeat(result.length()) { index ->
                        val row = result.getJSONObject(index)
                        parseRow(row)?.let { add(row.getString("event_id") to it) }
                    }
                }
            }
        }

    suspend fun restore(session: FamilySession, saved: List<Pair<String, EventHandoff>>): Unit =
        withContext(Dispatchers.IO) {
            saved.chunked(100).forEach { batch ->
                val body = JSONArray()
                batch.forEach { (eventId, row) ->
                    body.put(JSONObject().put("event_id", eventId)
                        .put("family_id", session.id)
                        .put("task", row.task.name)
                        .put("assignee_id", row.assignee ?: JSONObject.NULL)
                        .put("accepted", row.accepted)
                        .put("event_slot", row.slot)
                        .put("version", UUID.randomUUID().toString()))
                }
                SupabaseSync.request("POST", "/rest/v1/calendar_event_handoffs?on_conflict=event_id,task",
                    body, session.code, preferRepresentation = false, preferExtra = "resolution=ignore-duplicates")
            }
        }

    private fun parseRow(row: JSONObject): EventHandoff? {
        val task = HandoffTask.entries.firstOrNull { it.name == row.optString("task") } ?: return null
        return EventHandoff(task, row.optString("assignee_id").takeUnless { row.isNull("assignee_id") },
            row.getBoolean("accepted"), row.getString("event_slot"), row.getString("version"))
    }

    private fun parse(json: String): List<EventHandoff> {
        val array = JSONArray(json)
        return buildList {
            repeat(array.length()) { index ->
                parseRow(array.getJSONObject(index))?.let { add(it) }
            }
        }
    }

    override suspend fun load(session: FamilySession, event: SyncEvent): List<EventHandoff> = withContext(Dispatchers.IO) {
        parse(SupabaseSync.request("GET", path(session, event.id) +
            "&select=task,assignee_id,accepted,event_slot,version", familyCode = session.code))
    }

    override suspend fun save(session: FamilySession, event: SyncEvent, task: HandoffTask, previous: EventHandoff?,
        assignee: String?, accepted: Boolean): EventHandoff = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("assignee_id", assignee?.let { UUID.fromString(it).toString() } ?: JSONObject.NULL)
            .put("accepted", accepted)
            .put("event_slot", handoffSlot(event))
            .put("version", UUID.randomUUID().toString())
        val result = if (previous == null) {
            body.put("event_id", UUID.fromString(event.id).toString())
                .put("family_id", UUID.fromString(session.id).toString())
                .put("task", task.name)
            SupabaseSync.request("POST", "/rest/v1/calendar_event_handoffs?on_conflict=event_id,task",
                body, session.code, preferExtra = "resolution=ignore-duplicates")
        } else {
            SupabaseSync.request("PATCH", path(session, event.id) +
                "&task=eq.${task.name}&version=eq.${UUID.fromString(previous.version)}", body, session.code)
        }
        checkNotNull(parse(result).singleOrNull()) { "Ansvaret ändrades på en annan telefon." }
    }

    override suspend fun remove(session: FamilySession, event: SyncEvent, previous: EventHandoff): Unit =
        withContext(Dispatchers.IO) {
            val result = SupabaseSync.request("DELETE", path(session, event.id) +
                "&task=eq.${previous.task.name}&version=eq.${UUID.fromString(previous.version)}",
                familyCode = session.code)
            check(parse(result).size == 1) { "Ansvaret ändrades på en annan telefon." }
        }
}

internal fun supportsEventHandoff(event: SyncEvent): Boolean =
    !event.source.contains("reminder", ignoreCase = true) &&
        !event.source.contains("privat", ignoreCase = true) &&
        !event.title.trimStart().startsWith("🔔") && !isBirthdayEvent(event)

@Composable
internal fun FamilyEventHandoffAction(
    session: FamilySession,
    event: SyncEvent,
    members: List<SyncMember>,
    deviceMemberId: String?,
    initiallyOpen: Boolean = false,
    onHandoffsChanged: () -> Unit = {},
    onlyTask: HandoffTask? = null,
    onStandaloneDismiss: (() -> Unit)? = null,
    onHandoffCommitted: (HandoffTask, EventHandoff?) -> Unit = { _, _ -> },
    store: HandoffEditorStore = FamilyEventHandoffStore,
) {
    if (!supportsEventHandoff(event)) return
    val people = members.filterNot { it.id == ALL_FAMILY_MEMBER_ID }
    val me = people.firstOrNull { it.id == deviceMemberId }
    val pushPrefs = LocalContext.current.getSharedPreferences("family_calendar", 0)
    val scope = rememberCoroutineScope()
    val key = "${session.id}:${event.id}:${me?.id.orEmpty()}"
    val lock = remember(key) { Mutex() }
    var opened by remember(key) { mutableStateOf(initiallyOpen || onStandaloneDismiss != null) }
    var ready by remember(key) { mutableStateOf(false) }
    var busy by remember(key) { mutableStateOf(false) }
    var entries by remember(key) { mutableStateOf(emptyList<EventHandoff>()) }
    var choose by remember(key) { mutableStateOf<HandoffTask?>(null) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    val slot = handoffSlot(event)
    LaunchedEffect(key, slot, opened) {
        if (!opened) return@LaunchedEffect
        while (true) {
            lock.withLock {
                try {
                    entries = store.load(session, event)
                    ready = true
                    if (error?.startsWith("Ansvaret kunde inte läsas") == true ||
                        error?.startsWith("Ansvaret behöver läsas") == true) error = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (!ready) error = "Ansvaret kunde inte läsas. Försöker igen när det går."
                }
            }
            delay(10_000)
        }
    }
    fun change(task: HandoffTask, previous: EventHandoff?, action: suspend () -> EventHandoff?) {
        val actor = me ?: return
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                lock.withLock {
                    val saved = afterConfirmedHandoffWrite(action) { updated ->
                        entries = (entries.filterNot { it.task == task } + listOfNotNull(updated))
                        onHandoffCommitted(task, updated)
                        FamilyHandoffUpdates.signal(session.id)
                        runCatching { onHandoffsChanged() }
                        FamilyHandoffPushPolicy.plan(event, actor.id, people.map { it.id }, previous, updated,
                            people.associate { it.id to it.name })
                            ?.let { FamilyHandoffPush.enqueue(session, it, pushPrefs.getString("push_device_id", null)) }
                    }
                    if (!saved) {
                        error = "Ändringen sparades inte. Kontrollera aktuell status och försök igen."
                    }
                    try {
                        entries = store.load(session, event)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        ready = false
                        error = "Ansvaret behöver läsas in igen. Försöker på nytt."
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    fun close() {
        if (busy) return
        opened = false
        choose = null
        onStandaloneDismiss?.invoke()
    }
    if (onStandaloneDismiss == null) {
        TextButton(onClick = { opened = true; ready = false; error = null }) { Text("Vem gör vad?") }
    }
    if (opened) AlertDialog(
        onDismissRequest = ::close,
        title = { Text(if (onlyTask == HandoffTask.PICKUP) "Välj hämtare" else "Vem gör vad?") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (onlyTask != null) {
                    Text(event.title, style = MaterialTheme.typography.titleSmall)
                    val locale = java.util.Locale("sv", "SE")
                    val date = event.date.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
                    Text(listOf(date, event.time).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (me == null) Text("Välj vem som använder den här enheten för att ta eller fråga om ansvar.")
                if (!ready && error == null) Text("Läser ansvaret…")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (ready) (onlyTask?.let(::listOf) ?: HandoffTask.entries).forEach { task ->
                    val existing = entries.firstOrNull { it.task == task }
                    val status = existing?.status(event) ?: HandoffStatus.OPEN
                    val name = people.firstOrNull { it.id == existing?.assignee }?.name ?: "En familjemedlem"
                    val mine = me != null && existing?.assignee == me.id
                    HorizontalDivider()
                    Text(task.label, style = MaterialTheme.typography.titleSmall)
                    Text(when (status) {
                        HandoffStatus.OPEN -> task.missingLabel
                        HandoffStatus.REQUESTED -> "$name har blivit tillfrågad"
                        HandoffStatus.ACCEPTED -> "$name har tagit det ✓"
                        HandoffStatus.RECONFIRM -> "Tiden är ändrad. $name behöver bekräfta igen."
                    }, style = MaterialTheme.typography.bodyMedium)
                    if (me != null && status == HandoffStatus.OPEN) {
                        TextButton(enabled = !busy, onClick = {
                            change(task, existing) { store.save(session, event, task, existing, me.id, true) }
                        }) { Text(if (task == HandoffTask.PICKUP) "Jag hämtar" else "Jag tar det") }
                        if (task == HandoffTask.PICKUP && onlyTask == null) {
                            if (existing == null) {
                                TextButton(enabled = !busy, onClick = {
                                    change(task, null) { store.save(session, event, task, null, null, false) }
                                }) { Text("Markera att hämtning behövs") }
                            } else {
                                TextButton(enabled = !busy, onClick = {
                                    change(task, existing) { store.remove(session, event, existing); null }
                                }) { Text("Hämtning behövs inte") }
                            }
                        }
                        if (onlyTask == null) TextButton(enabled = !busy && people.any { it.id != me.id }, onClick = { choose = task }) {
                            Text("Kan du ta det?")
                        }
                        if (choose == task || (onlyTask == task && people.any { it.id != me.id })) {
                            people.filter { it.id != me.id }.forEach { person ->
                                OutlinedButton(enabled = !busy, onClick = {
                                    choose = null
                                    change(task, existing) { store.save(session, event, task, existing, person.id, false) }
                                }) { Text("Fråga ${person.name}") }
                            }
                            if (onlyTask == null) TextButton(onClick = { choose = null }) { Text("Avbryt frågan") }
                        }
                    }
                    if (me != null && mine && existing != null) {
                        if (status != HandoffStatus.ACCEPTED) TextButton(enabled = !busy, onClick = {
                            change(task, existing) { store.save(session, event, task, existing, me.id, true) }
                        }) { Text(if (status == HandoffStatus.RECONFIRM) "Bekräfta ny tid" else if (task == HandoffTask.PICKUP) "Jag hämtar" else "Jag tar det") }
                        TextButton(enabled = !busy, onClick = {
                            change(task, existing) {
                                if (task == HandoffTask.PICKUP)
                                    store.save(session, event, task, existing, null, false)
                                else { store.remove(session, event, existing); null }
                            }
                        }) { Text(if (status == HandoffStatus.REQUESTED) "Tacka nej" else "Lämna ansvaret") }
                    }
                    if (me != null && !mine && status == HandoffStatus.REQUESTED && existing != null)
                        TextButton(enabled = !busy, onClick = {
                            change(task, existing) {
                                if (task == HandoffTask.PICKUP)
                                    store.save(session, event, task, existing, null, false)
                                else { store.remove(session, event, existing); null }
                            }
                        }) { Text("Ta tillbaka frågan") }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = ::close) { Text("Stäng") } },
    )
}


@Composable
internal fun FamilyHandoffInbox(
    session: FamilySession,
    memberId: String,
    events: List<SyncEvent>,
    onDismiss: () -> Unit,
    onOpen: (SyncEvent) -> Unit,
) {
    var rows by remember(session.id, memberId) { mutableStateOf<List<Pair<String, EventHandoff>>?>(null) }
    var failed by remember(session.id, memberId) { mutableStateOf(false) }
    LaunchedEffect(session.id, memberId) {
        try {
            rows = FamilyEventHandoffStore.inbox(session, memberId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    val byId = events.associateBy { it.id }
    val today = java.time.LocalDate.now()
    val pending = rows.orEmpty().mapNotNull { (id, handoff) ->
        val event = byId[id]?.takeUnless { it.date.isBefore(today) } ?: return@mapNotNull null
        val status = handoff.status(event)
        if (status == HandoffStatus.REQUESTED || status == HandoffStatus.RECONFIRM) {
            Triple(event, handoff.task, status)
        } else null
    }.sortedWith(compareBy({ it.first.date }, { it.first.time }))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mina förfrågningar") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                when {
                    failed -> Text("Kunde inte läsa förfrågningarna. Försök igen när du är online.")
                    rows == null -> Text("Läser dina förfrågningar…")
                    pending.isEmpty() -> Text("Inget att svara på just nu.")
                    else -> pending.forEach { (event, task, status) ->
                        TextButton(onClick = { onOpen(event) }) {
                            Column {
                                Text("${event.title} · ${task.label}")
                                Text("${event.date}${event.time.takeIf { it.isNotBlank() }?.let { " kl. $it" }.orEmpty()} · " +
                                    if (status == HandoffStatus.RECONFIRM) "Bekräfta ny tid" else "Svar behövs",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Stäng") } },
    )
}
