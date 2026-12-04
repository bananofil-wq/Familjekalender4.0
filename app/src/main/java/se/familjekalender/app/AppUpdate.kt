package se.familjekalender.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val LATEST_RELEASE_API =
    "https://api.github.com/repos/bananofil-wq/Familjekalender4.0/releases/latest"
private const val LATEST_RELEASE_WEB =
    "https://github.com/bananofil-wq/Familjekalender4.0/releases/latest"
private const val RELEASE_DOWNLOAD_PREFIX =
    "https://github.com/bananofil-wq/Familjekalender4.0/releases/download/"
private val TRUSTED_TAG_URL = Regex(
    """^https://github\.com/bananofil-wq/Familjekalender4\.0/releases/tag/v(\d+(?:\.\d+){3})/?$"""
)

private data class AvailableUpdate(
    val version: String,
    val downloadUrl: String,
)

private fun versionParts(version: String): List<Int> =
    version.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

private fun isNewerVersion(candidate: String, current: String): Boolean {
    val candidateParts = versionParts(candidate)
    val currentParts = versionParts(current)
    val count = maxOf(candidateParts.size, currentParts.size)
    for (index in 0 until count) {
        val candidatePart = candidateParts.getOrElse(index) { 0 }
        val currentPart = currentParts.getOrElse(index) { 0 }
        if (candidatePart != currentPart) return candidatePart > currentPart
    }
    return false
}

private fun findUpdateViaWebsite(currentVersion: String): AvailableUpdate? {
    // GitHub's public /releases/latest URL redirects to the actual release tag.
    // No API host or page scraping is required. Validate the final URL before
    // deriving the expected APK name from our signed-release workflow.
    val connection = (URL(LATEST_RELEASE_WEB).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 10_000
        instanceFollowRedirects = true
        requestMethod = "GET"
        setRequestProperty("User-Agent", "Familjekalender-Android/$currentVersion")
    }
    try {
        val status = connection.responseCode
        if (status !in 200..299) error("GitHubs webbplats svarade med HTTP $status")
        val version = TRUSTED_TAG_URL.matchEntire(connection.url.toString())
            ?.groupValues?.get(1)
            ?: error("Kunde inte läsa versionsnumret från GitHubs webbplats")
        if (!isNewerVersion(version, currentVersion)) return null
        return AvailableUpdate(
            version = version,
            downloadUrl = "${RELEASE_DOWNLOAD_PREFIX}v$version/Familjekalender-$version.apk",
        )
    } finally {
        connection.disconnect()
    }
}

