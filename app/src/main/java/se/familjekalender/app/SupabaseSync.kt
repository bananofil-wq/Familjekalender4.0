package se.familjekalender.app

import biweekly.Biweekly
import java.io.IOException
import java.util.UUID
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

private const val SUPABASE_URL = "https://zigychfkpgypjuovgyqq.supabase.co"
private const val SUPABASE_ANON_KEY =
    "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InppZ3ljaGZrcGd5cGp1b3ZneXFxIiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODg2NTI2NzQsImV4cCI6MjEwNDIyODY3NH0.dN4zZ78EDYjPOpQ4-nj21tnFOJG21Hj7dXpm69AuEQc"
private val STOCKHOLM = ZoneId.of("Europe/Stockholm")
private val EVENT_CLOCK = DateTimeFormatter.ofPattern("HH:mm")
internal const val ALL_FAMILY_MEMBER_ID = "__all_family__"

data class FamilySession(val id: String, val name: String, val code: String)

data class SyncMember(val id: String, val name: String, val role: String, val colorArgb: Long)

data class SyncShoppingItem(val id: String, val name: String, val checked: Boolean)

data class SportAdminImportResult(
    val imported: Int,
    val failed: Int,
    val firstError: String?,
) {
    val message: String
        get() =
            if (failed == 0) {
                "$imported importerade"
            } else {
                "$imported importerade, $failed misslyckades: ${firstError ?: "okänt fel"}"
            }
}

data class SyncEvent(
    val id: String,
    val title: String,
    val date: LocalDate,
    val time: String,
    val memberId: String?,
    val source: String,
    val endDate: LocalDate? = null,
    val endTime: String? = null,
    val seriesId: String? = null,
)

internal class SupabaseHttpError(val status: Int, details: String) :
    IllegalStateException("Serverfel $status: $details")

