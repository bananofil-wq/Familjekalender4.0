package se.familjekalender.app

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class FamilyMealSuggestion(val date: LocalDate, val meal: String, val minutes: Int, val ingredients: List<String>)

internal object FamilyPlanningInsights {
    private val locale = Locale("sv", "SE")
    private val dateFormat = DateTimeFormatter.ofPattern("EEEE d MMM", locale)
    private fun shared(events: List<SyncEvent>) = events.filterNot {
        it.source.contains("private", true) || it.source.contains("privat", true)
    }.distinctBy { it.id }
    private fun reminder(e: SyncEvent) = e.source.contains("reminder", true) || e.title.trimStart().startsWith("🔔")
    private fun birthday(e: SyncEvent) = e.source.contains("birthday", true) ||
        e.source.contains("födelsedag", true) || e.title.trimStart().startsWith("🌈") || e.title.contains("födelsedag", true)
    private fun activity(e: SyncEvent) = !reminder(e) && !birthday(e)
    private fun lastDay(e: SyncEvent): LocalDate {
        val start = runCatching { LocalTime.parse(e.time) }.getOrNull()
        val end = e.endTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        return e.endDate?.takeUnless { it.isBefore(e.date) }
            ?: if (start != null && end != null && end <= start) e.date.plusDays(1) else e.date
    }
    private fun onDay(e: SyncEvent, date: LocalDate) = !date.isBefore(e.date) && !date.isAfter(lastDay(e))
    private fun relevant(e: SyncEvent, memberId: String?) = memberId == null ||
        e.memberId == memberId || e.memberId == null || e.memberId == ALL_FAMILY_MEMBER_ID

    internal fun dailyReport(events: List<SyncEvent>, member: SyncMember?, today: LocalDate): String {
        val rows = shared(events).filter { relevant(it, member?.id) }
        val schedule = rows.filter { onDay(it, today) }.sortedWith(compareBy<SyncEvent> { it.time.isBlank() }.thenBy { it.time })
        val heading = member?.let { "Dagens översikt för ${it.name}" } ?: "Familjens dag"
        return buildString {
            append(heading).append(" · ").append(today.format(dateFormat))
            if (schedule.isEmpty()) append("\nInget registrerat idag.")
            else schedule.forEach { e ->
                append("\n• ").append(e.time.ifBlank { "Ingen tid" })
                e.endTime?.takeIf { e.time.isNotBlank() && it.isNotBlank() }?.let { append("–").append(it) }
                append(" · ").append(e.title)
            }
            val prep = FamilyIntelligenceEngine.preparation(rows, today.plusDays(1))
            if (prep.isNotEmpty()) append("\n\nInför imorgon:\n").append(prep.joinToString("\n"))
        }
    }

    internal fun routineSuggestions(events: List<SyncEvent>, members: List<SyncMember>, today: LocalDate): List<String> {
        val clean = shared(events).filter(::activity)
        val history = clean.filter { !it.date.isBefore(today.minusDays(42)) && it.date.isBefore(today) }
        return history.groupBy { Triple(it.title.trim().lowercase(locale), it.memberId, it.date.dayOfWeek) }
            .values.mapNotNull { group ->
                val latest = group.maxByOrNull { it.date } ?: return@mapNotNull null
                val count = group.map { it.date }.distinct().size
                if (count < 3 || latest.date.isBefore(today.minusDays(14))) return@mapNotNull null
                var next = latest.date.plusWeeks(1)
                while (next.isBefore(today)) next = next.plusWeeks(1)
                if (clean.any { it.date == next && it.memberId == latest.memberId &&
                            it.title.trim().equals(latest.title.trim(), true) }) return@mapNotNull null
                val name = members.firstOrNull { it.id == latest.memberId }?.name
                "${latest.title}${name?.let { " · $it" } ?: ""}: registrerad $count gånger på samma veckodag de senaste sex veckorna. Kontrollera om ${next.format(dateFormat)} ska bokas."
            }.distinct().sorted().take(10)
    }