private suspend fun findAvailableUpdate(currentVersion: String): AvailableUpdate? =
    withContext(Dispatchers.IO) {
        try {
            findUpdateViaApi(currentVersion)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (apiError: Exception) {
            try {
                findUpdateViaWebsite(currentVersion)
            } catch (webError: Exception) {
                webError.addSuppressed(apiError)
                throw webError
            }
        }
    }

private fun findUpdateViaApi(currentVersion: String): AvailableUpdate? {
        val connection =
            (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Familjekalender-Android/$currentVersion")
            }

        try {
            val responseCode = connection.responseCode
            if (responseCode == HttpURLConnection.HTTP_NOT_FOUND) return null
            if (responseCode !in 200..299) {
                error("GitHub svarade med HTTP $responseCode")
            }

            val json = connection.inputStream.bufferedReader().use { it.readText() }
            val release = JSONObject(json)
            val version = release.optString("tag_name").removePrefix("v")
            if (version.isBlank() || !isNewerVersion(version, currentVersion)) {
                return null
            }

            val assets = release.optJSONArray("assets") ?: return null
            val urls = buildMap {
                for (index in 0 until assets.length()) {
                    val asset = assets.optJSONObject(index) ?: continue
                    val name = asset.optString("name")
                    val url = asset.optString("browser_download_url")
                    // Only consider exact official release paths and names.
                    if (url == "${RELEASE_DOWNLOAD_PREFIX}v$version/$name") put(name, url)
                }
            }
            val name = selectFamilyApkAsset(version, android.os.Build.SUPPORTED_ABIS.toList(), urls.keys)
            return name?.let(urls::get)?.let { AvailableUpdate(version, it) }
        } finally {
            connection.disconnect()
        }
}

internal fun selectFamilyApkAsset(version: String, supportedAbis: List<String>, assets: Set<String>): String? {
    val base = "Familjekalender-$version"
    val arm64 = "$base-arm64-v8a.apk"
    val universal = "$base.apk"
    return when {
        "arm64-v8a" in supportedAbis && arm64 in assets -> arm64
        universal in assets -> universal
        else -> null
    }
}

private fun updateCheckFailureMessage(error: Throwable): String {
    if (error is UnknownHostException || error.suppressed.any { it is UnknownHostException }) {
        return "Telefonen får inte kontakt med GitHub. Prova mobildata eller Wi-Fi, " +
            "kontrollera eventuell privat DNS och försök igen. " +
            "Du kan också öppna nedladdningssidan i webbläsaren."
    }
    return "Kunde inte kontrollera uppdateringar: ${error.message ?: "okänt fel"}. " +
        "Du kan öppna nedladdningssidan i webbläsaren."
}

private fun openReleasePage(context: Context) {
    context.startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(LATEST_RELEASE_WEB))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

private fun canInstallPackages(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

private fun openUnknownSourcesSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

@Suppress("DEPRECATION")
private fun packageVersionCode(packageInfo: PackageInfo): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) packageInfo.longVersionCode
    else packageInfo.versionCode.toLong()

@Suppress("DEPRECATION")
private fun packageSignatures(packageInfo: PackageInfo): Array<Signature> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val signingInfo = packageInfo.signingInfo ?: return emptyArray()
        if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        }
    } else {
        packageInfo.signatures ?: emptyArray()
    }

private fun signingDigests(packageInfo: PackageInfo): Set<String> =
    packageSignatures(packageInfo)
        .map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { byte ->
                    "%02x".format(byte)
                }
        }
        .toSet()

@Suppress("DEPRECATION")
private fun validateDownloadedApk(context: Context, apkFile: File, expectedVersion: String) {
    val packageManager = context.packageManager
    val signatureFlags =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

    val archiveInfo =
        packageManager.getPackageArchiveInfo(apkFile.absolutePath, signatureFlags)
            ?: error("Filen är inte en giltig Android-app")
    val installedInfo = packageManager.getPackageInfo(context.packageName, signatureFlags)

    if (archiveInfo.packageName != context.packageName) {
        apkFile.delete()
        error("Uppdateringen tillhör fel app")
    }

    val downloadedVersion = archiveInfo.versionName.orEmpty()
    if (downloadedVersion.isBlank() || downloadedVersion != expectedVersion) {
        apkFile.delete()
        error("Versionsnumret i uppdateringen stämmer inte")
    }

    if (packageVersionCode(archiveInfo) <= packageVersionCode(installedInfo)) {
        apkFile.delete()
        error("Uppdateringen har inte ett högre versionsnummer än den installerade appen")
    }

    val installedSigners = signingDigests(installedInfo)
    val downloadedSigners = signingDigests(archiveInfo)
    if (
        installedSigners.isEmpty() ||
        downloadedSigners.isEmpty() ||
        installedSigners.intersect(downloadedSigners).isEmpty()
    ) {
        apkFile.delete()
        error("Uppdateringen är inte signerad med samma appnyckel")
    }
}

private suspend fun downloadUpdateApk(context: Context, update: AvailableUpdate): Uri =
    withContext(Dispatchers.IO) {
        val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updateDir, "Familjekalender-${update.version}.apk")
        if (apkFile.exists()) apkFile.delete()

        val connection =
            (URL(update.downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", "Familjekalender-Android-Updater")
            }

        try {
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                error("Nedladdningen misslyckades med HTTP $responseCode")
            }

            connection.inputStream.use { input ->
                apkFile.outputStream().use { output -> input.copyTo(output) }
            }
            if (!apkFile.exists() || apkFile.length() == 0L) {
                error("Den nedladdade uppdateringen är tom")
            }
            validateDownloadedApk(context, apkFile, update.version)
        } finally {
            connection.disconnect()
        }

        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
    }

private fun launchInstaller(context: Context, apkUri: Uri) {
    context.startActivity(
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    )
}

