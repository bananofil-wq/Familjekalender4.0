package se.familjekalender.app

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object FamilyEventSharing {
    private val dateFormat = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("sv-SE"))
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

    // Fail closed on reminders, birthdays and imported calendars that may carry private titles.
    fun canShare(event: SyncEvent): Boolean =
        event.source.trim().lowercase(Locale.ROOT) in setOf("manual", "manual_no_time", "laundry", "laundry_no_time") &&
            event.title.trimStart().let { it.isNotBlank() && !it.startsWith("🔔") && !it.startsWith("🌈") }

    fun text(event: SyncEvent, place: String = "", extra: String = ""): String? {
        if (!canShare(event)) return null
        val title = event.title.trim().replace(Regex("\\s+"), " ")
        val start = if (event.source.trim().endsWith("_no_time", ignoreCase = true)) null else parseTime(event.time)
        val end = start?.let { parseTime(event.endTime) }
        val endDate = event.endDate?.takeUnless { it.isBefore(event.date) } ?: event.date
        val dates = dateText(event.date, endDate, start, end)

        return buildList {
            add(title)
            add("När: $dates")
            place.trim().takeIf { it.isNotBlank() }?.let { add("Plats: $it") }
            extra.trim().takeIf { it.isNotBlank() }?.let { add("Info: $it") }
        }.joinToString("\n")
    }

    private fun dateText(date: LocalDate, endDate: LocalDate, start: LocalTime?, end: LocalTime?): String {
        val first = date.format(dateFormat)
        val startText = start?.format(timeFormat)
        val endText = end?.format(timeFormat)
        return when {
            endDate != date -> {
                val last = endDate.format(dateFormat)
                val from = if (startText == null) first else "$first kl. $startText"
                val until = if (endText == null) last else "$last kl. $endText"
                "$from till $until"
            }
            startText == null -> first
            start != null && end != null && end.isAfter(start) -> "$first kl. $startText–$endText"
            else -> "$first kl. $startText"
        }
    }

    private fun parseTime(value: String?): LocalTime? =
        value?.trim()?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
}

/** Sharing takes an explicit tap after the user previews the exact text. Never shares the series. */
@Composable
internal fun FamilyEventShareAction(event: SyncEvent) {
    if (!FamilyEventSharing.canShare(event)) return

    val context = LocalContext.current
    var showPreview by remember(event) { mutableStateOf(false) }
    var place by remember(event) { mutableStateOf("") }
    var extra by remember(event) { mutableStateOf("") }
    var error by remember(event) { mutableStateOf<String?>(null) }

    OutlinedButton(
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            place = ""
            extra = ""
            error = null
            showPreview = true
        },
    ) { Text("Dela aktiviteten…") }

    if (showPreview) {
        val sharedText = FamilyEventSharing.text(event, place, extra) ?: return
        AlertDialog(
            onDismissRequest = { showPreview = false },
            title = { Text("Dela en aktivitet") },
            text = {
                Column(
                    Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Bara texten i förhandsgranskningen delas. Om aktiviteten ändras senare uppdateras inte meddelandet.")
                    OutlinedTextField(
                        value = place,
                        onValueChange = { place = it.filterNot(Char::isISOControl).take(160) },
                        label = { Text("Plats (valfritt)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = extra,
                        onValueChange = { extra = it.take(280) },
                        label = { Text("Extra information (valfritt)") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Det här delas", style = MaterialTheme.typography.labelLarge)
                    Text(sharedText)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, sharedText)
                    }
                    try {
                        context.startActivity(Intent.createChooser(send, "Dela aktiviteten"))
                        showPreview = false
                    } catch (_: ActivityNotFoundException) {
                        error = "Ingen app kunde öppnas för att dela aktiviteten."
                    }
                }) { Text("Välj app") }
            },
            dismissButton = { TextButton(onClick = { showPreview = false }) { Text("Avbryt") } },
        )
    }
}
