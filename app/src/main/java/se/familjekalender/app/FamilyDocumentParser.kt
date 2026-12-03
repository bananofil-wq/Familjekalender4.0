package se.familjekalender.app

import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

/** Conservative extraction: date and time must be present in the scanned text. */
internal object FamilyDocumentParser {
    private val months = listOf("januari", "februari", "mars", "april", "maj", "juni",
        "juli", "augusti", "september", "oktober", "november", "december")
    private val iso = Regex("""(?<!\d)\d{4}-\d{2}-\d{2}(?!\d)""")
    private val swedish = Regex("""(?<!\d)(\d{1,2})\s+(${months.joinToString("|")})\s+(\d{4})(?!\d)""", RegexOption.IGNORE_CASE)
    private val numeric = Regex("""(?<!\d)(\d{1,2})[/.](\d{1,2})[/.](\d{4})(?!\d)""")
    private val clock = Regex("""(?<!\d)([01]?\d|2[0-3]):([0-5]\d)(?!\d)""")

    internal fun drafts(text: String): List<FamilyIntelligenceDraft> {
        val lines = text.take(12_000).lines().map { it.trim() }.filter { it.isNotBlank() }
        val candidates = mutableListOf<FamilyIntelligenceDraft>()
        lines.forEachIndexed { index, line ->
            val matches = iso.findAll(line).map { m -> m to runCatching { LocalDate.parse(m.value) }.getOrNull() }.toList() +
                swedish.findAll(line).map { m -> m to runCatching {
                    LocalDate.of(m.groupValues[3].toInt(), months.indexOf(m.groupValues[2].lowercase(Locale.ROOT)) + 1, m.groupValues[1].toInt())
                }.getOrNull() }.toList() +
                numeric.findAll(line).map { m -> m to runCatching {
                    LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                }.getOrNull() }.toList()
            // Never guess which of multiple dates belong to the same event.
            if (matches.size != 1) return@forEachIndexed
            val (match, date) = matches.single()
            if (date == null) return@forEachIndexed
            val withoutDate = line.removeRange(match.range)
            val times = clock.findAll(withoutDate).map { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.toList()
            val title = clock.replace(withoutDate, "").replace(Regex("""\b(kl|klockan|datum)\b\.?""", RegexOption.IGNORE_CASE), "")
                .trim(' ', ':', '-', '–', '·', ',', '.')
                .ifBlank { lines.getOrNull(index - 1)?.takeIf { previous ->
                    !iso.containsMatchIn(previous) && !swedish.containsMatchIn(previous) && !numeric.containsMatchIn(previous) && !clock.containsMatchIn(previous)
                }.orEmpty() }
                .ifBlank { "Aktivitet från bild" }.take(150)
            // More than two times or backwards time ranges need manual review.
            val start = times.firstOrNull().takeIf { times.size in 1..2 }
            val end = times.getOrNull(1)?.takeIf { start != null && it > start && times.size == 2 }
            candidates.add(FamilyIntelligenceDraft(title, date, start, end))
        }
        return candidates.distinct().take(30)
    }
}
