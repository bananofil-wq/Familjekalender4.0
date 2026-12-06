package se.familjekalender.app

import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject

internal data class WidgetPickup(val slot: String, val text: String, val assignee: String)

internal fun JSONArray.appendWidgetEvents(
    events: List<SyncEvent>,
    date: LocalDate,
    members: Map<String, SyncMember>,
    handoffs: Map<String, List<EventHandoff>>,
    handoffNames: Map<String, String>,
    previousPickups: Map<String, WidgetPickup>,
    handoffsFailed: Boolean,
    membersFailed: Boolean,
) {
    events.forEach { event ->
        val memberKey = event.memberId ?: ALL_FAMILY_MEMBER_ID
        val who = memberName(memberKey, members)
        val activity = cleanActivityTitle(event.title, event.time, event.endTime, who)
        val laundry = isLaundryEvent(event)
        val reminder = widgetIsReminder(event)
        val birthday = widgetIsBirthday(event)
        val displayActivity = when {
            reminder -> activity.removePrefix("🔔").trimStart()
            birthday -> activity.removePrefix("🌈").trimStart()
            laundry -> activity.removePrefix("🧺").trimStart()
            else -> widgetActivityIcon(activity) + "  " + activity
        }
        val eventHandoffs = handoffs[event.id].orEmpty()
        val confirmed = eventHandoffs.firstOrNull {
            it.task == HandoffTask.PICKUP && it.status(event) == HandoffStatus.ACCEPTED
        }
        val slot = handoffSlot(event)
        val pickup = widgetConfirmedPickup(event, eventHandoffs, handoffNames)
        val prior = previousPickups[event.id]?.takeIf {
            it.slot == slot && !reminder && !birthday && !event.source.contains("privat", true) &&
                (handoffsFailed || (membersFailed && it.assignee == confirmed?.assignee))
        }
        put(
            JSONObject()
                .put("date", date.toString())
                .put("eventId", event.id)
                .put("persistent", isPermanentReminderSource(event.source))
                .put("packingEligible", supportsEventPackingList(event))
                .put("memberKey", memberKey)
                .put("who", who)
                .put("activity", displayActivity)
                .put("laundry", laundry)
                .put("reminder", reminder)
                .put("birthday", birthday)
                .put("color", members[memberKey]?.colorArgb?.toInt() ?: 0xFF69B9F4.toInt())
                .put("time", timeTextOrNull(event).orEmpty())
                .put("endDate", event.endDate?.toString().orEmpty())
                .put("slot", slot)
                .put("pickup", pickup ?: prior?.text.orEmpty())
                .put("pickupAssignee", if (pickup != null) confirmed?.assignee.orEmpty() else prior?.assignee.orEmpty())
        )
    }
}

private fun memberName(memberKey: String, members: Map<String, SyncMember>): String =
    if (memberKey == ALL_FAMILY_MEMBER_ID) {
        "Alla"
    } else {
        members[memberKey]?.name?.takeIf { it.isNotBlank() } ?: "Familj"
    }

private fun timeTextOrNull(event: SyncEvent): String? {
    if (event.time.isBlank()) return null
    // Some older events stored a time range only in the title, not ends_at.
    // Display it in the time column rather than leaving an orphaned "–14:00" in the title.
    val titleRange = Regex("""(\d{1,2}:\d{2})\s*[-–]\s*(\d{1,2}:\d{2})""")
        .find(event.title)
    val inferredEnd = titleRange?.takeIf { match ->
        parseLocalTime(match.groupValues[1]) == parseLocalTime(event.time)
    }?.groupValues?.get(2)
    val ending = event.endTime?.takeIf { it.isNotBlank() } ?: inferredEnd
    return if (ending == null) event.time else "${event.time}–$ending"
}

private fun cleanActivityTitle(
    title: String,
    startTime: String,
    endTime: String?,
    who: String,
): String {
    var cleaned = title.removePrefix("🌈").removePrefix("🧺").trim()
    if (cleaned.startsWith(who, ignoreCase = true)) {
        cleaned = cleaned.drop(who.length).trimStart()
        cleaned = cleaned.trimStart('•', '·', '|', ':', '-', '–').trimStart()
    }
    val ranges =
        buildList {
            endTime
                ?.takeIf { it.isNotBlank() }
                ?.let {
                    add("$startTime–$it")
                    add("$startTime-$it")
                    add("$startTime – $it")
                    add("$startTime - $it")
                }
        }
    ranges.forEach { cleaned = cleaned.replace(it, " ", ignoreCase = true) }
    if (startTime.isNotBlank()) {
        cleaned = cleaned.replace(
            Regex("""(?<!\d)${Regex.escape(startTime)}\s*[-–]\s*\d{1,2}:\d{2}\b"""),
            " ",
        )
        cleaned = cleaned.replace(startTime, " ", ignoreCase = true)
    }
    cleaned =
        cleaned
            .replace("  ", " ")
            .replace("  ", " ")
            .trim()
            .trim('•', '·', '-', '–', '|', ':')
            .trim()
            .replace(Regex("""\s*[·•|]\s*[-–]\s*\d{1,2}:\d{2}\s*$"""), "")
            .trim()
    return cleaned.ifBlank { "Aktivitet" }
}

private fun widgetActivityIcon(title: String): String {
    val value = title.lowercase()
    return when {
        "jobb" in value || "arbete" in value -> "💼"
        "skola" in value || "förskola" in value -> "🎓"
        "träning" in value || "innebandy" in value || "handboll" in value -> "🏃"
        "födelsedag" in value || "kalas" in value -> "🎂"
        else -> "•"
    }
}

private fun parseLocalTime(value: String?): LocalTime? =
    value?.takeIf { it.isNotBlank() }?.let {
        runCatching { LocalTime.parse(it) }.getOrNull()
    }

internal fun widgetParseMinute(value: String?): Int? =
    parseLocalTime(value)?.let { it.hour * 60 + it.minute }

