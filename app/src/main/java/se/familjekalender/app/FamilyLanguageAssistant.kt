package se.familjekalender.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** A configured private HTTPS proxy is required. No AI-provider key or automatic context uploads. */
internal object FamilyLanguageGateway {
    internal fun validEndpoint(value: String): Boolean = runCatching {
        val uri = URI(value.trim())
        uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawFragment == null && uri.rawQuery == null
    }.getOrDefault(false)

    suspend fun ask(endpoint: String, token: String, text: String): String = withContext(Dispatchers.IO) {
        require(validEndpoint(endpoint)) { "Ange en giltig HTTPS-adress." }
        require(token.isNotBlank() && token.length <= 512 && token.none { it == '\r' || it == '\n' }) { "Ogiltig åtkomsttoken." }
        require(text.isNotBlank() && text.length <= 6000) { "Frågan måste innehålla 1–6000 tecken." }
        val connection = URI(endpoint.trim()).toURL().openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 45_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $token")
            val payload = JSONObject().put("text", text).toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val status = connection.responseCode
            if (status !in 200..299) error("AI-servern svarade med HTTP $status.")
            val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(2048)
                val result = StringBuilder()
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (result.length + count > 32_000) error("Svaret är för långt.")
                    result.append(buffer, 0, count)
                }
                result.toString()
            }
            JSONObject(response).optString("text").trim().take(12_000).ifBlank { error("AI-servern gav inget svar.") }
        } finally {
            connection.disconnect()
        }
    }
}

@Composable
internal fun FamilyLanguageAssistant(question: String, localAnswer: String?) {
    var expanded by remember { mutableStateOf(false) }
    var endpoint by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var payload by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Avancerad språkassistent", style = MaterialTheme.typography.titleMedium)
            Text("Valfri serveranslutning. Den lokala assistenten fungerar fortfarande utan den.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { expanded = !expanded; if (expanded && payload.isBlank()) payload = question.take(6000) }) {
                Text(if (expanded) "Dölj serveranslutning" else "Anslut egen AI-server")
            }
            if (expanded) {
                Text("Kräver en egen driftsatt HTTPS-proxy och åtkomsttoken. Servern kan ha kostnader. Adress, token och text sparas inte när dialogen stängs.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(endpoint, { endpoint = it.take(1000) }, label = { Text("HTTPS-adress till AI-server") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(), enabled = !busy)
                OutlinedTextField(token, { token = it.take(512) }, label = { Text("Serverns åtkomsttoken (inte API-nyckel)") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(), enabled = !busy)
                OutlinedButton(onClick = { payload = question.take(6000) }, enabled = !busy && question.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()) { Text("Kopiera min fråga") }
                if (!localAnswer.isNullOrBlank()) {
                    OutlinedButton(onClick = {
                        payload = (question + "\n\nLokal översikt (kontrollera):\n" + localAnswer).take(6000)
                    }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Lägg till lokal översikt i förhandsgranskning") }
                }
                OutlinedTextField(payload, { payload = it.take(6000) }, label = { Text("Exakt text som skickas") },
                    modifier = Modifier.fillMaxWidth(), maxLines = 6, enabled = !busy)
                Text("Endast texten ovan skickas när du trycker på knappen. Ta bort personuppgifter du inte vill dela. Inga bilder eller privata påminnelser hämtas automatiskt. Svaret är ett förslag och kan vara fel.",
                    style = MaterialTheme.typography.bodySmall)
                Button(enabled = !busy && FamilyLanguageGateway.validEndpoint(endpoint) && token.isNotBlank() && payload.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(), onClick = {
                        busy = true
                        result = ""
                        val requestEndpoint = endpoint
                        val requestToken = token
                        val requestText = payload
                        scope.launch {
                            try {
                                result = withTimeout(60_000) { FamilyLanguageGateway.ask(requestEndpoint, requestToken, requestText) }
                            } catch (cancelled: kotlinx.coroutines.TimeoutCancellationException) {
                                result = "AI-servern svarade inte i tid. Prova igen."
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                result = "AI-servern kunde inte svara. Kontrollera adress, åtkomsttoken och serverns drift."
                            } finally { busy = false }
                        }
                    }) { Text(if (busy) "Frågar AI…" else "Skicka text till AI-server") }
                if (result.isNotBlank()) Text(result)
            }
        }
    }
}
