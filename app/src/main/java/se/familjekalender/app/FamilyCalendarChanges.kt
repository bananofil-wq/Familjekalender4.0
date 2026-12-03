package se.familjekalender.app

import android.content.Context
import android.util.AtomicFile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Compares successful server snapshots only; this is not a permanent audit log. */
internal object FamilyCalendarChanges {
    private const val RECENT_DAYS = 14L
    private const val VISIBLE_CHANGE_LIMIT = 80
    private val lock = Any()
    private val swedishDate = DateTimeFormatter.ofPattern("EEE d MMM uuuu", Locale.forLanguageTag("sv-SE"))

    data class Activity(
        val id: String,
        val title: String,
        val date: LocalDate,
        val time: String,
        val endDate: LocalDate?,
        val endTime: String?,
        val memberId: String?,
    ) {
        fun schedule(): String {
            val day = date.format(swedishDate)
            if (time.isBlank()) return day
            val start = "$day kl. $time"
            val end = endTime?.takeIf { it.isNotBlank() } ?: return start
            return if (endDate == null || endDate == date) {
                "$start–$end"
            } else {
                "$start – ${endDate.format(swedishDate)} kl. $end"
            }
        }
    }

    data class Change(val before: Activity?, val after: Activity?) {
        val id get() = requireNotNull(after ?: before).id
        val title get() = requireNotNull(after ?: before).title
        val date get() = requireNotNull(after ?: before).date
        val isMoved get() = before != null && after != null &&
            (before.date != after.date || before.time != after.time ||
                before.endDate != after.endDate || before.endTime != after.endTime)
    }

    data class View(
        internal val scope: String,
        internal val revision: Long,
        val count: Int,
        val changes: List<Change>,
    )

    private data class Snapshots(
        val revision: Long,
        val baseline: List<Activity>,
        val current: List<Activity>,
    ) {
        fun toView(scope: String, today: LocalDate): View {
            val changes = compare(baseline, current, today)
            return View(scope, revision, changes.size, changes.take(VISIBLE_CHANGE_LIMIT))
        }
    }

