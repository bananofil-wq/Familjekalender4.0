package se.familjekalender.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
internal fun FamilyIntelligenceDialog(
    events: List<SyncEvent>,
    members: List<SyncMember>,
    shopping: List<SyncShoppingItem>,
    loadedFromNetwork: Boolean,
    onDismiss: () -> Unit,
    onDraft: (FamilyIntelligenceDraft) -> Unit,
) {
    val today by produceState(LocalDate.now()) {
        while (true) {
            value = LocalDate.now()
            kotlinx.coroutines.delay(30_000L)
        }
    }
    val report = remember(events, members, today) { FamilyIntelligenceEngine.report(events, members, today) }
    var question by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    val reply = remember(submitted, events, members, shopping, today) {
        submitted.takeIf { it.isNotBlank() }?.let {
            FamilyIntelligenceEngine.answer(it, events, members, shopping, today)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
        title = { Text("Familje-AI") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 510.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Lokal familjeassistent · regelbaserad första version",
                    style = MaterialTheme.typography.labelMedium)
                Text(if (loadedFromNetwork) "Utgår från inlästa familjeuppgifter. Kalendern kan sakna aktiviteter."
                    else "Utgår från senast sparade uppgifter, om de finns. Informationen kan vara ofullständig.",
                    style = MaterialTheme.typography.bodySmall)
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Kommande 7 dagar", style = MaterialTheme.typography.titleMedium)
                        Text("${report.activityCount} aktiviteter · ${report.conflictCount} upptäckta krockar")
                        Text("${report.quietDays.size} dagar utan registrerade aktiviteter")
                        Text("Inga privata påminnelser läses. Restid kontrolleras inte mot karta.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("Smarta insikter", style = MaterialTheme.typography.titleMedium)
                if (report.insights.isEmpty()) Text("Inga automatiska insikter utifrån inlästa uppgifter.")
                report.insights.take(12).forEach { insight ->
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Text(insight, Modifier.padding(12.dp))
                    }
                }
                if (report.insights.size > 12) Text("Fråga om krockrisker för att se fler.")
                Text("Fråga familjeassistenten", style = MaterialTheme.typography.titleMedium)
                listOf("Vad händer idag?", "Vad händer imorgon?", "Hur ser veckan ut?",
                    "Finns det krockrisker?", "Vad behöver vi förbereda?", "När finns familjetid?",
                    "Vad behöver vi handla?").forEach { prompt ->
                    OutlinedButton(onClick = { submitted = prompt }, modifier = Modifier.fillMaxWidth()) {
                        Text(prompt)
                    }
                }
                OutlinedTextField(
                    value = question, onValueChange = { question = it.take(300) },
                    label = { Text("Egen fråga eller aktivitet") },
                    placeholder = { Text("Lägg till simning imorgon") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                )
                Button(onClick = { submitted = question.trim() }, enabled = question.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()) { Text("Fråga") }
                reply?.let {
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(submitted, style = MaterialTheme.typography.titleSmall)
                            Text(it.text)
                            it.draft?.let { draft ->
                                Button(onClick = { onDraft(draft) }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Granska i kalendern")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Stäng") } },
    )
}
