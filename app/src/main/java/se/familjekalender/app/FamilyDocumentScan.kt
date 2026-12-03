package se.familjekalender.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

@Composable
internal fun FamilyDocumentScan(onDraft: (FamilyIntelligenceDraft) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scannedText by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val drafts = remember(scannedText) { FamilyDocumentParser.drafts(scannedText) }

    fun readImage(uri: Uri, temporaryFile: File? = null) {
        busy = true
        scannedText = ""
        message = "Läser bild lokalt…"
        scope.launch {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                val image = withContext(Dispatchers.IO) { InputImage.fromFilePath(context, uri) }
                scannedText = recognizer.process(image).await().text.take(12_000)
                message = if (scannedText.isBlank()) "Ingen text hittades. Prova en skarpare bild."
                    else "Kontrollera text, datum och tider innan du sparar."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "Bilden kunde inte läsas. Prova en annan bild."
            } finally {
                recognizer.close()
                temporaryFile?.delete()
                busy = false
            }
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) readImage(uri)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = cameraPath?.let(::File)
        cameraPath = null
        if (success && file != null) {
            try {
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                readImage(uri, file)
            } catch (_: Exception) {
                file.delete()
                message = "Kamerabilden kunde inte öppnas."
            }
        } else {
            file?.delete()
            message = "Fotograferingen avbröts."
        }
    }

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Skanna schema eller inbjudan", style = MaterialTheme.typography.titleMedium)
            Text("Texten läses på telefonen. Endast tydliga datum med årtal ger automatiska utkast; andra uppgifter kan fyllas i manuellt.",
                style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = !busy, onClick = {
                    runCatching {
                        val dir = File(context.cacheDir, "family-ai-scan").apply { mkdirs() }
                        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
                        val file = File.createTempFile("scan_", ".jpg", dir)
                        cameraPath = file.absolutePath
                        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                        camera.launch(uri)
                    }.onFailure {
                        cameraPath?.let { File(it).delete() }
                        cameraPath = null
                        message = "Kameran kunde inte startas. Välj en bild i stället."
                    }
                }, modifier = Modifier.weight(1f)) { Text("Fotografera") }
                OutlinedButton(enabled = !busy, onClick = {
                    runCatching { gallery.launch("image/*") }.onFailure { message = "Bildväljaren kunde inte öppnas." }
                }, modifier = Modifier.weight(1f)) { Text("Välj bild") }
            }
            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
            if (scannedText.isNotBlank()) {
                OutlinedTextField(scannedText, { scannedText = it.take(12_000) },
                    label = { Text("Tolkad text – redigera vid behov") }, modifier = Modifier.fillMaxWidth(), maxLines = 6)
                if (drafts.isEmpty()) Text("Inga säkra datum hittades. Öppna kalendern och kontrollera uppgifterna.")
                drafts.forEach { draft ->
                    OutlinedButton(onClick = { onDraft(draft) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${draft.date} · ${draft.title}${draft.start?.let { " · $it" } ?: ""}")
                    }
                }
                TextButton(onClick = {
                    onDraft(FamilyIntelligenceDraft(scannedText.lineSequence().firstOrNull { it.isNotBlank() }?.take(150) ?: "", LocalDate.now()))
                }) { Text("Skapa manuellt (välj datum och tid)") }
                TextButton(onClick = { scannedText = ""; message = "" }) { Text("Rensa bilden och texten") }
            }
        }
    }
}