    private fun scope(familyId: String, memberId: String?): String? {
        val member = memberId?.takeIf { it.isNotBlank() && it != ALL_FAMILY_MEMBER_ID } ?: return null
        if (familyId.isBlank()) return null
        return MessageDigest.getInstance("SHA-256")
            .digest("$familyId\u0000$member".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun file(context: Context, scope: String): AtomicFile =
        AtomicFile(File(context.noBackupFilesDir, "calendar-changes-$scope.json"))

    internal fun isRestricted(event: SyncEvent): Boolean =
        event.source.contains("privat", ignoreCase = true) ||
            event.source.contains("reminder", ignoreCase = true) ||
            event.title.trimStart().startsWith("🔔")

    private fun isRelevant(activity: Activity, today: LocalDate): Boolean =
        maxOf(activity.date, activity.endDate ?: activity.date) >= today.minusDays(RECENT_DAYS)

    internal fun snapshot(
        events: List<SyncEvent>,
        today: LocalDate,
        retainIds: Set<String> = emptySet(),
    ): List<Activity> =
        events.asSequence()
            .filter { it.id.isNotBlank() && !isRestricted(it) }
            .distinctBy { it.id }
            .map {
                Activity(
                    id = it.id,
                    title = it.title.trim().ifBlank { "Aktivitet" },
                    date = it.date,
                    time = it.time.trim(),
                    endDate = it.endDate?.takeUnless { end -> end == it.date },
                    endTime = it.endTime?.trim()?.takeIf(String::isNotBlank),
                    memberId = it.memberId?.takeUnless { member ->
                        member.isBlank() || member == ALL_FAMILY_MEMBER_ID
                    },
                )
            }
            .filter { it.id in retainIds || isRelevant(it, today) }
            .sortedBy { it.id }
            .toList()

    internal fun compare(
        baseline: List<Activity>,
        current: List<Activity>,
        today: LocalDate,
    ): List<Change> {
        val previous = baseline.associateBy { it.id }
        val latest = current.associateBy { it.id }
        return (previous.keys + latest.keys).mapNotNull { id ->
            val before = previous[id]
            val after = latest[id]
            if (before == after ||
                (before?.let { isRelevant(it, today) } != true &&
                    after?.let { isRelevant(it, today) } != true)
            ) null else Change(before, after)
        }.sortedWith(compareBy<Change> { it.date }.thenBy { (it.after ?: it.before)?.time }.thenBy { it.id })
    }

    /** Do not pass an offline cache or pending local mutations to this method. */
    fun recordAuthoritative(
        context: Context,
        familyId: String,
        memberId: String?,
        events: List<SyncEvent>,
        today: LocalDate = LocalDate.now(),
    ): View? = synchronized(lock) {
        val scope = scope(familyId, memberId) ?: return@synchronized null
        val storage = file(context, scope)
        val old = readSnapshots(storage)
        val restricted = events.filter(::isRestricted).mapTo(hashSetOf()) { it.id }
        val baseline = old?.baseline?.filter { it.id !in restricted && isRelevant(it, today) }
        val retained = baseline.orEmpty().mapTo(hashSetOf()) { it.id }
        val latest = snapshot(events, today, retained).filterNot { it.id in restricted }
        val prior = baseline ?: latest
        val snapshots = when {
            old == null -> Snapshots(1L, latest, latest)
            old.current == latest && old.baseline == prior -> old
            else -> Snapshots(old.revision + 1, prior, latest)
        }
        if (snapshots !== old) writeSnapshots(storage, snapshots)
        snapshots.toView(scope, today)
    }

    fun read(context: Context, familyId: String, memberId: String?): View? = synchronized(lock) {
        val scope = scope(familyId, memberId) ?: return@synchronized null
        readSnapshots(file(context, scope))?.toView(scope, LocalDate.now())
    }

    fun markSeen(
        context: Context,
        familyId: String,
        memberId: String?,
        observed: View,
    ): View? = synchronized(lock) {
        val scope = scope(familyId, memberId) ?: return@synchronized null
        val storage = file(context, scope)
        val old = readSnapshots(storage) ?: return@synchronized null
        // Never mark an update the user did not see, or an earlier family's history.
        if (observed.scope != scope || observed.revision != old.revision) {
            return@synchronized old.toView(scope, LocalDate.now())
        }
        val seen = old.copy(revision = old.revision + 1, baseline = old.current)
        writeSnapshots(storage, seen)
        seen.toView(scope, LocalDate.now())
    }

    private fun readSnapshots(file: AtomicFile): Snapshots? = try {
        val root = JSONObject(file.readFully().toString(Charsets.UTF_8))
        check(root.getInt("version") == 1)
        Snapshots(root.getLong("revision"), root.getJSONArray("baseline").decode(), root.getJSONArray("current").decode())
    } catch (_: Exception) {
        null
    }

    private fun writeSnapshots(file: AtomicFile, snapshots: Snapshots) {
        val json = JSONObject().put("version", 1).put("revision", snapshots.revision)
            .put("baseline", snapshots.baseline.encode()).put("current", snapshots.current.encode())
        val stream = file.startWrite()
        try {
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    private fun List<Activity>.encode() = JSONArray().also { result ->
        forEach {
            result.put(JSONObject().put("id", it.id).put("title", it.title).put("date", it.date.toString())
                .put("time", it.time).put("endDate", it.endDate?.toString())
                .put("endTime", it.endTime).put("memberId", it.memberId))
        }
    }

    private fun JSONArray.decode(): List<Activity> = List(length()) { index ->
        val item = getJSONObject(index)
        Activity(item.getString("id"), item.getString("title"), LocalDate.parse(item.getString("date")),
            item.getString("time"), item.optString("endDate").takeIf(String::isNotBlank)?.let(LocalDate::parse),
            item.optString("endTime").takeIf(String::isNotBlank), item.optString("memberId").takeIf(String::isNotBlank))
    }
}

@Composable
internal fun FamilyCalendarChangesDialog(
    view: FamilyCalendarChanges.View?,
    members: List<SyncMember>,
    onDismiss: () -> Unit,
    onMarkSeen: (FamilyCalendarChanges.View) -> Unit,
) {
    val memberNames = members.associate { it.id to it.name }
    fun memberName(memberId: String?): String =
        if (memberId == null) "Hela familjen" else memberNames[memberId] ?: "Familjemedlem"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Vad har ändrats?") },
        text = {
            when {
                view == null -> Text("Ändringslistan börjar efter den första lyckade synkningen på den här telefonen.")
                view.count == 0 -> Text("Inga ändringar i familjens aktiviteter sedan du senast markerade listan som läst.")
                else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Ändringar sedan du senast markerade listan som läst.")
                    if (view.count > view.changes.size) {
                        Text("Visar ${view.changes.size} av ${view.count} ändringar.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(view.changes, key = { it.id }) { change ->
                            val old = change.before
                            val new = change.after
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                val label = when {
                                    old == null -> "Tillagd"
                                    new == null -> "Borttagen"
                                    change.isMoved -> "Ny tid"
                                    else -> "Ändrad"
                                }
                                Text("$label: ${change.title}", style = MaterialTheme.typography.titleSmall)
                                when {
                                    old != null && new != null && change.isMoved -> {
                                        Text("Före: ${old.schedule()}", style = MaterialTheme.typography.bodySmall)
                                        Text("Nu: ${new.schedule()}", style = MaterialTheme.typography.bodyMedium)
                                    }
                                    else -> Text(requireNotNull(new ?: old).schedule(), style = MaterialTheme.typography.bodyMedium)
                                }
                                if (old != null && new != null) {
                                    if (old.title != new.title) Text("Tidigare namn: ${old.title}", style = MaterialTheme.typography.bodySmall)
                                    if (old.memberId != new.memberId) Text(
                                        "Gäller nu: ${memberName(new.memberId)} · förut: ${memberName(old.memberId)}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                } else {
                                    Text(memberName((new ?: old)?.memberId), style = MaterialTheme.typography.bodySmall)
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (view != null && view.count > 0) {
                TextButton(onClick = { onMarkSeen(view) }) {
                    Text(if (view.count > view.changes.size) "Markera alla som lästa" else "Markera som läst")
                }
            } else {
                TextButton(onClick = onDismiss) { Text("Stäng") }
            }
        },
        dismissButton = {
            if (view != null && view.count > 0) {
                TextButton(onClick = onDismiss) { Text("Stäng") }
            }
        },
    )
}
