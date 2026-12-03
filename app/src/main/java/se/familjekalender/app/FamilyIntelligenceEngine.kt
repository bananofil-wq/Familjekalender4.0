package se.familjekalender.app

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class FamilyIntelligenceDraft(val title: String, val date: LocalDate, val start: LocalTime? = null, val end: LocalTime? = null)
internal data class FamilyIntelligenceReply(val text: String, val draft: FamilyIntelligenceDraft? = null)
internal data class FamilyIntelligenceReport(
    val activityCount: Int,
    val conflictCount: Int,
    val quietDays: List<LocalDate>,
    val insights: List<String>,
)

internal object FamilyIntelligenceEngine {
    private val locale = Locale("sv", "SE")
    private val dayFormat = DateTimeFormatter.ofPattern("EEEE d MMM", locale)
    private fun day(date: LocalDate) = date.format(dayFormat)
    private fun isReminder(e: SyncEvent) =
        e.source.contains("reminder", true) || e.title.trimStart().startsWith("🔔")
    private fun isBirthday(e: SyncEvent) =
        e.source.contains("birthday", true) || e.title.trimStart().startsWith("🌈") ||
            e.title.contains("födelsedag", true)
    // The caller supplies only shared calendar rows, never the encrypted private inbox.
    private fun shared(events: List<SyncEvent>) = events.filterNot {
        it.source.contains("private", true) || it.source.contains("privat", true)
    }.distinctBy { it.id }
    private fun activity(e: SyncEvent) = !isReminder(e) && !isBirthday(e)
    private fun time(value: String?) = value?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    private fun endDate(e: SyncEvent): LocalDate {
        val start = time(e.time)
        val end = time(e.endTime)
        return e.endDate?.takeUnless { it.isBefore(e.date) }
            ?: if (start != null && end != null && end <= start) e.date.plusDays(1) else e.date
    }
    private fun overlapsDay(e: SyncEvent, date: LocalDate) =
        !e.date.isAfter(date) && !endDate(e).isBefore(date)
    private fun forMember(e: SyncEvent, id: String) =
        e.memberId == id || e.memberId == null || e.memberId == ALL_FAMILY_MEMBER_ID
    private fun eventLabel(e: SyncEvent, members: List<SyncMember>) =
        listOf(e.time.takeIf { it.isNotBlank() }, e.title,
            members.firstOrNull { it.id == e.memberId }?.name).filterNotNull().joinToString(" · ")

    internal fun shortGaps(events: List<SyncEvent>, members: List<SyncMember>, date: LocalDate): List<String> {
        val timed = shared(events).filter { activity(it) && it.date == date && endDate(it) == date }
        val risks = linkedSetOf<String>()
        members.filter { it.id != ALL_FAMILY_MEMBER_ID }.forEach { member ->
            val relevant = timed.filter { forMember(it, member.id) }.sortedBy { time(it.time) ?: LocalTime.MAX }
            relevant.zipWithNext().forEach { (first, next) ->
                val firstStart = time(first.time) ?: return@forEach
                val firstEnd = time(first.endTime) ?: return@forEach
                val nextStart = time(next.time) ?: return@forEach
                if (firstEnd <= firstStart) return@forEach
                val gap = java.time.Duration.between(firstEnd, nextStart).toMinutes()
                if (gap in 0..29) risks.add("${member.name}: bara $gap min mellan ${first.title} och ${next.title}. Kontrollera restid.")
            }
        }
        return risks.toList()
    }

    internal fun preparation(events: List<SyncEvent>, tomorrow: LocalDate): List<String> =
        shared(events).filter { activity(it) && it.date == tomorrow }.mapNotNull { e ->
            val title = e.title.lowercase(locale)
            val suggestion = when {
                "simning" in title || "simskola" in title -> "Packa badkläder och handduk."
                "innebandy" in title -> "Kontrollera klubba, skor och vattenflaska."
                "handboll" in title || "fotboll" in title || "träning" in title -> "Förbered träningskläder och vattenflaska."
                "utflykt" in title -> "Kontrollera packning och eventuell matsäck."
                "kalas" in title -> "Kontrollera tid, plats och eventuell present."
                else -> null
            }
            suggestion?.let { "${e.title} imorgon: $it" }
        }.distinct()

    internal fun report(events: List<SyncEvent>, members: List<SyncMember>, today: LocalDate): FamilyIntelligenceReport {
        val days = (0L..6L).map { today.plusDays(it) }
        val clean = shared(events)
        val activities = clean.filter { activity(it) && days.any { d -> overlapsDay(it, d) } }
        val conflicts = days.flatMap { analyzeCalendarConflicts(activities, members, it) }
        val gaps = days.flatMap { date -> shortGaps(activities, members, date).map { "${day(date)}: $it" } }
        val insights = conflicts.map { "${day(it.date)}: ${it.message}" } + gaps +
            preparation(clean, today.plusDays(1)) +
            days.filter { d -> activities.count { overlapsDay(it, d) } >= 3 }
                .map { "${day(it)} har minst tre aktiviteter. Förbered gärna dagen i förväg." }
        return FamilyIntelligenceReport(
            activities.size, conflicts.size,
            days.filter { d -> clean.none { !isReminder(it) && overlapsDay(it, d) } },
            insights.distinct(),
        )
    }