    internal fun responsibility(events: List<SyncEvent>, members: List<SyncMember>, date: LocalDate, start: LocalTime): String {
        // Only explicit adult roles qualify; never infer adulthood from a name.
        val adultRoles = setOf("mamma", "pappa", "förälder", "vuxen", "mor", "far", "adult", "parent", "mormor", "morfar", "farmor", "farfar")
        val adults = members.filter { it.id != ALL_FAMILY_MEMBER_ID && it.role.trim().lowercase(locale) in adultRoles }
        if (adults.isEmpty()) return "Inga familjemedlemmar med en känd vuxenroll. Ange roller i familjeinställningarna."
        val from = date.atTime(start)
        val until = from.plusMinutes(45)
        val rows = shared(events).filter(::activity)
        val statuses = adults.map { member ->
            var busy = false
            var uncertain = false
            rows.filter { relevant(it, member.id) &&
                !it.date.isAfter(until.toLocalDate()) && !lastDay(it).isBefore(date) }.forEach { event ->
                val begins = runCatching { LocalTime.parse(event.time) }.getOrNull()
                val ends = event.endTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                if (begins == null || ends == null) {
                    uncertain = true
                } else {
                    val eventFrom = event.date.atTime(begins)
                    val eventUntil = lastDay(event).atTime(ends)
                    if (eventUntil <= eventFrom) uncertain = true
                    else if (eventFrom < until && eventUntil > from) busy = true
                }
            }
            member.name + ": " + when {
                busy -> "bokad under tidsfönstret"
                uncertain -> "osäkert – en aktivitet saknar fullständig tid"
                else -> "möjlig, ingen registrerad krock"
            }
        }
        return "Förslag för ${date.format(dateFormat)} kl. $start (45 min). Kontrollera restid, arbete och faktisk tillgänglighet. Ingen tilldelas automatiskt.\n\n" + statuses.joinToString("\n")
    }

    internal fun responsibilityQuestion(question: String, events: List<SyncEvent>, members: List<SyncMember>, today: LocalDate): String {
        val match = Regex("""^vem kan (?:hämta|lämna|handla|tvätta|hjälpa till) (idag|i dag|imorgon|i morgon|\d{4}-\d{2}-\d{2}) kl(?:\.|ockan)?\s*(\d{1,2}:\d{2})\??$""",
            RegexOption.IGNORE_CASE).matchEntire(question.trim())
            ?: return "Ange dag och klockslag, t.ex. Vem kan hämta imorgon kl 17:00?"
        val date = when (match.groupValues[1].lowercase(locale)) {
            "idag", "i dag" -> today
            "imorgon", "i morgon" -> today.plusDays(1)
            else -> runCatching { LocalDate.parse(match.groupValues[1]) }.getOrNull()
        } ?: return "Datumet är inte giltigt."
        val start = runCatching { LocalTime.parse(match.groupValues[2].padStart(5, '0')) }.getOrNull()
            ?: return "Klockslaget är inte giltigt."
        return responsibility(events, members, date, start)
    }

    internal fun menu(events: List<SyncEvent>, today: LocalDate): List<FamilyMealSuggestion> {
        data class Recipe(val title: String, val minutes: Int, val ingredients: List<String>)
        val quick = listOf(
            Recipe("Pasta med tomatsås och bönor", 15, listOf("Pasta", "Krossade tomater", "Vita bönor")),
            Recipe("Omelett med bröd och grönsaker", 15, listOf("Ägg", "Bröd", "Tomater")),
            Recipe("Wraps med hummus och grönsaker", 15, listOf("Tortillabröd", "Hummus", "Gurka", "Paprika")),
        )
        val regular = listOf(
            Recipe("Ugnslax med potatis", 35, listOf("Lax", "Potatis", "Citron", "Broccoli")),
            Recipe("Linsgryta med ris", 30, listOf("Röda linser", "Ris", "Krossade tomater", "Morötter")),
            Recipe("Kyckling i ugn med rotfrukter", 40, listOf("Kyckling", "Potatis", "Morötter")),
            Recipe("Vegetarisk tacos", 25, listOf("Tortillabröd", "Svarta bönor", "Majs", "Sallad")),
        )
        val clean = shared(events).filter(::activity)
        var fastIndex = 0
        var regularIndex = 0
        return (0L..6L).map { offset ->
            val date = today.plusDays(offset)
            val dayEvents = clean.filter { onDay(it, date) }
            val busy = dayEvents.size >= 3 || dayEvents.any { e ->
                val start = runCatching { LocalTime.parse(e.time) }.getOrNull()
                e.date == date && start != null && start >= LocalTime.of(16, 0) && start < LocalTime.of(20, 0)
            }
            val recipe = if (busy) quick[fastIndex++ % quick.size] else regular[regularIndex++ % regular.size]
            FamilyMealSuggestion(date, recipe.title, recipe.minutes, recipe.ingredients)
        }
    }

    internal fun menuText(events: List<SyncEvent>, today: LocalDate): String = buildString {
        append("Middagsförslag utifrån kalenderns belastning. Kontrollera allergier, portioner och budget. Tider är uppskattningar.")
        menu(events, today).forEach {
            append("\n\n").append(it.date.format(dateFormat)).append(": ").append(it.meal)
                .append(" · ca ").append(it.minutes).append(" min")
            append("\nAtt kontrollera hemma: ").append(it.ingredients.joinToString(", "))
        }
    }
}
