package se.familjekalender.app

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.provider.Settings
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.launch

@Composable
internal fun FamilyIntelligenceDialog(
    events: List<SyncEvent>,
    members: List<SyncMember>,
    shopping: List<SyncShoppingItem>,
    loadedFromNetwork: Boolean,
    deviceMemberId: String? = null,
    onDismiss: () -> Unit,
    onDraft: (FamilyIntelligenceDraft) -> Unit,
    onAddGroceries: suspend (List<String>) -> String,
) {
    val today by produceState(LocalDate.now()) {
        while (true) {
            value = LocalDate.now()
            kotlinx.coroutines.delay(30_000L)
        }
    }
    val report = remember(events, members, today) { FamilyIntelligenceEngine.report(events, members, today) }
    val context = LocalContext.current
    var morningEnabled by remember { mutableStateOf(FamilyMorningBrief.enabled(context)) }
    var widgetAiEnabled by remember { mutableStateOf(FamilyWidgetIntelligence.enabled(context)) }
    val mealScope = rememberCoroutineScope()
    var groceryPreview by remember { mutableStateOf<List<String>?>(null) }
    var groceryBusy by remember { mutableStateOf(false) }
    var groceryStatus by remember { mutableStateOf("") }
    var question by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var voiceMessage by remember { mutableStateOf("") }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val recognized = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            if (recognized != null) {
                question = recognized.take(300)
                voiceMessage = "Kontrollera texten och tryck på Fråga."
            } else voiceMessage = "Inget tal kunde tolkas. Försök igen eller skriv frågan."
        }
    }
    val reply = remember(submitted, events, members, shopping, today, deviceMemberId) {
        submitted.takeIf { it.isNotBlank() }?.let {
            FamilyIntelligenceEngine.answer(it, events, members, shopping, today, deviceMemberId)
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
                Text("Lokal familjeassistent · smart planering",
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
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Morgonpåminnelse", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("På denna telefon", modifier = Modifier.weight(1f))
                            Switch(checked = morningEnabled, enabled = FamilyMorningBrief.available(context),
                                onCheckedChange = {
                                    FamilyMorningBrief.setEnabled(context, it)
                                    morningEnabled = it
                                })
                        }
                        Text("En avisering mellan 07 och 11, när Android tillåter bakgrundsarbete. Inga kalenderuppgifter visas på låsskärmen.",
                            style = MaterialTheme.typography.bodySmall)
                        if (!FamilyMorningBrief.available(context)) Text("Välj vem som använder telefonen först.")
                        if (!FamilyMorningBrief.notificationsAllowed(context)) {
                            Text("Aviseringar är avstängda i Android.", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }) }
                            }) { Text("Öppna aviseringsinställningar") }
                        }
                    }
                }
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("AI-insikter i widgeten", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Visa tips längst ner", modifier = Modifier.weight(1f))
                            Switch(checked = widgetAiEnabled, enabled = FamilyWidgetIntelligence.available(context),
                                onCheckedChange = {
                                    FamilyWidgetIntelligence.setEnabled(context, it)
                                    widgetAiEnabled = it
                                })
                        }
                        Text("Frivillig rad med generella packnings- och planeringstips från sparade aktiviteter. Din vanliga widget behåller sitt utseende när raden är avstängd.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                FamilyDocumentScan(onDraft = onDraft)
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
                    "Vad behöver vi handla?", "Min dagsrapport", "Föreslå veckomeny", "Upptäck rutiner", "Vem kan hämta imorgon kl 17:00?").forEach { prompt ->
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        voiceMessage = ""
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "sv-SE")
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Fråga Familje-AI")
                        }
                        runCatching { voiceLauncher.launch(intent) }.onFailure {
                            voiceMessage = "Röstinmatning saknas på enheten. Skriv frågan i stället."
                        }
                    }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Mic, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Prata")
                    }
                    Button(onClick = { submitted = question.trim() }, enabled = question.isNotBlank(),
                        modifier = Modifier.weight(1f)) { Text("Fråga") }
                }
                Text("Röstinmatning använder telefonens taligenkänning, som kan behöva internet. Texten skickas inte automatiskt.",
                    style = MaterialTheme.typography.bodySmall)
                if (voiceMessage.isNotBlank()) Text(voiceMessage, style = MaterialTheme.typography.bodySmall)
                reply?.let {
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(submitted, style = MaterialTheme.typography.titleSmall)
                            Text(it.text)
                            if (submitted.contains("veckomeny", true) || submitted.contains("middag", true) || submitted.contains("matplan", true)) {
                                OutlinedButton(onClick = {
                                    val existing = shopping.filterNot { item -> item.checked }
                                        .map { item -> SmartShoppingCatalog.normalized(item.name) }.toSet()
                                    groceryPreview = FamilyPlanningInsights.menu(events, today).flatMap { meal -> meal.ingredients }
                                        .distinctBy { name -> SmartShoppingCatalog.normalized(name) }
                                        .filterNot { name -> SmartShoppingCatalog.normalized(name) in existing }
                                    groceryStatus = ""
                                }, enabled = !groceryBusy, modifier = Modifier.fillMaxWidth()) { Text("Granska inköp till veckomenyn") }
                            }
                            it.draft?.let { draft ->
                                Button(onClick = { onDraft(draft) }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Granska i kalendern")
                                }
                            }
                        }
                    }
                }
                groceryPreview?.let { proposed ->
                    var selected by remember(proposed) { mutableStateOf(proposed.toSet()) }
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Inköp från veckomenyn", style = MaterialTheme.typography.titleMedium)
                            Text("Bocka ur det som redan finns hemma. Inga mängder eller priser har beräknats.")
                            if (proposed.isEmpty()) Text("Alla föreslagna ingredienser finns redan i inköpslistan.")
                            proposed.forEach { name ->
                                Row {
                                    Checkbox(checked = name in selected, enabled = !groceryBusy,
                                        onCheckedChange = { checked ->
                                            selected = if (checked) selected + name else selected - name
                                        })
                                    Text(name, Modifier.padding(top = 12.dp))
                                }
                            }
                            Button(enabled = selected.isNotEmpty() && !groceryBusy, modifier = Modifier.fillMaxWidth(), onClick = {
                                groceryBusy = true
                                val approved = proposed.filter { it in selected }
                                mealScope.launch {
                                    try {
                                        groceryStatus = onAddGroceries(approved)
                                        groceryPreview = null
                                    } finally { groceryBusy = false }
                                }
                            }) { Text("Lägg till valda inköp") }
                            TextButton(enabled = !groceryBusy, onClick = { groceryPreview = null }) { Text("Avbryt") }
                        }
                    }
                }
                if (groceryStatus.isNotBlank()) Text(groceryStatus)
                FamilyLanguageAssistant(question = submitted.ifBlank { question }, localAnswer = reply?.text)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Stäng") } },
    )
}
