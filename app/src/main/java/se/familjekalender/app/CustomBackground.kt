package se.familjekalender.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.lang.ref.SoftReference
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val CUSTOM_BACKGROUND_FILE = "familjekalender_custom_background"
private const val CUSTOM_BACKGROUND_PREF = "custom_background_enabled"
private const val CUSTOM_BACKGROUND_REVISION = "custom_background_revision"

private data class BackgroundSelection(val enabled: Boolean, val revision: String)

private fun selection(prefs: android.content.SharedPreferences) = BackgroundSelection(
    prefs.getBoolean(CUSTOM_BACKGROUND_PREF, false),
    prefs.getString(CUSTOM_BACKGROUND_REVISION, null).orEmpty(),
)

private object BackgroundBitmapCache {
    @Volatile
    private var entry: Pair<String, SoftReference<ImageBitmap>>? = null

    fun get(revision: String): ImageBitmap? =
        entry?.takeIf { it.first == revision }?.second?.get()

    @Synchronized
    fun load(revision: String, file: File): ImageBitmap? {
        return get(revision) ?: decodeBackground(file, 2160)?.asImageBitmap()?.also {
            entry = revision to SoftReference(it)
        }
    }

    @Synchronized
    fun clear() { entry = null }
}

private fun customBackgroundFile(context: Context): File =
    File(context.filesDir, CUSTOM_BACKGROUND_FILE)

internal fun hasCustomBackground(context: Context): Boolean {
    val enabled =
        context.getSharedPreferences("family_calendar", 0)
            .getBoolean(CUSTOM_BACKGROUND_PREF, false)
    return enabled && customBackgroundFile(context).exists()
}

internal fun saveCustomBackground(context: Context, uri: Uri) {
    val target = customBackgroundFile(context)
    val temp = File.createTempFile("calendar-background-", ".tmp", context.filesDir)
    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().use { output -> input.copyTo(output) }
        } ?: error("Kunde inte läsa den valda bilden.")
        // Check decoding with a thumbnail instead of allocating the full original.
        val probe = decodeBackground(temp, 256)
            ?: error("Filen verkar inte vara en giltig bild.")
        probe.recycle()

        // Rename in the same directory: a failed replacement leaves the old photo intact.
        check(temp.renameTo(target)) { "Kunde inte ersätta den sparade bakgrunden." }
        context.getSharedPreferences("family_calendar", 0)
            .edit()
            .putBoolean(CUSTOM_BACKGROUND_PREF, true)
            .putString(CUSTOM_BACKGROUND_REVISION, UUID.randomUUID().toString())
            .apply()
    } finally {
        temp.delete()
    }
}

internal fun removeCustomBackground(context: Context) {
    customBackgroundFile(context).delete()
    context.getSharedPreferences("family_calendar", 0)
        .edit()
        .putBoolean(CUSTOM_BACKGROUND_PREF, false)
        .putString(CUSTOM_BACKGROUND_REVISION, UUID.randomUUID().toString())
        .apply()
}

private fun decodeBackground(file: File, maxDimension: Int): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
        sample *= 2
    }

    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeFile(file.absolutePath, options)
}

@Composable
internal fun rememberCustomBackgroundBitmap(): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { context.getSharedPreferences("family_calendar", 0) }
    var selected by remember(prefs) { mutableStateOf(selection(prefs)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == CUSTOM_BACKGROUND_PREF || key == CUSTOM_BACKGROUND_REVISION) {
                selected = selection(prefs)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        selected = selection(prefs)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val current = selected
    val bitmap by produceState(
        initialValue = if (current.enabled) BackgroundBitmapCache.get(current.revision) else null,
        key1 = current,
    ) {
        value = withContext(Dispatchers.IO) {
            if (current.enabled) {
                BackgroundBitmapCache.load(current.revision, customBackgroundFile(context))
            } else {
                BackgroundBitmapCache.clear()
                null
            }
        }
    }
    return if (current.enabled) bitmap else null
}

@Composable
internal fun CustomBackgroundImage(
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val bitmap = rememberCustomBackgroundBitmap() ?: return
    Image(
        bitmap = bitmap,
        contentDescription = null,
        modifier = modifier,
        contentScale = contentScale,
    )
}
