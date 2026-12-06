package se.familjekalender.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun supportsEventPackingList(event: SyncEvent): Boolean =
    event.source in setOf("manual", "manual_no_time") &&
        supportsEventHandoff(event) && runCatching { UUID.fromString(event.id) }.isSuccess

internal data class PackingItem(val id: String, val label: String, val sharedSeries: Boolean)
internal data class PackingList(val items: List<PackingItem>, val checkedIds: Set<String>) {
    fun withCheck(id: String, checked: Boolean) = copy(
        checkedIds = if (checked) checkedIds + id else checkedIds - id,
    )
}
internal const val PackingLabelLimit = 80
internal fun normalizePackingLabel(label: String): String? =
    label.trim().replace(Regex("""\s+"""), " ").takeIf { it.isNotBlank() && it.length <= PackingLabelLimit }

internal object EventPackingStore {
    private const val items = "/rest/v1/calendar_packing_items"
    private const val checks = "/rest/v1/calendar_packing_checks"
    private fun id(value: String) = UUID.fromString(value).toString()
    private fun jsonItems(rows: JSONArray) = (0 until rows.length()).map { index ->
        rows.getJSONObject(index).run {
            PackingItem(getString("id"), getString("label"), !isNull("series_id"))
        }
    }

    suspend fun load(session: FamilySession, event: SyncEvent): PackingList =
        withContext(Dispatchers.IO) {
            require(supportsEventPackingList(event))
            val eventId = id(event.id)
            val filter = event.editableSeriesId()?.let { "&or=(event_id.eq.$eventId,series_id.eq.${id(it)})" }
                ?: "&event_id=eq.$eventId"
            coroutineScope {
                val selected = async {
                    jsonItems(JSONArray(SupabaseSync.request(
                        "GET", "$items?family_id=eq.${id(session.id)}$filter&select=id,label,series_id&order=created_at.asc,id.asc&limit=100",
                        familyCode = session.code,
                    )))
                }
                val checked = async {
                    val rows = JSONArray(SupabaseSync.request(
                        "GET", "$checks?event_id=eq.$eventId&select=item_id&limit=1000", familyCode = session.code,
                    ))
                    (0 until rows.length()).map { rows.getJSONObject(it).getString("item_id") }.toSet()
                }
                PackingList(selected.await(), checked.await())
            }
        }

    suspend fun loadPreviews(session: FamilySession, events: List<SyncEvent>): Map<String, String?> =
        withContext(Dispatchers.IO) {
            val result = mutableMapOf<String, String?>()
            val familyId = id(session.id)
            for (batch in events.filter(::supportsEventPackingList).distinctBy { it.id }.chunked(20)) {
                val eventIds = batch.joinToString(",") { id(it.id) }
                val seriesIds = batch.mapNotNull { it.editableSeriesId() }.map(::id).distinct().joinToString(",")
                val filter = if (seriesIds.isEmpty()) "event_id=in.($eventIds)"
                    else "or=(event_id.in.($eventIds),series_id.in.($seriesIds))"
                val previews = coroutineScope {
                    val selected = async {
                        fetchPreviewRows(session, "$items?family_id=eq.$familyId&$filter&select=id,label,event_id,series_id&order=created_at.asc,id.asc")
                            .map { row ->
                                PackingPreviewItem(row.getString("id"), row.getString("label"),
                                    row.optString("event_id").takeUnless { row.isNull("event_id") },
                                    row.optString("series_id").takeUnless { row.isNull("series_id") })
                            }
                    }
                    val checked = async {
                        fetchPreviewRows(session, "$checks?event_id=in.($eventIds)&select=event_id,item_id&order=event_id.asc,item_id.asc")
                            .groupBy({ it.getString("event_id") }, { it.getString("item_id") })
                            .mapValues { (_, rows) -> rows.toSet() }
                    }
                    packingPreviewsFor(batch, selected.await(), checked.await())
                }
                result.putAll(previews)
            }
            result
        }

    private fun fetchPreviewRows(session: FamilySession, path: String): List<JSONObject> = buildList {
        val pageSize = 200
        var offset = 0
        while (true) {
            val rows = JSONArray(SupabaseSync.request(
                "GET", "$path&limit=$pageSize&offset=$offset", familyCode = session.code,
            ))
            repeat(rows.length()) { add(rows.getJSONObject(it)) }
            if (rows.length() < pageSize) break
            offset += pageSize
        }
    }

    suspend fun add(session: FamilySession, event: SyncEvent, text: String, wholeSeries: Boolean): PackingItem =
        withContext(Dispatchers.IO) {
            require(supportsEventPackingList(event))
            val label = requireNotNull(normalizePackingLabel(text))
            val series = if (wholeSeries) requireNotNull(event.editableSeriesId()).let(::id) else null
            val body = JSONObject().put("id", UUID.randomUUID().toString()).put("family_id", id(session.id))
                .put("event_id", if (series == null) id(event.id) else JSONObject.NULL)
                .put("series_id", series ?: JSONObject.NULL).put("label", label)
            jsonItems(JSONArray(SupabaseSync.request("POST", items, body, session.code))).single()
        }