    private fun draft(question: String, today: LocalDate): FamilyIntelligenceDraft? {
        // Deliberately narrow grammar. More complex commands must not silently lose details.
        val match = Regex("""^lägg till (.+?) (idag|i dag|imorgon|i morgon|\d{4}-\d{2}-\d{2})[.!]?$""",
            RegexOption.IGNORE_CASE).matchEntire(question.trim()) ?: return null
        val title = match.groupValues[1].trim()
        if (title.isBlank() || title.length > 150 ||
            Regex("""\b(varje|påminn|klockan|kl\.?|återkommande|tilldel[a-zåäö]*|för)\b|\d{1,2}[:.]\d{2}""",
                RegexOption.IGNORE_CASE).containsMatchIn(title)) return null
        val date = when (match.groupValues[2].lowercase(locale)) {
            "idag", "i dag" -> today
            "imorgon", "i morgon" -> today.plusDays(1)
            else -> runCatching { LocalDate.parse(match.groupValues[2]) }.getOrNull() ?: return null
        }
        return FamilyIntelligenceDraft(title, date)
    }

    internal fun answer(question: String, events: List<SyncEvent>, members: List<SyncMember>,
                        shopping: List<SyncShoppingItem>, today: LocalDate, deviceMemberId: String? = null): FamilyIntelligenceReply {
        val q = question.trim().lowercase(locale)
        val clean = shared(events)
        draft(question, today)?.let {
            return FamilyIntelligenceReply("Förslag: ${it.title}, ${day(it.date)}. Välj tid och person i kalenderns formulär. Inget sparas utan ditt godkännande.", it)
        }
        if (q.startsWith("lägg till") || q.startsWith("påminn"))
            return FamilyIntelligenceReply("Jag kan förbereda enkla aktiviteter, t.ex. Lägg till simning imorgon. För återkommande aktiviteter och påminnelser, använd kalenderns vanliga formulär.")
        if (q.startsWith("vem kan")) return FamilyIntelligenceReply(FamilyPlanningInsights.responsibilityQuestion(question, clean, members, today))
        if ("inköp" in q || "handla" in q || "inköpslista" in q) {
            val items = shopping.filterNot { it.checked }.map { it.name }
            return FamilyIntelligenceReply(if (items.isEmpty()) "Inga oavklarade inköp i den inlästa listan." else items.joinToString("\n") { "• $it" })
        }
        if ("dagsrapport" in q || "morgonrapport" in q || "min dag" == q) {
            val person = members.firstOrNull { it.id == deviceMemberId && it.id != ALL_FAMILY_MEMBER_ID }
            return FamilyIntelligenceReply(FamilyPlanningInsights.dailyReport(clean, person, today))
        }
        if ("veckomeny" in q || "middag" in q || "matplan" in q)
            return FamilyIntelligenceReply(FamilyPlanningInsights.menuText(clean, today))
        if ("rutin" in q || "vanor" in q) {
            val patterns = FamilyPlanningInsights.routineSuggestions(clean, members, today)
            return FamilyIntelligenceReply(if (patterns.isEmpty()) "Inga saknade veckorutiner upptäcktes i den inlästa historiken. Minst tre registrerade tillfällen behövs."
                else "Möjliga rutiner – kontrollera innan du bokar:\n\n" + patterns.joinToString("\n\n"))
        }
        val report = report(clean, members, today)
        if ("krock" in q || "restid" in q || "stress" in q)
            return FamilyIntelligenceReply(report.insights.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
                ?: "Inga risker upptäcktes de närmaste sju dagarna. Restid och aktiviteter utan sluttid kan inte bedömas säkert.")
        if ("ledig" in q || "familjetid" in q)
            return FamilyIntelligenceReply(if (report.quietDays.isEmpty()) "Ingen helt tom dag i den inlästa kalendern de närmaste sju dagarna."
            else "Dagar utan registrerade aktiviteter (inte garanterad ledighet):\n" + report.quietDays.joinToString("\n") { day(it) })
        if ("förbered" in q || "packa" in q)
            return FamilyIntelligenceReply(preparation(clean, today.plusDays(1)).takeIf { it.isNotEmpty() }?.joinToString("\n")
                ?: "Inga automatiska packningsförslag för morgondagen.")
        val dates = when {
            "imorgon" in q || "i morgon" in q -> listOf(today.plusDays(1))
            "idag" in q || "i dag" in q -> listOf(today)
            "vecka" in q || "sju dagar" in q -> (0L..6L).map { today.plusDays(it) }
            else -> return FamilyIntelligenceReply("Jag kan visa dagens och morgondagens schema, de närmaste sju dagarna, krockrisker, inköp, tomma dagar, packningsförslag, dagsrapport, rutiner och veckomeny. Prova en av snabbfrågorna.")
        }
        val lines = dates.map { date ->
            val rows = clean.filter { overlapsDay(it, date) && (!isReminder(it) || it.date == date) }.sortedBy { it.time }
            "${day(date)}\n" + if (rows.isEmpty()) "Inget registrerat." else rows.joinToString("\n") { "• ${eventLabel(it, members)}" }
        }
        return FamilyIntelligenceReply(lines.joinToString("\n\n"))
    }
}