@Composable
internal fun AutomaticUpdateNotice() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentVersion =
        remember(context) {
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }
                .getOrNull()
                ?.takeIf { it.isNotBlank() } ?: "0.0.0"
        }
    var availableUpdate by remember { mutableStateOf<AvailableUpdate?>(null) }
    var updating by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    PostUpdateInfoNotice()

    LaunchedEffect(currentVersion) {
        runCatching { findAvailableUpdate(currentVersion) }.onSuccess { availableUpdate = it }
    }

    availableUpdate?.let { update ->
        AlertDialog(
            onDismissRequest = { availableUpdate = null },
            title = { Text("Ny uppdatering finns") },
            text = {
                Column {
                    Text("Familjekalender ${update.version} är tillgänglig.")
                    errorText?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !updating,
                    onClick = {
                        if (!canInstallPackages(context)) {
                            openUnknownSourcesSettings(context)
                            errorText =
                                "Tillåt installation från Familjekalendern och öppna sedan appen igen."
                        } else {
                            scope.launch {
                                updating = true
                                errorText = null
                                runCatching { downloadUpdateApk(context, update) }
                                    .onSuccess { launchInstaller(context, it) }
                                    .onFailure {
                                        errorText =
                                            "Kunde inte hämta uppdateringen: ${it.message ?: "okänt fel"}"
                                    }
                                updating = false
                            }
                        }
                    },
                ) {
                    Text(if (updating) "Laddar ner…" else "Uppdatera nu")
                }
            },
            dismissButton = {
                TextButton(onClick = { availableUpdate = null }) { Text("Senare") }
            },
        )
    }
}

@Composable
internal fun AppUpdateSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentVersion =
        remember(context) {
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }
                .getOrNull()
                ?.takeIf { it.isNotBlank() } ?: "0.0.0"
        }
    var checking by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<AvailableUpdate?>(null) }
    var statusText by remember {
        mutableStateOf("Tryck för att kontrollera om en ny version finns.")
    }
    var statusIsError by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.large,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Appuppdatering",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "Installerad version · $currentVersion",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }
                Text(
                    "SYSTEM",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(12.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    statusText,
                    modifier = Modifier.padding(12.dp),
                    color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.height(10.dp))

            OutlinedButton(
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                onClick = {
                    scope.launch {
                        checking = true
                        statusIsError = false
                        statusText = "Söker efter uppdatering…"
                        runCatching { findAvailableUpdate(currentVersion) }
                            .onSuccess { update ->
                                availableUpdate = update
                                statusText =
                                    if (update == null) {
                                        "Du har den senaste publicerade versionen."
                                    } else {
                                        "Ny version ${update.version} finns tillgänglig."
                                    }
                            }
                            .onFailure { error ->
                                availableUpdate = null
                                statusIsError = true
                                statusText = updateCheckFailureMessage(error)
                            }
                        checking = false
                    }
                },
                enabled = !checking && !updating,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(if (checking) "Kontrollerar…" else "Sök efter uppdatering")
            }

            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = { openReleasePage(context) },
                enabled = !updating,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Öppna nedladdningssidan i webbläsaren")
            }

            availableUpdate?.let { update ->
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (!canInstallPackages(context)) {
                            statusIsError = false
                            statusText =
                                "Tillåt installation från Familjekalendern och gå sedan tillbaka hit."
                            openUnknownSourcesSettings(context)
                        } else {
                            scope.launch {
                                updating = true
                                statusIsError = false
                                statusText = "Laddar ner version ${update.version}…"
                                runCatching { downloadUpdateApk(context, update) }
                                    .onSuccess { apkUri ->
                                        statusText =
                                            "Uppdateringen är nedladdad. Bekräfta installationen i Android."
                                        launchInstaller(context, apkUri)
                                    }
                                    .onFailure { error ->
                                        statusIsError = true
                                        statusText =
                                            "Kunde inte installera uppdateringen: ${error.message ?: "okänt fel"}"
                                    }
                                updating = false
                            }
                        }
                    },
                    enabled = !checking && !updating,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(if (updating) "Laddar ner…" else "Uppdatera nu")
                }
            }
        }
    }
}