    suspend fun setChecked(session: FamilySession, event: SyncEvent, item: PackingItem, checked: Boolean): Unit =
        withContext(Dispatchers.IO) {
            require(supportsEventPackingList(event))
            if (checked) {
                val body = JSONObject().put("event_id", id(event.id)).put("item_id", id(item.id))
                SupabaseSync.request("POST", "$checks?on_conflict=event_id,item_id", body, session.code,
                    preferRepresentation = false, preferExtra = "resolution=ignore-duplicates")
            } else {
                SupabaseSync.request("DELETE", "$checks?event_id=eq.${id(event.id)}&item_id=eq.${id(item.id)}",
                    familyCode = session.code, preferRepresentation = false)
            }
        }

    suspend fun remove(session: FamilySession, item: PackingItem): Unit = withContext(Dispatchers.IO) {
        SupabaseSync.request("DELETE", "$items?id=eq.${id(item.id)}&family_id=eq.${id(session.id)}",
            familyCode = session.code, preferRepresentation = false)
    }
}

@Composable
internal fun EventPackingListAction(
    session: FamilySession, event: SyncEvent, onSaved: suspend (PackingList) -> Unit = {},
) {
    if (!supportsEventPackingList(event)) return
    var open by remember(session.id, event.id) { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Packlista") }
    if (open) EventPackingListDialog(session, event, onSaved, onDismiss = { open = false })
}

@Composable
private fun EventPackingListDialog(
    session: FamilySession, event: SyncEvent, onSaved: suspend (PackingList) -> Unit, onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val stateKey = "${session.id}:${event.id}:${event.seriesId}"
    val lock = remember(stateKey) { Mutex() }
    var view by remember(stateKey) { mutableStateOf<PackingList?>(null) }
    var error by remember(stateKey) { mutableStateOf<String?>(null) }
    var busy by remember(stateKey) { mutableStateOf(false) }
    var editing by remember(stateKey) { mutableStateOf(false) }
    var removeItem by remember(stateKey) { mutableStateOf<PackingItem?>(null) }
    var draft by remember(stateKey) { mutableStateOf("") }
    val recurring = event.editableSeriesId() != null
    var wholeSeries by remember(stateKey) { mutableStateOf(recurring) }
    LaunchedEffect(stateKey) {
        while (true) {
            lock.withLock {
                try {
                    view = EventPackingStore.load(session, event)
                    if (error?.startsWith("Kunde inte läsa") == true) error = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (view == null) error = "Kunde inte läsa packlistan. Försöker igen strax."
                }
            }
            delay(15_000)
        }
    }
    fun write(action: suspend (PackingList) -> PackingList) {
        if (busy || view == null) return
        busy = true
        error = null
        scope.launch {
            try {
                lock.withLock {
                    val snapshot = view ?: return@withLock
                    val updated = action(snapshot)
                    view = updated
                    onSaved(updated)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Det gick inte att bekräfta sparandet. Kontrollera uppkopplingen och försök igen."
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Packlista") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(event.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (recurring) "Delas med familjen. Avbockningar gäller bara det här tillfället."
                    else "Delas med familjen.",
                    style = MaterialTheme.typography.bodySmall,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val current = view
                if (current == null && error == null) Text("Läser packlistan…")
                if (current != null) {
                    if (current.items.isEmpty()) Text("Inget tillagt än.")
                    current.items.forEach { item ->
                        key(item.id) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val checked = item.id in current.checkedIds
                                Row(
                                    Modifier.weight(1f).heightIn(min = 48.dp)
                                        .toggleable(checked, enabled = !busy, role = Role.Checkbox, onValueChange = { next ->
                                            write { previous ->
                                                EventPackingStore.setChecked(session, event, item, next)
                                                previous.withCheck(item.id, next)
                                            }
                                        }),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked, onCheckedChange = null, enabled = !busy, modifier = Modifier.padding(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(item.label)
                                        if (recurring) Text(
                                            if (item.sharedSeries) "Alla tillfällen" else "Bara denna gång",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                                if (editing) TextButton(enabled = !busy, onClick = { removeItem = item }) {
                                    Text("Ta bort")
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    if (current.items.size < 100) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { if (it.length <= PackingLabelLimit) draft = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Lägg till något att packa") },
                            singleLine = true,
                            enabled = !busy,
                        )
                        if (recurring) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(wholeSeries, onCheckedChange = { wholeSeries = it }, enabled = !busy)
                            Text("Lägg till för alla tillfällen", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(enabled = !busy && normalizePackingLabel(draft) != null, onClick = {
                            val label = draft
                            val forSeries = wholeSeries
                            write { previous ->
                                val item = EventPackingStore.add(session, event, label, forSeries)
                                draft = ""
                                previous.copy(items = previous.items + item)
                            }
                        }) { Text("Lägg till") }
                    }
                }
            }
        },
        dismissButton = if (view?.items?.isNotEmpty() == true) ({
            TextButton(enabled = !busy, onClick = { editing = !editing }) { Text(if (editing) "Klar" else "Redigera") }
        }) else null,
        confirmButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Stäng") } },
    )

    removeItem?.let { item ->
        AlertDialog(
            onDismissRequest = { removeItem = null },
            title = { Text("Ta bort ${item.label}?") },
            text = { Text(if (item.sharedSeries) "Punkten tas bort för hela serien." else "Punkten tas bort från den här aktiviteten.") },
            dismissButton = { TextButton(onClick = { removeItem = null }) { Text("Avbryt") } },
            confirmButton = {
                TextButton(onClick = {
                    removeItem = null
                    write { previous ->
                        EventPackingStore.remove(session, item)
                        previous.copy(items = previous.items.filterNot { it.id == item.id }, checkedIds = previous.checkedIds - item.id)
                    }
                }) { Text("Ta bort") }
            },
        )
    }
}
