package se.familjekalender.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A settings-only grid; choosing a theme still refreshes the same existing widget. */
@Composable
internal fun WidgetThemeSettings(calendarTheme: CleanVisualTheme) {
    val context = LocalContext.current
    var detailsExpanded by remember { mutableStateOf(false) }
    var refreshStatus by remember { mutableStateOf<String?>(null) }
    var activeChoice by remember { mutableStateOf(WidgetThemeColors.savedChoice(context)) }

    fun chooseWidget(choice: String) {
        if (!WidgetThemeColors.saveChoice(context, choice)) {
            refreshStatus = "Kunde inte spara widgetvalet. Försök igen."
            return
        }
        activeChoice = WidgetThemeColors.savedChoice(context)
        refreshStatus = try {
            val count = FamilyCalendarWidget.refreshTheme(context.applicationContext)
            if (count == 0) {
                "Valet är sparat. Lägg till Familjekalendern på hemskärmen."
            } else {
                "${widgetChoiceLabel(choice)} är vald. Uppdatering skickad till $count widget(ar)."
            }
        } catch (error: Exception) {
            android.util.Log.e("WidgetThemeSettings", "Could not update widget", error)
            "Valet är sparat, men Android kunde inte uppdatera widgeten."
        }
    }

    val scope = rememberCoroutineScope()
    var loadingPhoto by remember { mutableStateOf(false) }
    var photoRevision by remember { mutableStateOf(0) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !loadingPhoto) {
            loadingPhoto = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { LoppanWidgetPhoto.import(context.applicationContext, uri) }
                    photoRevision++
                    chooseWidget(WidgetThemeColors.LOPPAN)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    refreshStatus = "Kunde inte läsa fotot. Prova att välja en annan bild."
                } finally {
                    loadingPhoto = false
                }
            }
        }
    }

    // Re-apply even when the stored selection changed during APK replacement.
    // This is a full RemoteViews replacement, not a theme-only partial update.
    LaunchedEffect(Unit) {
        activeChoice = WidgetThemeColors.savedChoice(context)
        if (refreshStatus == null) {
            refreshStatus = try {
                val count = FamilyCalendarWidget.refreshTheme(context.applicationContext)
                if (count == 0) "Ingen Familjekalender-widget hittades på hemskärmen."
                else "Aktiv: ${widgetChoiceLabel(activeChoice)}. Uppdatering skickad till $count widget(ar)."
            } catch (error: Exception) {
                android.util.Log.e("WidgetThemeSettings", "Could not reapply selected widget", error)
                "Det gick inte att skicka widgetuppdateringen."
            }
        }
    }

    val featureOptions = remember {
        listOf(
            WidgetFeatureSettings.WEEK_REMINDERS to "Veckans påminnelser",
            WidgetFeatureSettings.LIVE_STATUS to "Pågår / börjar snart",
            WidgetFeatureSettings.BIRTHDAYS to "Födelsedagar inom 7 dagar",
            WidgetFeatureSettings.QUICK_ADD to "Snabbknappen +",
            WidgetFeatureSettings.SYNC_WARNING to "Varning vid synkfel",
            WidgetFeatureSettings.WEEK_NUMBER to "Veckonummer",
        )
    }
    var featureValues by remember {
        mutableStateOf(featureOptions.associate { (key, _) ->
            key to WidgetFeatureSettings.enabled(context, key)
        })
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Widget", style = MaterialTheme.typography.titleMedium)
        Text(
            "Välj widget här och se förhandsvisningen direkt. Kalenderns teman ändras inte.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
        )
        Text(
            "Aktiv widget: " + widgetChoiceLabel(activeChoice),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        WidgetThemeGrid(activeChoice, photoRevision = photoRevision, onChoose = { choice ->
            if (!loadingPhoto) {
                if (choice == WidgetThemeColors.LOPPAN && !LoppanWidgetPhoto.exists(context)) {
                    photoPicker.launch(arrayOf("image/*"))
                } else chooseWidget(choice)
            }
        })
        if (activeChoice == WidgetThemeColors.LOPPAN) {
            OutlinedButton(
                enabled = !loadingPhoto,
                modifier = Modifier.fillMaxWidth(),
                onClick = { photoPicker.launch(arrayOf("image/*")) },
            ) { Text("Byt Loppans foto") }
            Text("Fotot sparas bara på den här enheten. För hela bilden, gör widgeten högre på hemskärmen.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        refreshStatus?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        OutlinedButton(
            onClick = {
                context.startActivity(
                    android.content.Intent(context, WidgetQuickAddActivity::class.java).apply {
                        putExtra(WidgetQuickAddActivity.EXTRA_PRIVATE_INBOX, true)
                    }
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Mina privata påminnelser") }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { detailsExpanded = !detailsExpanded },
        ) { Text(if (detailsExpanded) "Dölj widgetinnehåll" else "Anpassa widgetinnehåll") }

        if (detailsExpanded) {
            Text(
                "Välj vad som visas i den aktiva widgeten. Kalenderns tema påverkas inte.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
            featureOptions.forEach { (key, label) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        label,
                        modifier = Modifier.weight(1f),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Switch(
                        checked = featureValues[key] ?: true,
                        onCheckedChange = { enabled ->
                            featureValues = featureValues + (key to enabled)
                            WidgetFeatureSettings.setEnabled(context, key, enabled)
                            FamilyCalendarWidget.refreshTheme(context.applicationContext)
                        },
                    )
                }
            }
        }
    }
}

private val selectableWidgetThemes = listOf(
    WidgetThemeColors.ORIGINAL,
    WidgetThemeColors.SUNSET,
    WidgetThemeColors.SALVIA,
    WidgetThemeColors.MIDNATT,
    WidgetThemeColors.SATIN,
    WidgetThemeColors.LOPPAN,
)

@Composable
private fun WidgetThemeGrid(activeChoice: String, photoRevision: Int, onChoose: (String) -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    // Measure the settings panel, not the physical screen: its padding matters.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = widgetThemeColumnCount(maxWidth.value, fontScale)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            selectableWidgetThemes.chunked(columns).forEach { themes ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    themes.forEach { choice ->
                        WidgetThemeTile(
                            choice = choice,
                            photoRevision = photoRevision,
                            isSelected = choice == activeChoice,
                            compact = columns == 2,
                            onChoose = { onChoose(choice) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // An odd last card stays the same size as the ones above it.
                    repeat(columns - themes.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun WidgetThemeTile(
    choice: String,
    photoRevision: Int,
    isSelected: Boolean,
    compact: Boolean,
    onChoose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = widgetChoiceLabel(choice)
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    OutlinedCard(
        modifier = modifier,
        shape = shape,
        border = BorderStroke(
            1.dp, if (isSelected) colors.primary else colors.outlineVariant,
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (isSelected) colors.primary.copy(alpha = .09f) else colors.surface,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                minLines = if (compact) 2 else 1,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val previewModifier = Modifier.fillMaxWidth().height(if (compact) 148.dp else 190.dp).clip(shape)
            if (choice == WidgetThemeColors.LOPPAN) {
                val context = LocalContext.current
                var portrait by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
                LaunchedEffect(photoRevision) {
                    portrait = withContext(Dispatchers.IO) { LoppanWidgetPhoto.load(context) }
                }
                Column(
                    previewModifier.background(Color(0xff303a2c)).padding(8.dp),
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Text("16:42   +", color = Color(0xfffff5e3), fontSize = 16.sp)
                    Text("To-do · Inköp", color = Color(0xffefca93), fontSize = 10.sp, maxLines = 1)
                    Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 5.dp).clip(RoundedCornerShape(6.dp))
                        .background(Color(0xff283322)), contentAlignment = Alignment.Center) {
                        val bitmap = portrait
                        if (bitmap == null) {
                            Text("Eget foto", color = Color(0xffefca93), fontSize = 10.sp)
                        } else {
                            Image(bitmap.asImageBitmap(), "Loppan", Modifier.matchParentSize(),
                                contentScale = ContentScale.FillBounds)
                        }
                    }
                    Text("Veckans påminnelser", color = Color(0xfffff5e3), fontSize = 9.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else WidgetMaterialPreview(choice = choice, modifier = previewModifier)
            OutlinedButton(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                    contentDescription = if (isSelected) "$label, aktivt tema" else "Välj $label"
                    selected = isSelected
                },
                onClick = onChoose,
            ) {
                Text(if (isSelected) "Vald" else "Välj")
            }
        }
    }
}

private fun widgetChoiceLabel(choice: String): String = when (choice) {
    WidgetThemeColors.SUNSET -> "Solnedgång"
    WidgetThemeColors.SALVIA -> "Salvia 3D"
    WidgetThemeColors.MIDNATT -> "Midnatt"
    WidgetThemeColors.SATIN -> "Kolfiber Satin Plus"
    WidgetThemeColors.LOPPAN -> "Loppan"
    else -> "Nuvarande"
}