object SupabaseSync {
    suspend fun createFamily(name: String): FamilySession =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("p_name", name.ifBlank { "Min familj" })
            val result =
                familyApiRequest(
                    method = "POST",
                    path = "/rest/v1/rpc/create_family",
                    body = body,
                )
            val row = JSONArray(result).getJSONObject(0)
            FamilySession(row.getString("id"), row.getString("name"), row.getString("join_code"))
        }

    suspend fun joinFamily(code: String): FamilySession =
        withContext(Dispatchers.IO) {
            val clean = code.trim().uppercase()
            val result =
                familyApiRequest(
                    method = "GET",
                    path = "/rest/v1/families?select=id,name,join_code&limit=1",
                    familyCode = clean,
                )
            val array = JSONArray(result)
            require(array.length() > 0) { "Familjekoden hittades inte" }
            val row = array.getJSONObject(0)
            FamilySession(row.getString("id"), row.getString("name"), row.getString("join_code"))
        }

    private val memberReads = FamilyReadCoordinator<FamilySession, List<SyncMember>>()
    private val shoppingReads = FamilyReadCoordinator<FamilySession, List<SyncShoppingItem>>()
    private data class CalendarReadKey(
        val session: FamilySession, val from: LocalDate?, val through: LocalDate?, val localRevision: Long,
    )
    private val eventReads = FamilyReadCoordinator<CalendarReadKey, List<SyncEvent>>()

    suspend fun loadMembers(session: FamilySession, fresh: Boolean = false): List<SyncMember> =
        if (fresh) fetchMembers(session) else memberReads.read(session) { fetchMembers(session) }

    private suspend fun fetchMembers(session: FamilySession): List<SyncMember> =
        withContext(Dispatchers.IO) {
            val result =
                request(
                    "GET",
                    "/rest/v1/family_members?select=id,name,role,color_argb&family_id=eq.${session.id}&order=updated_at.asc",
                    familyCode = session.code,
                )
            val array = JSONArray(result)
            buildList {
                add(SyncMember(ALL_FAMILY_MEMBER_ID, "⭐ Alla", "Hela familjen", 0xFFFFD75E))
                repeat(array.length()) {
                    val row = array.getJSONObject(it)
                    add(
                        SyncMember(
                            row.getString("id"),
                            row.getString("name"),
                            row.optString("role"),
                            row.getLong("color_argb"),
                        )
                    )
                }
            }
        }

    suspend fun addMember(session: FamilySession, name: String, role: String, colorArgb: Long) =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject()
                    .put("family_id", session.id)
                    .put("name", name)
                    .put("role", role)
                    .put("color_argb", colorArgb)
            request(
                "POST",
                "/rest/v1/family_members",
                body,
                session.code,
                preferRepresentation = false,
            )
        }

    suspend fun updateMemberColor(session: FamilySession, memberId: String, colorArgb: Long) =
        withContext(Dispatchers.IO) {
            if (memberId == ALL_FAMILY_MEMBER_ID) return@withContext
            val body =
                JSONObject()
                    .put("color_argb", colorArgb)
                    .put("updated_at", OffsetDateTime.now().toString())
            request(
                "PATCH",
                "/rest/v1/family_members?id=eq.$memberId&family_id=eq.${session.id}",
                body,
                session.code,
                preferRepresentation = false,
            )
        }

    suspend fun loadShopping(session: FamilySession, fresh: Boolean = false): List<SyncShoppingItem> =
        if (fresh) fetchShopping(session) else shoppingReads.read(session) { fetchShopping(session) }

    private suspend fun fetchShopping(session: FamilySession): List<SyncShoppingItem> =
        withContext(Dispatchers.IO) {
            val result =
                request(
                    "GET",
                    "/rest/v1/shopping_items?select=id,name,checked&family_id=eq.${session.id}&order=updated_at.asc",
                    familyCode = session.code,
                )
            val array = JSONArray(result)
            buildList {
                repeat(array.length()) {
                    val row = array.getJSONObject(it)
                    add(
                        SyncShoppingItem(
                            row.getString("id"),
                            row.getString("name"),
                            row.getBoolean("checked"),
                        )
                    )
                }
            }.let { cloud ->
                (cloud + OfflineMutationQueue.pendingShopping(session)).distinctBy { it.id }
            }
        }

    suspend fun addShopping(
        session: FamilySession,
        name: String,
        sourceDeviceId: String? = null,
    ) =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject()
                    .put("id", UUID.randomUUID().toString())
                    .put("family_id", session.id)
                    .put("name", name)
                    .put("checked", false)
            if (!sourceDeviceId.isNullOrBlank()) {
                body.put("created_by_device_id", sourceDeviceId)
            }
            submitOfflineCapableCreation(session, "shopping_items", body)
        }

    suspend fun toggleShopping(session: FamilySession, item: SyncShoppingItem) =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject()
                    .put("checked", !item.checked)
                    .put("updated_at", OffsetDateTime.now().toString())
            request(
                "PATCH",
                "/rest/v1/shopping_items?id=eq.${item.id}",
                body,
                session.code,
                preferRepresentation = false,
            )
            if (!item.checked) {
                val normalized = normalizeShoppingName(item.name)
                if (normalized.isNotBlank()) {
                    val historyBody =
                        JSONObject()
                            .put("p_family_id", session.id)
                            .put("p_name", item.name.trim())
                            .put("p_normalized", normalized)
                    request(
                        "POST",
                        "/rest/v1/rpc/record_shopping_purchase",
                        historyBody,
                        session.code,
                        preferRepresentation = false,
                    )
                }
            }
        }

    /**
     * Remove only the completed rows the person actually confirmed, never every
     * checked row that might have appeared on another device in the meantime.
     */
    suspend fun clearChecked(session: FamilySession, confirmed: List<SyncShoppingItem>) =
        withContext(Dispatchers.IO) {
            confirmed.filter { it.checked }.map { UUID.fromString(it.id).toString() }
                .distinct().chunked(40).forEach { ids ->
                    request(
                        "DELETE",
                        "/rest/v1/shopping_items?family_id=eq.${session.id}" +
                            "&checked=eq.true&id=in.(${ids.joinToString(",")})",
                        familyCode = session.code,
                        preferRepresentation = false,
                    )
                }
        }

    /** A single deliberate deletion, independent of checked/completed state. */
    suspend fun deleteShopping(session: FamilySession, item: SyncShoppingItem) =
        withContext(Dispatchers.IO) {
            val id = UUID.fromString(item.id).toString()
            request(
                "DELETE",
                "/rest/v1/shopping_items?family_id=eq.${session.id}&id=eq.$id",
                familyCode = session.code,
                preferRepresentation = false,
            )
        }

    suspend fun renameShopping(session: FamilySession, item: SyncShoppingItem, newName: String) =
        withContext(Dispatchers.IO) {
            val cleaned = newName.trim()
            require(cleaned.isNotBlank()) { "Varan måste ha ett namn." }
            require(cleaned.length <= 250) { "Varunamnet är för långt." }
            val id = UUID.fromString(item.id).toString()
            request(
                "PATCH",
                "/rest/v1/shopping_items?family_id=eq.${session.id}&id=eq.$id",
                JSONObject().put("name", cleaned)
                    .put("updated_at", OffsetDateTime.now().toString()),
                session.code,
                preferRepresentation = false,
            )
        }

    /**
     * Undo individual deletion or clearing completed items, keeping their original
     * UUIDs and checked states. Ignore duplicate IDs if another phone restored them.
     */
    suspend fun restoreShopping(session: FamilySession, deleted: List<SyncShoppingItem>) =
        withContext(Dispatchers.IO) {
            deleted.distinctBy { it.id }.chunked(40).forEach { batch ->
                val rows = JSONArray()
                batch.forEach { item ->
                    rows.put(
                        JSONObject()
                            .put("id", UUID.fromString(item.id).toString())
                            .put("family_id", session.id)
                            .put("name", item.name)
                            .put("checked", item.checked)
                    )
                }
                request(
                    "POST",
                    "/rest/v1/shopping_items?on_conflict=id",
                    rows,
                    session.code,
                    preferRepresentation = false,
                    preferExtra = "resolution=ignore-duplicates",
                )
            }
        }

    suspend fun loadEvents(
        session: FamilySession, includePending: Boolean = true, fresh: Boolean = false,
    ): List<SyncEvent> = loadCalendarEvents(session, null, null, includePending, fresh)

    internal suspend fun loadWidgetEvents(session: FamilySession, from: LocalDate, through: LocalDate): List<SyncEvent> =
        loadCalendarEvents(session, from, through, includePending = true, fresh = true)

    private suspend fun loadCalendarEvents(
        session: FamilySession, from: LocalDate?, through: LocalDate?, includePending: Boolean, fresh: Boolean,
    ): List<SyncEvent> {
        val cloud = if (fresh) fetchCalendarEvents(session, from, through)
            else eventReads.read(CalendarReadKey(session, from, through, calendarLocalWrites.revision.value)) {
                fetchCalendarEvents(session, from, through)
            }
        if (!includePending) return cloud
        return withContext(Dispatchers.IO) {
            val pending = OfflineMutationQueue.pendingEvents(session)
            (cloud + if (from != null && through != null) {
                pending.filter { widgetEventInCacheWindow(it, from, through) }
            } else pending).distinctBy { it.id }
        }
    }

    private suspend fun fetchCalendarEvents(
        session: FamilySession, from: LocalDate?, through: LocalDate?,
    ): List<SyncEvent> = withContext(Dispatchers.IO) {
            val dateFilter = if (from != null && through != null) {
                val lower = from.atStartOfDay(STOCKHOLM).toInstant()
                val upper = through.plusDays(1).atStartOfDay(STOCKHOLM).toInstant()
                "&starts_at=lt.$upper&or=(starts_at.gte.$lower,ends_at.gt.$lower,source.ilike.reminder_persistent*)"
            } else ""
            // App history and the bounded widget query both use stable pagination.
            val pageSize = 500
            buildList {
                var offset = 0
                do {
                    val page = JSONArray(
                        request(
                            "GET",
                            "/rest/v1/calendar_events?select=id,title,starts_at,ends_at,member_id,source,series_id&family_id=eq.${session.id}$dateFilter&order=starts_at.asc,id.asc&limit=$pageSize&offset=$offset",
                            familyCode = session.code,
                        )
                    )
                    repeat(page.length()) { index ->
                        add(parseCalendarEventRow(page.getJSONObject(index)))
                    }
                    offset += page.length()
                } while (page.length() == pageSize)
            }
        }

    /** Fetch just the notification's event; do not rely on an old widget snapshot. */
    internal suspend fun loadHandoffEvent(session: FamilySession, eventId: String): SyncEvent? =
        withContext(Dispatchers.IO) {
            val family = UUID.fromString(session.id).toString()
            val id = UUID.fromString(eventId).toString()
            val rows = JSONArray(request(
                "GET",
                "/rest/v1/calendar_events?select=id,title,starts_at,ends_at,member_id,source,series_id" +
                    "&family_id=eq.$family&id=eq.$id&limit=1",
                familyCode = session.code,
            ))
            if (rows.length() == 1) parseCalendarEventRow(rows.getJSONObject(0)) else null
        }

    private fun parseCalendarEventRow(row: JSONObject): SyncEvent {
        val zoned = OffsetDateTime.parse(row.getString("starts_at")).atZoneSameInstant(STOCKHOLM)
        val ends = if (row.isNull("ends_at")) null else runCatching {
            OffsetDateTime.parse(row.getString("ends_at")).atZoneSameInstant(STOCKHOLM)
        }.getOrNull()
        val source = row.optString("source", "manual")
        val noTime = source.contains("no_time", ignoreCase = true)
        return SyncEvent(
            id = row.getString("id"),
            title = row.getString("title"),
            date = zoned.toLocalDate(),
            time = if (noTime) "" else EVENT_CLOCK.format(zoned),
            memberId = if (row.isNull("member_id")) ALL_FAMILY_MEMBER_ID else row.getString("member_id"),
            source = source,
            endDate = if (noTime) null else ends?.toLocalDate(),
            endTime = if (noTime) null else ends?.let { EVENT_CLOCK.format(it) },
            seriesId = if (row.isNull("series_id")) null else row.getString("series_id"),
        )
    }

    private fun publishSavedCalendarRow(session: FamilySession, row: JSONObject) {
        // The calendar operation already succeeded. A launcher failure must not
        // turn a confirmed save into an apparent failure that the user retries.
        runCatching {
            val event = parseCalendarEventRow(row)
            calendarLocalWrites.saved(session, event)
            WidgetCalendarLocalUpdates.publish(session, event)
        }.onFailure { android.util.Log.w("FamilyCalendar", "Could not render saved activity", it) }
    }

    suspend fun addReminder(
        session: FamilySession,
        title: String,
        date: LocalDate,
        time: String,
        memberId: String?,
        seriesId: String? = null,
        keepUntilRemoved: Boolean = false,
    ) =
        withContext(Dispatchers.IO) {
            val noTime = time.isBlank()
            val parsedTime =
                if (noTime) LocalTime.MIDNIGHT
                else runCatching { LocalTime.parse(time) }.getOrElse { LocalTime.of(18, 0) }
            val startsAt =
                ZonedDateTime.of(date, parsedTime, STOCKHOLM).toOffsetDateTime().toString()
            val body =
                JSONObject()
                    .put("id", UUID.randomUUID().toString())
                    .put("family_id", session.id)
                    .put("title", "🔔 " + title.removePrefix("🔔").trim())
                    .put("starts_at", startsAt)
                    .put(
                        "source",
                        when {
                            keepUntilRemoved && noTime -> "reminder_persistent_no_time"
                            keepUntilRemoved -> "reminder_persistent"
                            noTime -> "reminder_no_time"
                            else -> "reminder"
                        },
                    )
            if (memberId == null || memberId == ALL_FAMILY_MEMBER_ID)
                body.put("member_id", JSONObject.NULL)
            else body.put("member_id", memberId)
            if (seriesId != null) body.put("series_id", seriesId)
            submitOfflineCapableCreation(session, "calendar_events", body)
        }

    suspend fun addEvent(
        session: FamilySession,
        title: String,
        date: LocalDate,
        time: String,
        memberId: String?,
    ) =
        withContext(Dispatchers.IO) {
            val parsedTime = runCatching { LocalTime.parse(time) }.getOrElse { LocalTime.of(18, 0) }
            val startsAt =
                ZonedDateTime.of(date, parsedTime, STOCKHOLM).toOffsetDateTime().toString()
            val body =
                JSONObject()
                    .put("id", UUID.randomUUID().toString())
                    .put("family_id", session.id)
                    .put("title", title)
                    .put("starts_at", startsAt)
                    .put("source", "manual")
            if (memberId == null || memberId == ALL_FAMILY_MEMBER_ID)
                body.put("member_id", JSONObject.NULL)
            else body.put("member_id", memberId)
            submitOfflineCapableCreation(session, "calendar_events", body)
        }

    suspend fun addEvent(
        session: FamilySession,
        title: String,
        date: LocalDate,
        startTime: String,
        endTime: String?,
        memberId: String?,
        seriesId: String? = null,
        source: String = "manual",
    ) =
        withContext(Dispatchers.IO) {
            val noTime = startTime.isBlank()
            val parsedStart =
                if (noTime) LocalTime.MIDNIGHT
                else runCatching { LocalTime.parse(startTime) }.getOrElse { LocalTime.of(18, 0) }
            val starts = ZonedDateTime.of(date, parsedStart, STOCKHOLM)
            val body =
                JSONObject()
                    .put("id", UUID.randomUUID().toString())
                    .put("family_id", session.id)
                    .put("title", title)
                    .put("starts_at", starts.toOffsetDateTime().toString())
                    .put("source", calendarEventSource(
                        if (source == "laundry") CalendarEntryKind.LAUNDRY else CalendarEntryKind.ACTIVITY,
                        !noTime,
                    ))
            val parsedEnd =
                if (noTime) null
                else endTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            if (parsedEnd != null) {
                var ends = ZonedDateTime.of(date, parsedEnd, STOCKHOLM)
                if (!ends.isAfter(starts)) ends = ends.plusDays(1)
                body.put("ends_at", ends.toOffsetDateTime().toString())
            }
            if (memberId == null || memberId == ALL_FAMILY_MEMBER_ID)
                body.put("member_id", JSONObject.NULL)
            else body.put("member_id", memberId)
            if (seriesId != null) body.put("series_id", seriesId)
            submitOfflineCapableCreation(session, "calendar_events", body)
        }

    suspend fun updateEvent(
        session: FamilySession,
        eventId: String,
        title: String,
        date: LocalDate,
        time: String,
        endTime: String?,
        memberId: String?,
        source: String? = null,
        detachSeriesId: Boolean = false,
        expectedSeriesId: String? = null,
    ) =
        withContext(Dispatchers.IO) {
            val noTime = time.isBlank()
            val parsedTime =
                if (noTime) LocalTime.MIDNIGHT
                else runCatching { LocalTime.parse(time) }.getOrElse { LocalTime.of(18, 0) }
            val startsAt = ZonedDateTime.of(date, parsedTime, STOCKHOLM)
            val parsedEnd =
                if (noTime) null
                else endTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            val endsAt = parsedEnd?.let { value ->
                ZonedDateTime.of(
                    if (value.isAfter(parsedTime)) date else date.plusDays(1),
                    value,
                    STOCKHOLM,
                )
            }
            val body =
                JSONObject()
                    .put("title", title)
                    .put("starts_at", startsAt.toOffsetDateTime().toString())
                    .put("updated_at", OffsetDateTime.now().toString())
            if (endsAt == null) body.put("ends_at", JSONObject.NULL)
            else body.put("ends_at", endsAt.toOffsetDateTime().toString())
            if (memberId == null || memberId == ALL_FAMILY_MEMBER_ID)
                body.put("member_id", JSONObject.NULL)
            else body.put("member_id", memberId)
            if (!source.isNullOrBlank()) body.put("source", source)
            if (detachSeriesId) body.put("series_id", JSONObject.NULL)
            val seriesMatch = expectedSeriesId?.let {
                "&series_id=eq.${java.net.URLEncoder.encode(it, StandardCharsets.UTF_8.toString())}"
            }.orEmpty()
            val response = request(
                "PATCH",
                "/rest/v1/calendar_events?id=eq.$eventId&family_id=eq.${session.id}$seriesMatch",
                body,
                session.code,
                preferRepresentation = true,
            )
            val saved = JSONArray(response)
            check(saved.length() == 1) {
                if (expectedSeriesId != null) "Tillfället finns inte längre i serien. Öppna kalendern igen."
                else "Aktiviteten finns inte längre. Öppna kalendern igen."
            }
            publishSavedCalendarRow(session, saved.getJSONObject(0))
        }

    suspend fun updateEventSeriesId(
        session: FamilySession,
        eventId: String,
        seriesId: String?,
    ) =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("series_id", seriesId ?: JSONObject.NULL)
            request(
                "PATCH",
                "/rest/v1/calendar_events?id=eq.$eventId&family_id=eq.${session.id}",
                body,
                session.code,
                preferRepresentation = false,
            )
        }

    /**
     * Restore the exact calendar event IDs after a user taps Undo. Re-inserting
     * the same ID twice is safe; only missing rows are added. This does not
     * overwrite events that another device has already recreated or edited.
     */
    suspend fun restoreRecentlyDeletedEvents(
        session: FamilySession,
        deleted: List<SyncEvent>,
    ): Int = withContext(Dispatchers.IO) {
        val snapshots = deleted.distinctBy { it.id }
        val rows = JSONArray()
        snapshots.forEach { event ->
            val startTime = event.time.takeIf { it.isNotBlank() }
                ?.let { LocalTime.parse(it) } ?: LocalTime.MIDNIGHT
            val start = ZonedDateTime.of(event.date, startTime, STOCKHOLM)
            val row = JSONObject()
                .put("id", event.id)
                .put("family_id", session.id)
                .put("title", event.title)
                .put("starts_at", start.toOffsetDateTime().toString())
                .put("source", event.source)
                .put(
                    "member_id",
                    event.memberId?.takeUnless { it == ALL_FAMILY_MEMBER_ID }
                        ?: JSONObject.NULL,
                )
            event.endTime?.takeIf { it.isNotBlank() }?.let { rawEnd ->
                val endTime = LocalTime.parse(rawEnd)
                val endDate = event.endDate ?: if (endTime.isAfter(startTime)) {
                    event.date
                } else {
                    event.date.plusDays(1)
                }
                row.put(
                    "ends_at",
                    ZonedDateTime.of(endDate, endTime, STOCKHOLM).toOffsetDateTime().toString()
                )
            }
            event.seriesId?.let { row.put("series_id", it) }
            rows.put(row)
        }
        var i = 0
        while (i < rows.length()) {
            val batch = JSONArray()
            val end = minOf(i + 75, rows.length())
            for (index in i until end) batch.put(rows.getJSONObject(index))
            request(
                "POST",
                "/rest/v1/calendar_events?on_conflict=id",
                batch,
                session.code,
                preferRepresentation = false,
                preferExtra = "resolution=ignore-duplicates",
            )
            i = end
        }
        snapshots.size
    }

    private val sportImportLock = Mutex()

    suspend fun importSportAdmin(
        session: FamilySession,
        webcalUrl: String,
        memberId: String?,
    ): SportAdminImportResult = sportImportLock.withLock {
        importSportAdminLocked(session, webcalUrl, memberId)
    }

    private suspend fun importSportAdminLocked(
        session: FamilySession,
        webcalUrl: String,
        memberId: String?,
    ): SportAdminImportResult =
        withContext(Dispatchers.IO) {
            val text = fetchText(webcalUrl.trim())
            val calendar =
                Biweekly.parse(text).first()
                    ?: throw IllegalStateException("Kunde inte läsa SportAdmin-kalendern")

            val now = ZonedDateTime.now(STOCKHOLM)
            val recurrenceWindowStart = Date.from(now.minusMonths(1).toInstant())
            val recurrenceHorizon = Date.from(now.plusMonths(12).toInstant())
            val candidates = linkedMapOf<String, JSONObject>()
            var imported = 0
            var failed = 0
            var firstError: String? = null

            fun recordFailure(message: String) {
                failed++
                if (firstError == null) {
                    firstError = message.take(240)
                }
            }

            for (event in calendar.getEvents()) {
                ensureActive()
                val uid = event.getUid()?.getValue()
                if (uid.isNullOrBlank()) {
                    recordFailure("SportAdmin-händelse saknar UID")
                    continue
                }

                val dateStart = event.getDateStart()
                val startValue = dateStart?.getValue()
                if (dateStart == null || startValue == null) {
                    recordFailure("$uid saknar DTSTART")
                    continue
                }

                val sourceTimeZone =
                    calendar.getTimezoneInfo().getTimezone(dateStart)?.getTimeZone()
                        ?: if (calendar.getTimezoneInfo().isFloating(dateStart)) {
                            TimeZone.getTimeZone(STOCKHOLM.id)
                        } else {
                            TimeZone.getTimeZone("UTC")
                        }

                val title = event.getSummary()?.getValue()?.ifBlank { "SportAdmin" } ?: "SportAdmin"
                val location = event.getLocation()?.getValue()?.takeIf { it.isNotBlank() }
                val endValue = event.getDateEnd()?.getValue()
                val durationMillis = endValue?.time?.minus(startValue.time)?.takeIf { it > 0L }
                val recurrenceRule = event.getRecurrenceRule()

                val occurrences = mutableListOf<Date>()
                try {
                    if (recurrenceRule == null) {
                        occurrences += startValue
                    } else {
                        val iterator = recurrenceRule.getDateIterator(startValue, sourceTimeZone)
                        iterator.advanceTo(recurrenceWindowStart)
                        var generated = 0
                        while (iterator.hasNext()) {
                            val occurrence = iterator.next()
                            if (occurrence.after(recurrenceHorizon)) {
                                break
                            }
                            occurrences += occurrence
                            generated++
                            if (generated >= 10000) {
                                throw IllegalStateException(
                                    "$uid har fler än 10000 återkommande tillfällen"
                                )
                            }
                        }
                    }
                } catch (error: Exception) {
                    recordFailure(error.message ?: "$uid kunde inte expandera RRULE")
                    continue
                }

                for (occurrence in occurrences) {
                    val start =
                        sportAdminDateTime(
                            occurrence,
                            startValue.hasTime(),
                            sourceTimeZone,
                        )
                    val end = durationMillis?.let { millis ->
                        start.plusNanos(millis * 1_000_000L)
                    }
                    val externalId =
                        if (recurrenceRule == null) {
                            uid
                        } else {
                            "$uid:${occurrence.time}"
                        }
                            .take(200)

                    val body =
                        JSONObject()
                            .put("family_id", session.id)
                            .put("title", title)
                            .put("starts_at", start.toOffsetDateTime().toString())
                            .put("source", "sportadmin")
                            .put("external_id", externalId)

                    body.put("ends_at", end?.takeIf { it.isAfter(start) }?.toOffsetDateTime()?.toString() ?: JSONObject.NULL)
                    body.put("member_id", memberId?.takeUnless { it == ALL_FAMILY_MEMBER_ID } ?: JSONObject.NULL)
                    body.put("location", location ?: JSONObject.NULL)
                    candidates[externalId] = body
                }
            }

            if (candidates.isNotEmpty()) {
                val existing = loadSportAdminRows(session)
                val changed = candidates.filter { (id, row) ->
                    val old = existing[id]
                    old == null || !sportAdminEquals(old, row)
                }
                for (batch in changed.values.chunked(40)) {
                    ensureActive()
                    try {
                        request(
                            "POST",
                            "/rest/v1/calendar_events?on_conflict=family_id,source,external_id",
                            JSONArray().apply { batch.forEach { put(it) } },
                            session.code,
                            preferRepresentation = false,
                            preferExtra = "resolution=merge-duplicates",
                        )
                        imported += batch.size
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        failed += batch.size - 1
                        recordFailure(error.message ?: "En grupp SportAdmin-aktiviteter kunde inte importeras")
                    }
                }
            }

            SportAdminImportResult(
                imported = imported,
                failed = failed,
                firstError = firstError,
            )
        }

    private fun loadSportAdminRows(session: FamilySession): Map<String, JSONObject> = buildMap {
        val limit = 500
        var offset = 0
        do {
            val page = JSONArray(request(
                "GET",
                "/rest/v1/calendar_events?family_id=eq.${session.id}&source=eq.sportadmin" +
                    "&select=external_id,title,starts_at,ends_at,member_id,location" +
                    "&order=external_id.asc,id.asc&limit=$limit&offset=$offset",
                familyCode = session.code,
            ))
            repeat(page.length()) { index ->
                val row = page.getJSONObject(index)
                if (!row.isNull("external_id")) put(row.getString("external_id"), row)
            }
            offset += page.length()
        } while (page.length() == limit)
    }

    suspend fun loadShoppingInterestTerms(session: FamilySession): List<String> =
        withContext(Dispatchers.IO) {
            val names = linkedSetOf<String>()
            runCatching {
                val shopping =
                    JSONArray(
                        request(
                            "GET",
                            "/rest/v1/shopping_items?select=name&family_id=eq.${session.id}&order=updated_at.desc&limit=100",
                            familyCode = session.code,
                        )
                    )
                repeat(shopping.length()) { index ->
                    shopping
                        .getJSONObject(index)
                        .optString("name")
                        .trim()
                        .takeIf(String::isNotBlank)
                        ?.let(names::add)
                }
            }
            runCatching {
                val history =
                    JSONArray(
                        request(
                            "GET",
                            "/rest/v1/shopping_history?select=display_name,purchase_count,last_purchased_at&family_id=eq.${session.id}&order=purchase_count.desc,last_purchased_at.desc&limit=100",
                            familyCode = session.code,
                        )
                    )
                repeat(history.length()) { index ->
                    history
                        .getJSONObject(index)
                        .optString("display_name")
                        .trim()
                        .takeIf(String::isNotBlank)
                        ?.let(names::add)
                }
            }
            names.toList()
        }


    /**
     * Exports a family-scoped, portable snapshot. The family access code and device
     * credentials are deliberately excluded. The caller chooses the destination.
     */
    suspend fun exportFamilyBackup(session: FamilySession): String =
        withContext(Dispatchers.IO) {
            val backup = JSONObject()
                .put("format", "familjekalender-backup")
                .put("version", 1)
                .put("family_id", session.id)
                .put("exported_at", OffsetDateTime.now().toString())
            val tables = linkedMapOf(
                "members" to ("family_members" to "id,name,role,color_argb"),
                "events" to ("calendar_events" to "id,title,starts_at,ends_at,member_id,source,series_id,location,description,external_id"),
                "shopping" to ("shopping_items" to "id,name,checked"),
                "todo" to ("todo_items" to "id,title,checked,member_id"),
            )
            tables.forEach { (key, table) ->
                val (name, columns) = table
                val result = request(
                    "GET",
                    "/rest/v1/$name?select=$columns&family_id=eq.${session.id}&order=id.asc",
                    familyCode = session.code,
                )
                backup.put(key, JSONArray(result))
            }
            backup.toString(2)
        }

    data class FamilyRestoreSummary(
        val familyMembers: Int,
        val events: Int,
        val shopping: Int,
        val todos: Int,
    ) {
        val total: Int get() = familyMembers + events + shopping + todos
    }

    /**
     * Same-family restore; insert only absent UUIDs. It never deletes or overwrites newer
     * cloud records. Re-importing the same file is safe and doesn't create duplicates.
     * Import order preserves member foreign-key references.
     */
    suspend fun restoreFamilyBackup(
        session: FamilySession,
        document: String,
    ): FamilyRestoreSummary = withContext(Dispatchers.IO) {
        require(document.length <= 15_000_000) { "Säkerhetskopian är för stor." }
        val backup = JSONObject(document)
        require(backup.optString("format") == "familjekalender-backup" &&
            backup.optInt("version") == 1) { "Filformatet stöds inte." }
        require(backup.optString("family_id") == session.id) {
            "Säkerhetskopian tillhör en annan familj."
        }

        data class BackupTable(val key: String, val table: String, val columns: List<String>)
        val tables = listOf(
            BackupTable("members", "family_members", listOf("id", "name", "role", "color_argb")),
            BackupTable("events", "calendar_events",
                listOf("id", "title", "starts_at", "ends_at", "member_id", "source",
                    "series_id", "location", "description", "external_id")),
            BackupTable("shopping", "shopping_items", listOf("id", "name", "checked")),
            BackupTable("todo", "todo_items", listOf("id", "title", "checked", "member_id")),
        )
        // Validate the complete file before making even the first write.
        val validated = linkedMapOf<String, JSONArray>()
        var totalRows = 0
        tables.forEach { table ->
            val entries = backup.optJSONArray(table.key)
                ?: error("Säkerhetskopian saknar ${table.key}.")
            totalRows += entries.length()
            require(totalRows <= 20_000) { "För många poster i säkerhetskopian." }
            val safeRows = JSONArray()
            for (i in 0 until entries.length()) {
                val input = entries.optJSONObject(i)
                    ?: error("Ogiltig post i ${table.key}.")
                val id = input.optString("id")
                require(runCatching { java.util.UUID.fromString(id) }.isSuccess) {
                    "Ogiltigt post-ID i ${table.key}."
                }
                val row = JSONObject().put("id", id).put("family_id", session.id)
                table.columns.filter { it != "id" }.forEach { column ->
                    if (input.has(column)) row.put(column, input.get(column))
                }
                val requiredName = if (table.key == "members" || table.key == "shopping")
                    "name" else "title"
                require(row.optString(requiredName).isNotBlank()) {
                    "En post i ${table.key} saknar namn."
                }
                if (table.key == "events") {
                    require(row.optString("starts_at").isNotBlank()) {
                        "En kalenderhändelse saknar datum."
                    }
                }
                safeRows.put(row)
            }
            validated[table.table] = safeRows
        }

        validated.forEach { (table, rows) ->
            var index = 0
            while (index < rows.length()) {
                val batch = JSONArray()
                val end = minOf(index + 75, rows.length())
                for (i in index until end) batch.put(rows.getJSONObject(i))
                request(
                    "POST",
                    "/rest/v1/$table?on_conflict=id",
                    batch,
                    session.code,
                    preferRepresentation = false,
                    preferExtra = "resolution=ignore-duplicates",
                )
                index = end
            }
        }

        FamilyRestoreSummary(
            validated.getValue("family_members").length(),
            validated.getValue("calendar_events").length(),
            validated.getValue("shopping_items").length(),
            validated.getValue("todo_items").length(),
        )
    }

    private fun normalizeShoppingName(value: String): String =
        value.lowercase(java.util.Locale("sv", "SE")).replace(Regex("[^a-z0-9åäö]+"), " ").trim()

    private fun sportAdminDateTime(
        date: Date,
        hasTime: Boolean,
        sourceTimeZone: TimeZone,
    ): ZonedDateTime {
        if (hasTime) {
            return Instant.ofEpochMilli(date.time).atZone(STOCKHOLM)
        }

        val sourceDate =
            Instant.ofEpochMilli(date.time).atZone(sourceTimeZone.toZoneId()).toLocalDate()
        return ZonedDateTime.of(sourceDate, LocalTime.NOON, STOCKHOLM)
    }

    private fun fetchText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.instanceFollowRedirects = true
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun familyApiRequest(
        method: String,
        path: String,
        body: JSONObject? = null,
        familyCode: String? = null,
    ): String {
        val connection =
            URL("$SUPABASE_URL/functions/v1/family-api").openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty("apikey", SUPABASE_ANON_KEY)
            connection.setRequestProperty("Authorization", "Bearer $SUPABASE_ANON_KEY")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.doOutput = true

            val payload =
                JSONObject()
                    .put("method", method)
                    .put("path", path)
                    .put("preferRepresentation", true)
            if (body != null) {
                payload.put("body", body)
            }
            if (!familyCode.isNullOrBlank()) {
                payload.put("familyCode", familyCode.uppercase())
            }

            connection.outputStream.use {
                it.write(payload.toString().toByteArray(StandardCharsets.UTF_8))
            }

            val code = connection.responseCode
            val stream =
                if (code in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw SupabaseHttpError(code, text)
            }
            text.ifBlank { "[]" }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Creates only new, client-identified rows. A lost response cannot create a duplicate
     * when WorkManager sends the same UUID again. Server HTTP validation failures are
     * reported to the user, not hidden in the offline queue.
     */
    internal fun submitOfflineCapableCreation(
        session: FamilySession,
        table: String,
        body: JSONObject,
    ) {
        require(table in setOf("calendar_events", "shopping_items", "todo_items"))
        if (OfflineMutationQueue.shouldQueue()) {
            OfflineMutationQueue.enqueue(session, table, body)
            if (table == "calendar_events") publishSavedCalendarRow(session, body)
            return
        }
        try {
            request(
                "POST", "/rest/v1/$table?on_conflict=id", body, session.code,
                preferRepresentation = false, preferExtra = "resolution=ignore-duplicates",
            )
        } catch (networkError: IOException) {
            OfflineMutationQueue.markNetworkFailure()
            OfflineMutationQueue.enqueue(session, table, body)
        }
        if (table == "calendar_events") publishSavedCalendarRow(session, body)
    }

    internal suspend fun replayOfflineCreation(
        session: FamilySession,
        table: String,
        body: JSONObject,
    ) = withContext(Dispatchers.IO) {
        require(table in setOf("calendar_events", "shopping_items", "todo_items"))
        require(body.optString("family_id") == session.id)
        require(runCatching { UUID.fromString(body.optString("id")) }.isSuccess)
        request(
            "POST", "/rest/v1/$table?on_conflict=id", body, session.code,
            preferRepresentation = false, preferExtra = "resolution=ignore-duplicates",
        )
    }

    internal fun request(
        method: String,
        path: String,
        body: Any? = null,
        familyCode: String? = null,
        preferRepresentation: Boolean = true,
        preferExtra: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): String {
        val connection = URL("$SUPABASE_URL$path").openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty("apikey", SUPABASE_ANON_KEY)
            connection.setRequestProperty("Authorization", "Bearer $SUPABASE_ANON_KEY")
            connection.setRequestProperty("Content-Type", "application/json")
            extraHeaders.forEach { (key, value) ->
                require(key == "x-private-device-token") { "Ogiltig extra HTTP-header" }
                connection.setRequestProperty(key, value)
            }
            if (!familyCode.isNullOrBlank()) {
                connection.setRequestProperty("x-family-code", familyCode.uppercase())
            }
            val prefer = buildList {
                if (preferRepresentation) {
                    add("return=representation")
                } else {
                    add("return=minimal")
                }
                if (!preferExtra.isNullOrBlank()) {
                    add(preferExtra)
                }
            }
                .joinToString(",")
            connection.setRequestProperty("Prefer", prefer)
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use {
                    it.write(body.toString().toByteArray(StandardCharsets.UTF_8))
                }
            }
            val code = connection.responseCode
            val stream =
                if (code in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw SupabaseHttpError(code, text)
            }
            text.ifBlank { "[]" }
        } finally {
            connection.disconnect()
        }
    }
}
