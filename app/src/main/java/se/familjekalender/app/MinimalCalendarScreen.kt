package se.familjekalender.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.launch

private val CleanPurple = Color(0xFF8A5CF6)
private val CleanPurpleBright = Color(0xFFAA72FF)
private val CleanGlass = Color(0xB8171422)
private val CleanGlassSoft = Color(0xA61C1828)
private val CleanBorder = Color.White.copy(alpha = .13f)
private val CleanMuted = Color.White.copy(alpha = .66f)
// Nordic Day Planner signed update trigger

private val EmbeddedTimeRange = Regex("""(?:\s*[·•]\s*)?\b\d{1,2}:\d{2}\s*[–-]\s*\d{1,2}:\d{2}\b""")

private fun cleanSeasonDrawable(month: YearMonth, themeMode: ThemeMode): Int? =
    when (themeMode) {
        ThemeMode.SPRING -> R.drawable.season_spring
        ThemeMode.SUMMER -> R.drawable.season_summer
        ThemeMode.AUTUMN -> R.drawable.season_autumn
        ThemeMode.WINTER -> R.drawable.season_winter
        ThemeMode.CLASSIC -> null
        ThemeMode.AUTO ->
            when (month.monthValue) {
                3, 4, 5 -> R.drawable.season_spring
                6, 7, 8 -> R.drawable.season_summer
                9, 10, 11 -> R.drawable.season_autumn
                else -> R.drawable.season_winter
            }
    }

private fun cleanEventTitle(event: SyncEvent): String =
    event.title
        .replace(EmbeddedTimeRange, "")
        .replace(Regex("""\s*·\s*·\s*"""), " · ")
        .trim()
        .removePrefix("🧺")
        .trim()
        .trim('·', '-', ' ')

private fun cleanEventTime(event: SyncEvent): String =
    if (event.time.isBlank()) {
        "Ingen tid"
    } else {
        event.endTime?.takeIf { it.isNotBlank() }?.let { "${event.time}–$it" } ?: event.time
    }

private enum class CleanSummaryKind {
    TODAY,
    WEEK,
    CONFLICTS,
    REMINDERS,
}

private fun isCleanReminderEvent(event: SyncEvent): Boolean {
    val source = event.source.trim().lowercase()
    val title = event.title.trimStart()
    return source.contains("reminder") || title.startsWith("🔔")
}

private fun isNordicBirthdayEvent(event: SyncEvent): Boolean {
    val source = event.source.trim().lowercase()
    val title = event.title.trimStart()
    return title.startsWith("🌈") ||
        title.contains("födelsedag", ignoreCase = true) ||
        source.contains("birthday") ||
        source.contains("födelsedag")
}

@Composable
internal fun MinimalCalendarScreen(
    session: FamilySession,
    selectedDate: LocalDate,
    onSelect: (LocalDate) -> Unit,
    events: List<SyncEvent>,
    members: List<SyncMember>,
    shopping: List<SyncShoppingItem> = emptyList(),
    onAdd: () -> Unit,
    onEdit: (SyncEvent) -> Unit,
    onOpenShopping: () -> Unit = {},
    onOpenTodo: () -> Unit = {},
    onOpenFamily: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenLocation: () -> Unit,
    themeMode: ThemeMode = ThemeMode.AUTO,
    cleanVisualTheme: CleanVisualTheme = CleanVisualTheme.CURRENT,
) {
    val context = LocalContext.current
    val locale = remember { Locale("sv", "SE") }
    val today by rememberCalendarOverviewToday()
    var month by remember { mutableStateOf(YearMonth.from(selectedDate)) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var openedEvent by remember { mutableStateOf<SyncEvent?>(null) }
    var showAllDayActivities by remember { mutableStateOf(false) }
    var summaryDetail by remember { mutableStateOf<CleanSummaryKind?>(null) }
    var showWeatherDetails by remember { mutableStateOf(false) }
    var weather by remember { mutableStateOf<CleanWeatherSnapshot?>(null) }
    var weatherLoading by remember { mutableStateOf(false) }
    var weatherError by remember { mutableStateOf<String?>(null) }
    var weatherRefreshRequest by remember { mutableIntStateOf(0) }
    var forceWeatherRefresh by remember { mutableStateOf(false) }
    var todoPreview by remember { mutableStateOf(emptyList<SyncTodoItem>()) }

    fun hasWeatherLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED

    val weatherPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            showWeatherDetails = true
            if (grants.values.any { it }) {
                weatherError = null
                forceWeatherRefresh = true
                weatherRefreshRequest++
            } else {
                weatherError = "Platsbehörighet behövs för att visa väder där du befinner dig."
            }
        }

    val memberById = remember(members) { members.associateBy { it.id } }
    val eventsByDate = remember(events) { events.groupBy { it.date } }
    val selectedEvents =
        remember(eventsByDate, selectedDate) {
            eventsByDate[selectedDate].orEmpty()
                .sortedWith(compareBy<SyncEvent> { it.time }.thenBy { it.title })
        }
    val allConflicts by produceState(emptyList<CalendarConflict>(), events, members) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            analyzeCalendarConflicts(events, members)
        }
    }
    val selectedConflicts = remember(allConflicts, selectedDate) {
        allConflicts.filter { it.date == selectedDate }
    }

    val weekStart =
        remember(selectedDate) {
            selectedDate.minusDays((selectedDate.dayOfWeek.value - 1).toLong())
        }
    val weekEnd = remember(weekStart) { weekStart.plusDays(6) }
    val selectedDayActivities =
        remember(selectedEvents) { selectedEvents.filterNot(::isCleanReminderEvent) }
    val upcomingWeek = remember(events, allConflicts, weekStart, today) {
        upcomingCalendarWeek(events, allConflicts, weekStart, today)
    }
    val weekActivities = upcomingWeek.activities
    val weekConflicts = upcomingWeek.conflicts
    val weekReminders = upcomingWeek.reminders

    LaunchedEffect(selectedDate) {
        val target = YearMonth.from(selectedDate)
        if (target != month) month = target
    }

    LaunchedEffect(weatherRefreshRequest) {
        if (!hasWeatherLocationPermission()) return@LaunchedEffect
        weatherLoading = true
        weatherError = null
        val force = forceWeatherRefresh
        forceWeatherRefresh = false
        runCatching { CleanWeatherService.loadCurrent(context, force = force) }
            .onSuccess { weather = it }
            .onFailure { weatherError = it.message ?: "Kunde inte hämta vädret." }
        weatherLoading = false
    }

    LaunchedEffect(session.id, cleanVisualTheme) {
        if (!isNordicDayPlannerTheme(cleanVisualTheme)) {
            todoPreview = emptyList()
            return@LaunchedEffect
        }
        while (true) {
            runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    TodoSync.load(session)
                }
            }.onSuccess { todoPreview = it }
            kotlinx.coroutines.delay(60_000L)
        }
    }

    CleanThemeProvider(cleanVisualTheme) {
        val cleanSpec = LocalCleanThemeSpec.current

        if (isNordicDayPlannerTheme(cleanVisualTheme)) {
            NordicDayPlannerScreen(
                selectedDate = selectedDate,
                today = today,
                events = events,
                members = memberById,
                shopping = shopping,
                todos = todoPreview,
                weather = weather,
                weatherLoading = weatherLoading,
                locale = locale,
                onSelectDate = { date ->
                    month = YearMonth.from(date)
                    onSelect(date)
                },
                onSearch = { showSearch = true },
                onAdd = onAdd,
                onMenu = onOpenSettings,
                onFamily = onOpenFamily,
                onWeather = {
                    showWeatherDetails = true
                    if (hasWeatherLocationPermission()) {
                        forceWeatherRefresh = true
                        weatherRefreshRequest++
                    } else {
                        weatherPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                        )
                    }
                },
                onOpenEvent = { openedEvent = it },
                onShowAll = { showAllDayActivities = true },
                onOpenTodo = onOpenTodo,
                onOpenShopping = onOpenShopping,
            )
        } else if (isPremiumMaterialTheme(cleanVisualTheme)) {
            // Copper, carbon, titanium, hippie and oak use the SAME responsive live calendar.
            OakReferenceCalendarScreen(
                visualTheme = cleanVisualTheme,
                month = month,
                selectedDate = selectedDate,
                today = today,
                locale = locale,
                eventsByDate = eventsByDate,
                selectedEvents = selectedDayActivities,
                membersById = memberById,
                weather = weather,
                weatherLoading = weatherLoading,
                weekCount = weekActivities.size,
                conflictCount = weekConflicts.size,
                reminderCount = weekReminders.size,
                onToday = { summaryDetail = CleanSummaryKind.TODAY },
                onWeek = { summaryDetail = CleanSummaryKind.WEEK },
                onConflicts = { summaryDetail = CleanSummaryKind.CONFLICTS },
                onReminders = { summaryDetail = CleanSummaryKind.REMINDERS },
                onSearch = { showSearch = true },
                onAdd = onAdd,
                onFamily = onOpenFamily,
                onSelect = { date ->
                    month = YearMonth.from(date)
                    onSelect(date)
                },
                onMonthChange = { delta ->
                    month = month.plusMonths(delta)
                    onSelect(month.atDay(1))
                },
                onOpenEvent = { event ->
                    if (event.source == "sportadmin") openedEvent = event else onEdit(event)
                },
                onShowAll = { showAllDayActivities = true },
                onWeather = {
                    showWeatherDetails = true
                    if (hasWeatherLocationPermission()) {
                        forceWeatherRefresh = true
                        weatherRefreshRequest++
                    } else {
                        weatherPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                        )
                    }
                },
            )
        } else if (isDesignedCleanTheme(cleanVisualTheme)) {
            DesignedCleanCalendarScreen(
                theme = cleanVisualTheme,
                month = month,
                selectedDate = selectedDate,
                today = today,
                locale = locale,
                eventsByDate = eventsByDate,
                selectedEvents = selectedEvents,
                memberById = memberById,
                weekCount = weekActivities.size,
                conflictCount = weekConflicts.size,
                reminderCount = weekReminders.size,
                weather = weather,
                weatherLoading = weatherLoading,
                onSearch = { showSearch = true },
                onAdd = onAdd,
                onSelectDate = { date ->
                    month = YearMonth.from(date)
                    onSelect(date)
                },
                onMonthChange = { delta ->
                    month = month.plusMonths(delta)
                    onSelect(month.atDay(1))
                },
                onEventClick = { event ->
                    if (event.source == "sportadmin") openedEvent = event else onEdit(event)
                },
                onShowAll = { showAllDayActivities = true },
                onToday = { summaryDetail = CleanSummaryKind.TODAY },
                onWeek = { summaryDetail = CleanSummaryKind.WEEK },
                onConflicts = { summaryDetail = CleanSummaryKind.CONFLICTS },
                onReminders = { summaryDetail = CleanSummaryKind.REMINDERS },
                onWeather = {
                    showWeatherDetails = true
                    if (hasWeatherLocationPermission()) {
                        forceWeatherRefresh = true
                        weatherRefreshRequest++
                    } else {
                        weatherPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                        )
                    }
                },
                onFamily = onOpenFamily,
            )
        } else {
        Box(Modifier.fillMaxSize()) {
            if (cleanVisualTheme == CleanVisualTheme.CURRENT) {
                val customBackground = rememberCustomBackgroundBitmap()
                if (customBackground != null) {
                    Image(
                        bitmap = customBackground,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    cleanSeasonDrawable(month, themeMode)?.let { backgroundRes ->
                        Image(
                            painter = painterResource(backgroundRes),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            } else if (cleanVisualTheme == CleanVisualTheme.OAK_WOOD) {
                // Identical hierarchy and measured layout as Current; only the material is oak.
                OakPhotographicBackground(Modifier.fillMaxSize())
            } else {
                Box(
                    Modifier.fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(cleanSpec.backgroundTop, cleanSpec.backgroundBottom)
                            )
                        )
                )
                CleanThemeBackdrop(cleanVisualTheme, Modifier.fillMaxSize())
            }

            val overlayColors =
                if (cleanVisualTheme == CleanVisualTheme.CURRENT) {
                    listOf(
                        Color(0x33120B16),
                        Color(0x4D120C19),
                        Color(0x77110D18),
                    )
                } else if (cleanVisualTheme == CleanVisualTheme.OAK_WOOD) {
                    listOf(
                        Color(0x251C0D04),
                        Color(0x342A160B),
                        Color(0x6D1C0D06),
                    )
                } else {
                    listOf(cleanSpec.overlayTop, cleanSpec.overlayBottom)
                }
            Box(
                Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(overlayColors))
            )

        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            CleanHeader(
                onSearch = { showSearch = true },
                onAdd = onAdd,
            )

            Spacer(Modifier.height(6.dp))

            CleanSummaryStrip(
                selectedDate = selectedDate,
                today = today,
                dayCount = selectedDayActivities.size,
                weekCount = weekActivities.size,
                conflictCount = weekConflicts.size,
                reminderCount = weekReminders.size,
                onToday = {
                    summaryDetail = CleanSummaryKind.TODAY
                },
                onWeek = { summaryDetail = CleanSummaryKind.WEEK },
                onConflicts = { summaryDetail = CleanSummaryKind.CONFLICTS },
                onReminders = { summaryDetail = CleanSummaryKind.REMINDERS },
            )

            Spacer(Modifier.height(7.dp))

            CleanCalendarCard(
                month = month,
                selectedDate = selectedDate,
                today = today,
                locale = locale,
                eventsByDate = eventsByDate,
                memberById = memberById,
                onSelect = { date ->
                    month = YearMonth.from(date)
                    onSelect(date)
                },
                onMonthChange = { delta ->
                    val next = month.plusMonths(delta)
                    month = next
                    onSelect(next.atDay(1))
                },
            )

            Spacer(Modifier.height(12.dp))

            CleanDayAgendaCard(
                selectedDate = selectedDate,
                today = today,
                events = selectedDayActivities,
                locale = locale,
                members = memberById,
                onShowAll = { summaryDetail = CleanSummaryKind.TODAY },
                onOpenEvent = { event ->
                    if (event.source == "sportadmin") openedEvent = event else onEdit(event)
                },
            )

            Spacer(Modifier.height(12.dp))

            CleanWeatherCard(
                weather = weather,
                loading = weatherLoading,
                hasLocationPermission = hasWeatherLocationPermission(),
                onClick = {
                    showWeatherDetails = true
                    if (hasWeatherLocationPermission()) {
                        forceWeatherRefresh = true
                        weatherRefreshRequest++
                    } else {
                        weatherPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(18.dp))
        }
    }
        }

    summaryDetail?.let { detail ->
        CleanSummaryDialog(
            kind = detail,
            selectedDate = selectedDate,
            today = today,
            weekStart = weekStart,
            weekEnd = weekEnd,
            dayActivities = selectedDayActivities,
            weekActivities = weekActivities,
            conflicts = weekConflicts,
            reminders = weekReminders,
            memberById = memberById,
            locale = locale,
            onDismiss = { summaryDetail = null },
            onSelectDate = { date ->
                month = YearMonth.from(date)
                onSelect(date)
            },
            onOpenEvent = { event ->
                summaryDetail = null
                if (event.source == "sportadmin") {
                    openedEvent = event
                } else {
                    onEdit(event)
                }
            },
        )
    }

    if (showSearch) {
        val normalized = searchQuery.trim()
        val matches =
            remember(events, normalized) {
                if (normalized.isBlank()) emptyList()
                else
                    events
                        .filter { it.title.contains(normalized, ignoreCase = true) }
                        .sortedWith(compareBy<SyncEvent> { it.date }.thenBy { it.time })
                        .take(6)
            }
        AlertDialog(
            onDismissRequest = { showSearch = false },
            title = { Text("Sök i kalendern") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        placeholder = { Text("Aktivitet") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    matches.forEach { event ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            modifier =
                                Modifier.fillMaxWidth().clickable {
                                    onSelect(event.date)
                                    month = YearMonth.from(event.date)
                                    showSearch = false
                                    searchQuery = ""
                                },
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    event.title,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${event.date} • ${event.time}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    if (normalized.isNotBlank() && matches.isEmpty()) {
                        Text("Inga träffar", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSearch = false }) { Text("Stäng") }
            },
        )
    }

    if (showAllDayActivities) {
        val dateText =
            selectedDate
                .format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
                .replaceFirstChar { it.uppercase(locale) }
        val groupedEvents =
            remember(selectedEvents) {
                selectedEvents
                    .groupBy { it.memberId ?: ALL_FAMILY_MEMBER_ID }
                    .entries
                    .sortedBy { entry -> entry.value.minOfOrNull { it.time } ?: "99:99" }
            }
        var collapsedMemberKeys by
            remember(selectedDate) { mutableStateOf(emptySet<String>()) }

        val useNordicLightDialog =
            isLightCleanTheme(cleanVisualTheme)
        val useNordicDarkDialog =
            cleanVisualTheme != CleanVisualTheme.CURRENT && !isLightCleanTheme(cleanVisualTheme)
        val dialogContainer =
            when {
                useNordicLightDialog -> cleanSpec.backgroundTop
                useNordicDarkDialog -> cleanSpec.backgroundTop
                else -> Color(0xE61A1624)
            }
        val dialogText =
            when {
                useNordicLightDialog -> cleanSpec.text
                useNordicDarkDialog -> cleanSpec.text
                else -> Color.White
            }
        val dialogMuted =
            when {
                useNordicLightDialog -> cleanSpec.muted
                useNordicDarkDialog -> cleanSpec.muted
                else -> CleanMuted
            }
        val dialogSurface =
            when {
                useNordicLightDialog -> cleanSpec.panelTop
                useNordicDarkDialog -> cleanSpec.panelTop
                else -> Color.White.copy(alpha = .045f)
            }
        val dialogBorder =
            when {
                useNordicLightDialog -> cleanSpec.border
                useNordicDarkDialog -> cleanSpec.border
                else -> Color.White.copy(alpha = .08f)
            }
        val dialogDivider =
            when {
                useNordicLightDialog -> cleanSpec.border.copy(alpha = .75f)
                useNordicDarkDialog -> cleanSpec.border.copy(alpha = .75f)
                else -> Color.White.copy(alpha = .07f)
            }
        val dialogSubDivider =
            when {
                useNordicLightDialog -> cleanSpec.border.copy(alpha = .52f)
                useNordicDarkDialog -> cleanSpec.border.copy(alpha = .52f)
                else -> Color.White.copy(alpha = .05f)
            }
        val dialogConflict =
            if (useNordicLightDialog) Color(0xFFB94752) else Color(0xFFFFA0A8)
        val dialogCloseAccent =
            when {
                isDesignedCleanTheme(cleanVisualTheme) -> cleanSpec.accentStrong
                useNordicLightDialog -> Color(0xFF0875A8)
                useNordicDarkDialog -> cleanSpec.accentStrong
                else -> CleanPurpleBright
            }

        AlertDialog(
            onDismissRequest = { showAllDayActivities = false },
            containerColor = dialogContainer,
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 0.dp,
            title = {
                Column {
                    Text(
                        dateText,
                        color = dialogText,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (selectedEvents.size == 1) "1 aktivitet"
                        else "${selectedEvents.size} aktiviteter",
                        color = dialogMuted,
                        fontSize = 12.sp,
                    )
                }
            },
            text = {
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    if (selectedEvents.isEmpty()) {
                        Text("Inga aktiviteter planerade", color = dialogMuted)
                    } else {
                        groupedEvents.forEach { (memberKey, personEventsRaw) ->
                            val personEvents =
                                personEventsRaw.sortedWith(
                                    compareBy<SyncEvent> { it.time }.thenBy { it.title }
                                )
                            val member = memberById[memberKey]
                            val memberName =
                                if (memberKey == ALL_FAMILY_MEMBER_ID) "Hela familjen"
                                else member?.name ?: "Övrigt"
                            val accent =
                                if (memberKey == ALL_FAMILY_MEMBER_ID) Color(0xFFFFD75E)
                                else member?.let { Color(it.colorArgb.toInt()) }
                                    ?: CleanPurpleBright

                            if (personEvents.size == 1) {
                                val event = personEvents.first()
                                val hasConflict =
                                    selectedConflicts.any {
                                        it.first.id == event.id || it.second.id == event.id
                                    }
                                Surface(
                                    color = dialogSurface,
                                    shape = RoundedCornerShape(18.dp),
                                    border =
                                        BorderStroke(
                                            1.dp,
                                            if (hasConflict) dialogConflict.copy(alpha = .35f)
                                            else dialogBorder,
                                        ),
                                    modifier =
                                        Modifier.fillMaxWidth().clickable {
                                            showAllDayActivities = false
                                            openedEvent = event
                                        },
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            Modifier.width(3.dp)
                                                .height(38.dp)
                                                .clip(RoundedCornerShape(99.dp))
                                                .background(accent)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            cleanEventTime(event),
                                            color = dialogText.copy(alpha = .70f),
                                            fontSize = 12.sp,
                                            modifier = Modifier.width(78.dp),
                                        )
                                        Box(
                                            Modifier.size(30.dp)
                                                .clip(CircleShape)
                                                .background(accent.copy(alpha = .18f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Box(
                                                Modifier.size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(accent)
                                            )
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                eventLabelWithHandoffs(event, cleanEventTitle(event)),
                                                color = dialogText,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = eventTitleMaxLines(event),
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    memberName,
                                                    color = dialogMuted,
                                                    fontSize = 11.sp,
                                                )
                                                if (hasConflict) {
                                                    Text(
                                                        "Krock",
                                                        color = dialogConflict,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                }
                                            }
                                        }
                                        Icon(
                                            Icons.Default.ChevronRight,
                                            contentDescription = "Öppna aktivitet",
                                            tint = dialogText.copy(alpha = .38f),
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                }
                            } else {
                                val collapsed = memberKey in collapsedMemberKeys
                                val firstStart = personEvents.first().time
                                val lastEvent = personEvents.last()
                                val lastTime =
                                    lastEvent.endTime?.takeIf { it.isNotBlank() }
                                        ?: lastEvent.time
                                val daySpan =
                                    if (firstStart == lastTime) firstStart else "$firstStart–$lastTime"
                                val personHasConflict =
                                    selectedConflicts.any { conflict ->
                                        conflict.memberId == memberKey ||
                                                personEvents.any {
                                                    it.id == conflict.first.id ||
                                                            it.id == conflict.second.id
                                                }
                                    }

                                Surface(
                                    color = dialogSurface,
                                    shape = RoundedCornerShape(20.dp),
                                    border =
                                        BorderStroke(
                                            1.dp,
                                            if (personHasConflict)
                                                dialogConflict.copy(alpha = .30f)
                                            else accent.copy(alpha = .22f),
                                        ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column {
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clickable {
                                                    collapsedMemberKeys =
                                                        if (collapsed) {
                                                            collapsedMemberKeys - memberKey
                                                        } else {
                                                            collapsedMemberKeys + memberKey
                                                        }
                                                }
                                                .padding(horizontal = 13.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                Modifier.size(34.dp)
                                                    .clip(CircleShape)
                                                    .background(accent.copy(alpha = .18f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Box(
                                                    Modifier.size(9.dp)
                                                        .clip(CircleShape)
                                                        .background(accent)
                                                )
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                ) {
                                                    Text(
                                                        memberName,
                                                        color = dialogText,
                                                        fontSize = 15.sp,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                    if (personHasConflict) {
                                                        Text(
                                                            "Krock",
                                                            color = dialogConflict,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                        )
                                                    }
                                                }
                                                Text(
                                                    "${personEvents.size} aktiviteter · $daySpan",
                                                    color = dialogMuted,
                                                    fontSize = 11.sp,
                                                )
                                            }
                                            Icon(
                                                if (collapsed) Icons.Default.KeyboardArrowDown
                                                else Icons.Default.KeyboardArrowUp,
                                                contentDescription =
                                                    if (collapsed) "Visa aktiviteter"
                                                    else "Dölj aktiviteter",
                                                tint = dialogText.copy(alpha = .48f),
                                                modifier = Modifier.size(22.dp),
                                            )
                                        }

                                        if (!collapsed) {
                                            HorizontalDivider(
                                                color = dialogDivider,
                                                thickness = .5.dp,
                                            )
                                            Column(
                                                Modifier.padding(
                                                    start = 13.dp,
                                                    end = 10.dp,
                                                    bottom = 8.dp,
                                                )
                                            ) {
                                                personEvents.forEachIndexed { index, event ->
                                                    val hasConflict =
                                                        selectedConflicts.any {
                                                            it.first.id == event.id ||
                                                                    it.second.id == event.id
                                                        }
                                                    Row(
                                                        Modifier.fillMaxWidth()
                                                            .clickable {
                                                                showAllDayActivities = false
                                                                openedEvent = event
                                                            }
                                                            .padding(vertical = 7.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Text(
                                                            cleanEventTime(event),
                                                            color = dialogText.copy(alpha = .68f),
                                                            fontSize = 11.sp,
                                                            modifier = Modifier.width(82.dp),
                                                        )
                                                        Box(
                                                            Modifier.width(20.dp).height(42.dp),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            if (personEvents.size > 1) {
                                                                Box(
                                                                    Modifier.width(2.dp)
                                                                        .fillMaxHeight()
                                                                        .background(
                                                                            accent.copy(alpha = .28f)
                                                                        )
                                                                )
                                                            }
                                                            if (isLaundryEvent(event)) {
                                                                 Image(
                                                                     painter = painterResource(R.drawable.ic_laundry_machine),
                                                                     contentDescription = "Tvätt",
                                                                     modifier = Modifier.size(18.dp),
                                                                 )
                                                             } else {
                                                                 Box(
                                                                     Modifier.size(10.dp)
                                                                         .clip(CircleShape)
                                                                         .background(accent)
                                                                 )
                                                             }
                                                        }
                                                        Spacer(Modifier.width(7.dp))
                                                        Column(Modifier.weight(1f)) {
                                                            Text(
                                                                eventLabelWithHandoffs(event, cleanEventTitle(event)),
                                                                color = dialogText,
                                                                fontSize = 13.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                maxLines = eventTitleMaxLines(event),
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            if (hasConflict) {
                                                                Text(
                                                                    "Överlappning / dubbelbokning",
                                                                    color = dialogConflict,
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                )
                                                            }
                                                        }
                                                        Icon(
                                                            Icons.Default.ChevronRight,
                                                            contentDescription = "Öppna aktivitet",
                                                            tint = dialogText.copy(alpha = .32f),
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                    }
                                                    if (index < personEvents.lastIndex) {
                                                        HorizontalDivider(
                                                            color = dialogSubDivider,
                                                            thickness = .5.dp,
                                                            modifier = Modifier.padding(start = 89.dp),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAllDayActivities = false }) {
                    Text("Stäng", color = dialogCloseAccent, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    openedEvent?.let { event ->
        val memberName =
            if (event.memberId == ALL_FAMILY_MEMBER_ID) {
                "Hela familjen"
            } else {
                memberById[event.memberId]?.name ?: "Övrigt"
            }
        val dateText =
            event.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale)).replaceFirstChar {
                it.uppercase(locale)
            }
        val timeText = event.endTime?.let { "${event.time}–$it" } ?: event.time

        AlertDialog(
            onDismissRequest = { openedEvent = null },
            title = {
                Text(
                    eventLabelWithHandoffs(event, cleanEventTitle(event)),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(dateText)
                    Text("Tid: $timeText")
                    Text("Gäller för: $memberName")
                    if (event.source == "sportadmin") {
                        Text(
                            "Den här aktiviteten kommer från SportAdmin och hanteras där.",
                            color = CleanMuted,
                            fontSize = 12.sp,
                        )
                    }
                }
            },
            confirmButton = {
                if (event.source != "sportadmin") {
                    Button(
                        onClick = {
                            openedEvent = null
                            onEdit(event)
                        },
                    ) {
                        Text("Redigera")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { openedEvent = null }) {
                    Text("Stäng")
                }
            },
        )
    }

    if (showWeatherDetails) {
        val designed = isDesignedCleanTheme(cleanVisualTheme)
        val weatherText = if (designed) cleanSpec.text else Color.White
        val weatherMuted = if (designed) cleanSpec.muted else Color.White.copy(alpha = .76f)
        val weatherAccent = if (designed) cleanSpec.accentStrong else CleanPurpleBright
        AlertDialog(
            onDismissRequest = { showWeatherDetails = false },
            containerColor = if (designed) cleanSpec.panelTop else Color(0xE61A1624),
            shape = RoundedCornerShape(if (designed) cleanSpec.cardRadius else 28.dp),
            tonalElevation = 0.dp,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(46.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = .07f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Cloud,
                            contentDescription = null,
                            tint = weatherText,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Väder",
                        color = weatherText,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            text = {
                when {
                    weatherLoading -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("Hämtar aktuellt väder…", color = weatherMuted)
                        }
                    }

                    weather != null -> {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                "${weather!!.temperatureC}°",
                                color = weatherText,
                                fontSize = 40.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                weather!!.description,
                                color = weatherMuted,
                                fontSize = 16.sp,
                            )
                            Text(
                                "Aktuellt väder för din nuvarande plats.",
                                color = if (designed) weatherMuted.copy(alpha = .78f) else Color.White.copy(alpha = .52f),
                                fontSize = 11.sp,
                            )
                        }
                    }

                    else -> {
                        Text(
                            weatherError
                                ?: if (hasWeatherLocationPermission()) {
                                    "Kunde inte hämta vädret just nu."
                                } else {
                                    "Tillåt platsåtkomst för att visa aktuellt väder."
                                },
                            color = weatherMuted,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showWeatherDetails = false }) {
                    Text("Stäng", color = weatherAccent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                if (hasWeatherLocationPermission()) {
                    TextButton(
                        enabled = !weatherLoading,
                        onClick = {
                            forceWeatherRefresh = true
                            weatherRefreshRequest++
                        },
                    ) {
                        Text("Uppdatera", color = weatherAccent)
                    }
                }
            },
        )
    }
    }
}

@Composable
private fun NordicDayPlannerScreen(
    selectedDate: LocalDate,
    today: LocalDate,
    events: List<SyncEvent>,
    members: Map<String, SyncMember>,
    shopping: List<SyncShoppingItem>,
    todos: List<SyncTodoItem>,
    weather: CleanWeatherSnapshot?,
    weatherLoading: Boolean,
    locale: Locale,
    onSelectDate: (LocalDate) -> Unit,
    onSearch: () -> Unit,
    onAdd: () -> Unit,
    onMenu: () -> Unit,
    onFamily: () -> Unit,
    onWeather: () -> Unit,
    onOpenEvent: (SyncEvent) -> Unit,
    onShowAll: () -> Unit,
    onOpenTodo: () -> Unit,
    onOpenShopping: () -> Unit,
) {
    val theme = LocalCleanVisualTheme.current
    val spec = LocalCleanThemeSpec.current
    val darkMode = theme == CleanVisualTheme.NORDIC_DAY_PLANNER_DARK
    val paper = if (darkMode) spec.backgroundTop else Color(0xFFFFFEFA)
    val muted = if (darkMode) spec.muted else Color(0xFF71808B)
    val blueDeep = if (darkMode) spec.accentStrong else Color(0xFF0875A8)
    val railBlue = if (darkMode) spec.accentStrong else Color(0xFF087EAF)
    val line = if (darkMode) spec.border else Color(0x18243F55)
    val textPrimary = if (darkMode) spec.text else Color(0xFF17334A)
    val textSecondary = if (darkMode) spec.muted else Color(0xFF8A97A3)
    val cardSurface = if (darkMode) spec.panelTop else Color.White
    val selectedFill = if (darkMode) spec.accent.copy(alpha = .16f) else Color(0xFFE5F2FC)
    val todayFill = if (darkMode) spec.accent.copy(alpha = .08f) else Color(0xFFF2F8FC)
    val openShopping = remember(shopping) { shopping.filterNot { it.checked } }
    val openTodos = remember(todos) { todos.filterNot { it.checked } }
    val eventsByDate = remember(events) { events.groupBy { it.date } }
    val selectedDayEvents =
        remember(events, selectedDate) {
            events
                .filter { it.date == selectedDate }
                .sortedWith(compareBy<SyncEvent> { it.time }.thenBy { it.title })
        }
    val selectedGroupedEvents =
        remember(selectedDayEvents) {
            selectedDayEvents
                .groupBy { it.memberId ?: ALL_FAMILY_MEMBER_ID }
                .values
                .map { personEvents ->
                    personEvents.sortedWith(
                        compareBy<SyncEvent> { it.time }.thenBy { it.title }
                    )
                }
                .sortedBy { personEvents ->
                    personEvents.minOfOrNull { it.time } ?: "99:99"
                }
                .flatten()
        }

    // Månadsvyn är en sidledes pager med sex fasta veckor så hela månaden syns samtidigt.
    val pagerStartMonth = remember(today) { YearMonth.from(today).minusYears(10) }
    val pagerMonthCount = 241
    val initialPagerPage =
        remember(selectedDate, pagerStartMonth) {
            ChronoUnit.MONTHS.between(pagerStartMonth, YearMonth.from(selectedDate))
                .toInt()
                .coerceIn(0, pagerMonthCount - 1)
        }
    val monthPagerState =
        rememberPagerState(
            initialPage = initialPagerPage,
            pageCount = { pagerMonthCount },
        )
    val pagerScope = rememberCoroutineScope()
    val displayedMonth =
        pagerStartMonth.plusMonths(monthPagerState.settledPage.toLong())
    val monthTitle =
        displayedMonth.month
            .getDisplayName(TextStyle.FULL, locale)
            .replaceFirstChar { it.uppercase(locale) } + " " + displayedMonth.year

    LaunchedEffect(selectedDate) {
        val targetPage =
            ChronoUnit.MONTHS.between(pagerStartMonth, YearMonth.from(selectedDate))
                .toInt()
                .coerceIn(0, pagerMonthCount - 1)
        if (targetPage != monthPagerState.currentPage) {
            monthPagerState.animateScrollToPage(targetPage)
        }
    }

    LaunchedEffect(monthPagerState.settledPage) {
        val pageMonth = pagerStartMonth.plusMonths(monthPagerState.settledPage.toLong())
        if (YearMonth.from(selectedDate) != pageMonth) {
            val day = minOf(selectedDate.dayOfMonth, pageMonth.lengthOfMonth())
            onSelectDate(pageMonth.atDay(day))
        }
    }

    val settledGridStart =
        remember(displayedMonth) {
            val first = displayedMonth.atDay(1)
            first.minusDays((first.dayOfWeek.value - 1).toLong())
        }
    val settledWeekStarts =
        remember(settledGridStart) {
            List(6) { weekIndex -> settledGridStart.plusWeeks(weekIndex.toLong()) }
        }

    Column(Modifier.fillMaxSize().background(paper)) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NordicHeaderButton(Icons.Default.Menu, "Meny", onMenu)
            Text(
                "Familjekalender",
                color = blueDeep,
                fontFamily = FontFamily.SansSerif,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            NordicHeaderButton(Icons.Default.Search, "Sök", onSearch)
            Spacer(Modifier.width(4.dp))
            NordicHeaderButton(Icons.Default.People, "Familj", onFamily)
        }

        Row(Modifier.fillMaxWidth().height(136.dp)) {
            Box(
                Modifier.width(54.dp).fillMaxHeight().background(railBlue),
                contentAlignment = Alignment.TopCenter,
            ) {
                Text(
                    selectedDate.month.getDisplayName(TextStyle.SHORT, locale)
                        .uppercase(locale)
                        .removeSuffix("."),
                    color = Color.White.copy(alpha = .72f),
                    fontSize = 7.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = .7.sp,
                    modifier = Modifier.padding(top = 20.dp),
                )
            }

            Box(
                Modifier.weight(1f)
                    .fillMaxHeight()
                    .background(
                        Brush.linearGradient(
                            if (darkMode) {
                                listOf(spec.accent, spec.accentStrong)
                            } else {
                                listOf(Color(0xFF53B4D7), Color(0xFF1494C7))
                            }
                        )
                    )
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        selectedDate.dayOfMonth.toString(),
                        color = Color.White,
                        fontSize = 58.sp,
                        lineHeight = 58.sp,
                        fontWeight = FontWeight.Light,
                    )
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.padding(top = 7.dp)) {
                        Text(
                            selectedDate.month.getDisplayName(TextStyle.FULL, locale),
                            color = Color.White.copy(alpha = .92f),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Light,
                        )
                        Text(
                            selectedDate.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
                                .replaceFirstChar { it.uppercase(locale) },
                            color = Color.White,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.Light,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.White.copy(alpha = .16f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = .24f)),
                            modifier =
                                Modifier.padding(top = 8.dp)
                                    .size(42.dp)
                                    .clickable(onClick = onAdd),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = "Lägg till",
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }

                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier =
                                Modifier.padding(top = 6.dp)
                                    .clickable(onClick = onWeather),
                        ) {
                            Icon(
                                Icons.Default.Cloud,
                                contentDescription = "Väder",
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                            Text(
                                if (weatherLoading) "…" else (weather?.temperatureC?.toString() ?: "–") + "°",
                                color = Color.White,
                                fontSize = 23.sp,
                                fontWeight = FontWeight.Light,
                            )
                            Text(
                                weather?.description ?: "Tryck för väder",
                                color = Color.White.copy(alpha = .82f),
                                fontSize = 9.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Text(
                    if (selectedDate == today) "En ny dag, nya möjligheter  ♥"
                    else "Familjens plan för dagen",
                    color = Color.White.copy(alpha = .88f),
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }
        }

        // Månadshuvudet är fast och bara själva månadsvyn deltar i sidbytet.
        Row(
            Modifier.fillMaxWidth().height(42.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(54.dp).fillMaxHeight().background(railBlue),
            )
            IconButton(
                onClick = {
                    pagerScope.launch {
                        monthPagerState.animateScrollToPage(
                            (monthPagerState.settledPage - 1).coerceAtLeast(0)
                        )
                    }
                },
                enabled = monthPagerState.settledPage > 0,
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    Icons.Default.ChevronLeft,
                    contentDescription = "Föregående månad",
                    tint = if (darkMode) muted else Color(0xFF657A89),
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                monthTitle,
                color = textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    pagerScope.launch {
                        monthPagerState.animateScrollToPage(
                            (monthPagerState.settledPage + 1)
                                .coerceAtMost(pagerMonthCount - 1)
                        )
                    }
                },
                enabled = monthPagerState.settledPage < pagerMonthCount - 1,
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = "Nästa månad",
                    tint = textPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Row(Modifier.fillMaxWidth().height(24.dp)) {
            Box(Modifier.width(54.dp).fillMaxHeight().background(railBlue))
            Row(
                Modifier.weight(1f).fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf("MÅ", "TI", "ON", "TO", "FR", "LÖ", "SÖ").forEach { label ->
                    Text(
                        label,
                        color = textSecondary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Row(
            // Sex kompakta veckor ryms samtidigt, så hela månaden är alltid synlig.
            Modifier.fillMaxWidth().height(264.dp),
        ) {
            // Veckonumren ligger fast och matchar exakt de sex synliga kalenderveckorna.
            Column(
                modifier = Modifier.width(54.dp).fillMaxHeight().background(railBlue),
            ) {
                settledWeekStarts.forEach { weekStart ->
                    val weekNumber =
                        weekStart.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear())
                    Box(
                        Modifier.fillMaxWidth().height(44.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "v$weekNumber",
                            color = Color.White.copy(alpha = .72f),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Bara själva månadens dagrutor glider sidledes.
            HorizontalPager(
                state = monthPagerState,
                modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds(),
                pageSpacing = 6.dp,
            ) { page ->
                val pageMonth = pagerStartMonth.plusMonths(page.toLong())
                val firstOfMonth = pageMonth.atDay(1)
                val gridStart =
                    firstOfMonth.minusDays((firstOfMonth.dayOfWeek.value - 1).toLong())

                Box(
                    Modifier.fillMaxSize().clipToBounds(),
                ) {
                    // Sex fasta veckor. Datumrutorna rör sig bara vid sidledes månadsbyte.
                    Column(
                        Modifier.fillMaxWidth()
                    ) {
                        repeat(6) { weekIndex ->
                            val weekStart = gridStart.plusWeeks(weekIndex.toLong())
                            Row(Modifier.fillMaxWidth().height(44.dp)) {
                                repeat(7) { column ->
                                    val date = weekStart.plusDays(column.toLong())
                                    val inMonth = YearMonth.from(date) == pageMonth
                                    val isSelected = date == selectedDate
                                    val isToday = date == today
                                    val dayEvents = eventsByDate[date].orEmpty()
                                    val hasBirthday = dayEvents.any(::isNordicBirthdayEvent)
                                    val eventColors =
                                        dayEvents
                                            .filterNot(::isNordicBirthdayEvent)
                                            .map { event ->
                                                when {
                                                    event.memberId == ALL_FAMILY_MEMBER_ID ->
                                                        Color(0xFFDFB522)
                                                    event.memberId?.let(members::get) != null ->
                                                        Color(
                                                            members.getValue(event.memberId!!).colorArgb.toInt()
                                                        )
                                                    isCleanReminderEvent(event) ->
                                                        Color(0xFFCE75A2)
                                                    else -> Color(0xFF218FC3)
                                                }
                                            }
                                            .distinct()
                                    val visibleColors = eventColors.take(3)
                                    val extraCount =
                                        (eventColors.size - visibleColors.size).coerceAtLeast(0)

                                    Box(
                                        Modifier.weight(1f)
                                            .fillMaxHeight()
                                            .padding(1.5.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                when {
                                                    isSelected -> selectedFill
                                                    isToday -> todayFill
                                                    else -> Color.Transparent
                                                }
                                            )
                                            .border(
                                                width = if (isSelected || isToday) 1.dp else 0.dp,
                                                color =
                                                    when {
                                                        isSelected -> if (darkMode) spec.accentStrong else Color(0xFF8ECBF0)
                                                        isToday -> if (darkMode) spec.accent else Color(0xFF1494C7)
                                                        else -> Color.Transparent
                                                    },
                                                shape = RoundedCornerShape(10.dp),
                                            )
                                            .clickable { onSelectDate(date) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (hasBirthday) {
                                            Canvas(
                                                modifier =
                                                    Modifier.align(Alignment.TopCenter)
                                                        .padding(top = 1.dp)
                                                        .width(19.dp)
                                                        .height(7.dp)
                                            ) {
                                                val stroke = 1.35.dp.toPx()
                                                val inset = stroke / 2f
                                                val arcBox =
                                                    androidx.compose.ui.geometry.Rect(
                                                        inset,
                                                        inset,
                                                        size.width - inset,
                                                        size.height * 1.9f,
                                                    )
                                                listOf(
                                                    Color(0xFFFF5A67),
                                                    Color(0xFFFFA63D),
                                                    Color(0xFFFFE45C),
                                                    Color(0xFF55D98B),
                                                    Color(0xFF55B8FF),
                                                    Color(0xFFA66CFF),
                                                ).forEachIndexed { index, color ->
                                                    val offset = index * stroke * .72f
                                                    drawArc(
                                                        color = color,
                                                        startAngle = 180f,
                                                        sweepAngle = 180f,
                                                        useCenter = false,
                                                        topLeft =
                                                            androidx.compose.ui.geometry.Offset(
                                                                arcBox.left + offset,
                                                                arcBox.top + offset,
                                                            ),
                                                        size =
                                                            androidx.compose.ui.geometry.Size(
                                                                (arcBox.width - offset * 2f)
                                                                    .coerceAtLeast(0f),
                                                                (arcBox.height - offset * 2f)
                                                                    .coerceAtLeast(0f),
                                                            ),
                                                        style =
                                                            androidx.compose.ui.graphics.drawscope.Stroke(
                                                                width = stroke
                                                            ),
                                                    )
                                                }
                                            }
                                        }

                                        // Datumet har en helt fast position och samma
                                        // typografiska höjd i alla rutor. Aktiviteter,
                                        // +antal och födelsedagsregnbåge kan därför aldrig
                                        // flytta datumtexten.
                                        Text(
                                            date.dayOfMonth.toString(),
                                            color =
                                                when {
                                                    isSelected -> blueDeep
                                                    isToday -> blueDeep
                                                    inMonth -> textPrimary
                                                    else -> if (darkMode) spec.muted.copy(alpha = .62f) else Color(0xFFA9B2BA)
                                                },
                                            fontSize = 13.sp,
                                            lineHeight = 16.sp,
                                            fontWeight =
                                                if (isSelected || isToday) FontWeight.Bold
                                                else FontWeight.Medium,
                                            textAlign = TextAlign.Center,
                                            modifier =
                                                Modifier.align(Alignment.TopCenter)
                                                    .padding(top = 10.dp)
                                                    .height(16.dp),
                                        )

                                        if (visibleColors.isNotEmpty()) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier =
                                                    Modifier.align(Alignment.BottomCenter)
                                                        .height(9.dp)
                                                        .padding(bottom = 2.dp),
                                            ) {
                                                visibleColors.forEach { dotColor ->
                                                    Box(
                                                        Modifier.size(4.5.dp)
                                                            .clip(CircleShape)
                                                            .background(dotColor)
                                                    )
                                                }
                                                if (extraCount > 0) {
                                                    Text(
                                                        "+$extraCount",
                                                        color = muted,
                                                        fontSize = 5.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                }
                                            }
                                        } else if (isToday) {
                                            Box(
                                                Modifier.align(Alignment.BottomCenter)
                                                    .padding(bottom = 3.dp)
                                                    .width(13.dp)
                                                    .height(2.dp)
                                                    .clip(RoundedCornerShape(50))
                                                    .background(blueDeep)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Aktiviteter och snabbkort får en egen scroll-yta. Den är helt frikopplad
        // från veckoscrollen ovan, så ett svep i kalendern kan inte dra med hela sidan.
        Column(
            Modifier.weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            Surface(
                color = cardSurface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0x1A24425D)),
                shadowElevation = 1.dp,
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = 9.dp),
            ) {
                Column(Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            selectedDate.dayOfMonth.toString(),
                            color = blueDeep,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            selectedDate.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
                                .replaceFirstChar { it.uppercase(locale) },
                            color = textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (selectedDayEvents.size == 1) "1 aktivitet"
                            else "${selectedDayEvents.size} aktiviteter",
                            color = muted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (selectedDayEvents.size > 3) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = "Visa alla aktiviteter",
                                tint = if (darkMode) muted else Color(0xFF6E7E89),
                                modifier =
                                    Modifier.size(18.dp)
                                        .clickable(onClick = onShowAll),
                            )
                        }
                    }

                    if (selectedDayEvents.isEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().height(52.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                "Inga aktiviteter den här dagen",
                                color = muted,
                                fontSize = 11.sp,
                            )
                        }
                    } else {
                        val visible = selectedGroupedEvents.take(3)
                        visible.forEachIndexed { index, event ->
                            NordicAgendaRow(
                                event = event,
                                member = event.memberId?.let(members::get),
                                today = today,
                                onClick = { onOpenEvent(event) },
                            )
                            if (index < visible.lastIndex) {
                                HorizontalDivider(color = line, thickness = .7.dp)
                            }
                        }
                        if (selectedDayEvents.size > visible.size) {
                            TextButton(
                                onClick = onShowAll,
                                modifier = Modifier.align(Alignment.End),
                            ) {
                                Text(
                                    "Visa alla ${selectedDayEvents.size} aktiviteter",
                                    color = blueDeep,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NordicQuickCard(
                    title = "Att göra",
                    count = openTodos.size,
                    icon = Icons.Default.CheckCircle,
                    rows = openTodos.take(3).map { it.title },
                    tint = Color(0xFFE9F5FA),
                    accent = blueDeep,
                    onClick = onOpenTodo,
                    modifier = Modifier.weight(1f),
                )
                NordicQuickCard(
                    title = "Inköp",
                    count = openShopping.size,
                    icon = Icons.Default.ShoppingCart,
                    rows = openShopping.take(3).map { it.name },
                    tint = Color(0xFFFFF2DD),
                    accent = Color(0xFF9D7729),
                    onClick = onOpenShopping,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun NordicHeaderButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    val darkMode = LocalCleanVisualTheme.current == CleanVisualTheme.NORDIC_DAY_PLANNER_DARK
    val spec = LocalCleanThemeSpec.current
    IconButton(onClick = onClick, modifier = Modifier.size(38.dp)) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (darkMode) spec.text else Color(0xFF17334A),
            modifier = Modifier.size(23.dp),
        )
    }
}

@Composable
private fun NordicAgendaRow(
    event: SyncEvent,
    member: SyncMember?,
    today: LocalDate,
    onClick: () -> Unit,
) {
    val darkMode = LocalCleanVisualTheme.current == CleanVisualTheme.NORDIC_DAY_PLANNER_DARK
    val spec = LocalCleanThemeSpec.current
    val pickup = agendaPickupFor(event, today)
    val accent =
        when {
            event.memberId == ALL_FAMILY_MEMBER_ID -> Color(0xFFDFB522)
            member != null -> Color(member.colorArgb.toInt())
            isCleanReminderEvent(event) -> Color(0xFFCE75A2)
            darkMode -> spec.accent
            else -> Color(0xFF218FC3)
        }
    val subtitle =
        when {
            event.memberId == ALL_FAMILY_MEMBER_ID -> "Hela familjen"
            member != null -> member.name
            isCleanReminderEvent(event) -> "Påminnelse"
            isLaundryEvent(event) -> "Tvätt"
            else -> "Familjen"
        }

    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 49.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            cleanEventTime(event).replace("Ingen tid", "—"),
            color = if (darkMode) spec.muted else Color(0xFF385269),
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = Modifier.width(82.dp),
        )
        Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(7.dp))
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(accent.copy(alpha = .14f)),
            contentAlignment = Alignment.Center,
        ) {
            if (isLaundryEvent(event)) {
                Image(
                    painter = painterResource(R.drawable.ic_laundry_machine),
                    contentDescription = "Tvätt",
                    modifier = Modifier.size(21.dp),
                )
            } else {
                Icon(
                    Icons.Default.CalendarMonth,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                cleanEventTitle(event).ifBlank { "Aktivitet" },
                color = if (darkMode) spec.text else Color(0xFF17334A),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                color = if (darkMode) spec.muted else Color(0xFF7A878E),
                fontSize = 9.sp,
                maxLines = 1,
            )
            val detailColor = if (darkMode) spec.text else Color(0xFF17334A)
            pickup?.let { Text(it.text, color = detailColor, fontSize = 11.sp) }
            otherAgendaHandoffCaption(event)?.let { Text(it, color = detailColor, fontSize = 10.sp) }
            AgendaPackingLabel(event, detailColor)
            AgendaSyncLabel(event, detailColor)
            ChooseAgendaPickup(event, pickup, detailColor)
        }
        Icon(
            Icons.Default.ChevronRight,
            contentDescription = "Öppna aktivitet",
            tint =
                if (darkMode) spec.text.copy(alpha = .48f)
                else Color(0xFF17334A).copy(alpha = .48f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun NordicQuickCard(
    title: String,
    count: Int,
    icon: ImageVector,
    rows: List<String>,
    tint: Color,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val darkMode = LocalCleanVisualTheme.current == CleanVisualTheme.NORDIC_DAY_PLANNER_DARK
    val spec = LocalCleanThemeSpec.current
    val cardTint = if (darkMode) spec.panelTop else tint
    val titleColor = if (darkMode) spec.text else Color(0xFF17334A)
    val mutedColor = if (darkMode) spec.muted else Color(0xFF77828A)

    Surface(
        modifier = modifier.height(118.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = cardTint,
        border = BorderStroke(1.dp, if (darkMode) spec.border else accent.copy(alpha = .10f)),
        shadowElevation = 1.dp,
    ) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text(
                    title,
                    color = titleColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Surface(shape = CircleShape, color = accent) {
                    Text(
                        count.toString(),
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
                Spacer(Modifier.width(3.dp))
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = "Öppna " + title,
                    tint = titleColor.copy(alpha = .58f),
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            if (rows.isEmpty()) {
                Text("Inget kvar", color = mutedColor, fontSize = 9.sp)
            } else {
                rows.forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(10.dp)
                                .border(
                                    1.dp,
                                    if (darkMode) spec.muted else Color(0xFF5D6B74),
                                    CircleShape,
                                )
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            row,
                            color = if (darkMode) spec.text.copy(alpha = .78f) else Color(0xFF3A4B58),
                            fontSize = 9.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanSummaryStrip(
    selectedDate: LocalDate,
    today: LocalDate,
    dayCount: Int,
    weekCount: Int,
    conflictCount: Int,
    reminderCount: Int,
    onToday: () -> Unit,
    onWeek: () -> Unit,
    onConflicts: () -> Unit,
    onReminders: () -> Unit,
) {
    val spec = LocalCleanThemeSpec.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CleanSummaryTile(
            label =
                if (selectedDate == today) "IDAG"
                else selectedDate.dayOfWeek
                    .getDisplayName(TextStyle.SHORT, Locale("sv", "SE"))
                    .uppercase(Locale("sv", "SE"))
                    .take(3),
            value = dayCount.toString(),
            helper =
                selectedDate.format(DateTimeFormatter.ofPattern("d/M")) +
                    if (dayCount == 1) " · aktivitet" else " · aktiviteter",
            icon = Icons.Default.CalendarMonth,
            accent = spec.accentStrong,
            onClick = onToday,
            modifier = Modifier.weight(1f),
        )
        CleanSummaryTile(
            label = "VECKAN",
            value = weekCount.toString(),
            helper = if (weekCount == 1) "aktivitet" else "aktiviteter",
            icon = Icons.Default.BarChart,
            accent = spec.secondary,
            onClick = onWeek,
            modifier = Modifier.weight(1f),
        )
        CleanSummaryTile(
            label = "KROCKAR",
            value = conflictCount.toString(),
            helper = if (conflictCount == 0) "lugnt" else "att se över",
            icon = Icons.Default.WarningAmber,
            accent = if (conflictCount > 0) spec.warning else spec.accentStrong,
            onClick = onConflicts,
            modifier = Modifier.weight(1f),
        )
        CleanSummaryTile(
            label = "PÅMINN.",
            value = reminderCount.toString(),
            helper = if (reminderCount == 1) "påminnelse" else "påminnelser",
            icon = Icons.Default.Notifications,
            accent = spec.info,
            onClick = onReminders,
            modifier = Modifier.weight(1f),
        )
    }
}
@Composable
private fun CleanSummaryTile(
    label: String,
    value: String,
    helper: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spec = LocalCleanThemeSpec.current
    val theme = LocalCleanVisualTheme.current
    val shape = RoundedCornerShape(spec.cardRadius)
    val brutalAccentCard =
        theme == CleanVisualTheme.BRUTALIST && (label == "IDAG" || label == "KROCKAR")
    val tileColors =
        if (brutalAccentCard) {
            listOf(spec.accent, spec.accent, spec.accent)
        } else {
            listOf(spec.panelTop, spec.panelMid, spec.panelBottom)
        }
    val effectiveAccent = if (brutalAccentCard) spec.text else accent
    val tileText = spec.text

    Box(
        modifier
            .height(96.dp)
            .shadow(spec.shadow, shape, clip = false)
            .clip(shape)
            .background(Brush.verticalGradient(tileColors))
            .border(
                width = if (theme == CleanVisualTheme.BRUTALIST) 1.6.dp else 1.dp,
                color = spec.border,
                shape = shape,
            )
            .clickable(onClick = onClick)
    ) {
        if (theme == CleanVisualTheme.OAK_WOOD) {
            OakPhotographicSurface(Modifier.matchParentSize(), opacity = .19f)
        }
        Box(
            Modifier.fillMaxWidth()
                .height(if (theme == CleanVisualTheme.BRUTALIST) 2.dp else 1.dp)
                .background(tileText.copy(alpha = if (theme == CleanVisualTheme.CURRENT) .36f else .14f))
                .align(Alignment.TopCenter)
        )
        Column(
            Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    color = tileText.copy(alpha = .82f),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = .7.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.size(24.dp)
                        .clip(if (theme == CleanVisualTheme.BRUTALIST || theme == CleanVisualTheme.SWISS) RoundedCornerShape(2.dp) else CircleShape)
                        .background(effectiveAccent.copy(alpha = .16f))
                        .border(
                            1.dp,
                            effectiveAccent.copy(alpha = .44f),
                            if (theme == CleanVisualTheme.BRUTALIST || theme == CleanVisualTheme.SWISS) RoundedCornerShape(2.dp) else CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = effectiveAccent,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Text(
                value,
                color =
                    if (theme != CleanVisualTheme.BRUTALIST &&
                        label == "KROCKAR" &&
                        value == "0"
                    ) spec.accentStrong else tileText,
                fontSize = 25.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
            )
            Text(
                helper,
                color = tileText.copy(alpha = .66f),
                fontSize = 8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
@Composable
private fun CleanSummaryDialog(
    kind: CleanSummaryKind,
    selectedDate: LocalDate,
    today: LocalDate,
    weekStart: LocalDate,
    weekEnd: LocalDate,
    dayActivities: List<SyncEvent>,
    weekActivities: List<SyncEvent>,
    conflicts: List<CalendarConflict>,
    reminders: List<SyncEvent>,
    memberById: Map<String, SyncMember>,
    locale: Locale,
    onDismiss: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onOpenEvent: (SyncEvent) -> Unit,
) {
    val title =
        when (kind) {
            CleanSummaryKind.TODAY -> "Dagens agenda"
            CleanSummaryKind.WEEK -> "Veckan"
            CleanSummaryKind.CONFLICTS -> "Krockar"
            CleanSummaryKind.REMINDERS -> "Påminnelser"
        }
    val subtitle =
        when (kind) {
            CleanSummaryKind.TODAY ->
                selectedDate.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
                    .replaceFirstChar { it.uppercase(locale) }

            else ->
                weekStart.format(DateTimeFormatter.ofPattern("d MMM", locale)) +
                    " – " +
                    weekEnd.format(DateTimeFormatter.ofPattern("d MMM", locale))
        }


    val designerTheme = LocalCleanVisualTheme.current
    val openPickup = LocalOpenAgendaPickup.current
    val attention = if (kind == CleanSummaryKind.WEEK) {
        val changes = LocalWeekCalendarChanges.current
        val handoffs = LocalCalendarHandoffs.current
        val names = LocalCalendarHandoffNames.current
        remember(weekActivities, conflicts, changes, handoffs, names, today, weekStart, weekEnd) {
            weekAttention(weekActivities, conflicts, changes, handoffs, names, today, weekStart, weekEnd)
        }
    } else emptyList()
    val openAttention: (WeekAttention) -> Unit = { item ->
        val event = item.event
        onSelectDate(event?.date ?: item.openDate)
        onDismiss()
        if (event != null) {
            if (item.assignPickup && openPickup != null) openPickup(event)
            else onOpenEvent(event)
        }
    }
    if (isDesignedCleanTheme(designerTheme)) {
        DesignedCleanSummaryDialog(
            theme = designerTheme,
            heading = title,
            subtitle = subtitle,
            kind = kind.name,
            events = when (kind) {
                CleanSummaryKind.TODAY -> dayActivities
                CleanSummaryKind.WEEK -> weekActivities
                CleanSummaryKind.REMINDERS -> reminders
                CleanSummaryKind.CONFLICTS -> emptyList()
            },
            conflicts = conflicts,
            attention = attention,
            onAttentionClick = openAttention,
            members = memberById,
            locale = locale,
            onDismiss = onDismiss,
            onSelectDate = onSelectDate,
            onEventClick = onOpenEvent,
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xE61A1624),
        shape = RoundedCornerShape(28.dp),
        tonalElevation = 0.dp,
        title = {
            Column {
                Text(title, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = CleanMuted, fontSize = 11.sp)
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (kind) {
                    CleanSummaryKind.TODAY -> {
                        if (dayActivities.isEmpty()) {
                            CleanSummaryEmpty("Inga aktiviteter den här dagen.")
                        } else {
                            CleanGroupedActivityList(
                                events = dayActivities,
                                memberById = memberById,
                                onOpenEvent = onOpenEvent,
                            )
                        }
                    }

                    CleanSummaryKind.WEEK -> {
                        WeekAttentionSection(attention, locale, Color.White, CleanMuted, CleanPurpleBright,
                            CleanBorder, openAttention)
                        if (weekActivities.isEmpty()) {
                            CleanSummaryEmpty("Inga kommande aktiviteter den här veckan.")
                        } else {
                            weekActivities.groupBy { it.date }.toSortedMap().forEach { (date, dayEvents) ->
                                Text(
                                    date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
                                        .replaceFirstChar { it.uppercase(locale) },
                                    color = CleanPurpleBright,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onSelectDate(date)
                                            onDismiss()
                                        }
                                        .padding(top = 6.dp, bottom = 3.dp),
                                )
                                CleanGroupedActivityList(
                                    events = dayEvents,
                                    memberById = memberById,
                                    onOpenEvent = onOpenEvent,
                                )
                            }
                        }
                    }

                    CleanSummaryKind.CONFLICTS -> {
                        if (conflicts.isEmpty()) {
                            CleanSummaryEmpty("Inga kommande krockar den här veckan.")
                        } else {
                            conflicts.forEach { conflict ->
                                Surface(
                                    color = Color(0xFFFF6B78).copy(alpha = .09f),
                                    shape = RoundedCornerShape(18.dp),
                                    border = BorderStroke(1.dp, Color(0xFFFF8A94).copy(alpha = .24f)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(
                                            conflict.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
                                                .replaceFirstChar { it.uppercase(locale) },
                                            color = Color(0xFFFFB1B8),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            conflict.message,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Spacer(Modifier.height(5.dp))
                                        listOf(conflict.first, conflict.second)
                                            .distinctBy { it.id }
                                            .forEach { event ->
                                                Text(
                                                    "${cleanEventTime(event)} · ${eventTitleWithHandoffs(event, cleanEventTitle(event))}  ›",
                                                    color = Color(0xFFFFB1B8),
                                                    fontSize = 11.sp,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { onOpenEvent(event) }
                                                        .padding(vertical = 4.dp),
                                                )
                                            }
                                    }
                                }
                            }
                        }
                    }

                    CleanSummaryKind.REMINDERS -> {
                        if (reminders.isEmpty()) {
                            CleanSummaryEmpty("Inga kommande påminnelser den här veckan.")
                        } else {
                            reminders.forEach { event ->
                                CleanSummaryEventRow(
                                    event = event,
                                    member = event.memberId?.let(memberById::get),
                                    locale = locale,
                                    showDate = true,
                                    reminder = true,
                                    onClick = { onOpenEvent(event) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Stäng", color = CleanPurpleBright) }
        },
    )
}

@Composable
private fun CleanSummaryEmpty(text: String) {
    Surface(
        color = Color.White.copy(alpha = .045f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text,
            color = CleanMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(14.dp),
        )
    }
}

@Composable
private fun CleanGroupedActivityList(
    events: List<SyncEvent>,
    memberById: Map<String, SyncMember>,
    onOpenEvent: (SyncEvent) -> Unit,
) {
    val grouped =
        events
            .groupBy { it.memberId ?: ALL_FAMILY_MEMBER_ID }
            .entries
            .sortedBy { entry -> entry.value.minOfOrNull { it.time } ?: "99:99" }

    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        grouped.forEach { (memberKey, rawEvents) ->
            val personEvents =
                rawEvents.sortedWith(compareBy<SyncEvent> { it.time }.thenBy { it.title })
            val member = memberById[memberKey]
            val memberName =
                if (memberKey == ALL_FAMILY_MEMBER_ID) "Hela familjen"
                else member?.name ?: "Övrigt"
            val accent =
                if (memberKey == ALL_FAMILY_MEMBER_ID) Color(0xFFFFD75E)
                else member?.let { Color(it.colorArgb.toInt()) } ?: CleanPurpleBright

            if (personEvents.size == 1) {
                val event = personEvents.first()
                Surface(
                    color = Color.White.copy(alpha = .045f),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = .22f)),
                    modifier = Modifier.fillMaxWidth().clickable { onOpenEvent(event) },
                ) {
                    Row(
                        Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(34.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = .20f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier.size(8.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                eventLabelWithHandoffs(event, cleanEventTitle(event)),
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = eventTitleMaxLines(event),
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${cleanEventTime(event)} · $memberName",
                                color = CleanMuted,
                                fontSize = 11.sp,
                            )
                        }
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = .38f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            } else {
                val firstStart = personEvents.first().time.ifBlank { "Hela dagen" }
                val lastEvent = personEvents.last()
                val lastTime =
                    lastEvent.endTime?.takeIf { it.isNotBlank() }
                        ?: lastEvent.time.ifBlank { "Hela dagen" }
                val span =
                    if (firstStart == lastTime) firstStart else "$firstStart–$lastTime"

                Surface(
                    color = Color.White.copy(alpha = .045f),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = .28f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 13.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(36.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = .20f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.size(9.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    memberName,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "${personEvents.size} aktiviteter · $span",
                                    color = CleanMuted,
                                    fontSize = 10.sp,
                                )
                            }
                        }

                        personEvents.forEachIndexed { index, event ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = Color.White.copy(alpha = .055f),
                                    thickness = .5.dp,
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { onOpenEvent(event) }
                                    .padding(horizontal = 13.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    cleanEventTime(event),
                                    color = Color.White.copy(alpha = .72f),
                                    fontSize = 11.sp,
                                    modifier = Modifier.width(88.dp),
                                )
                                Box(
                                    Modifier.width(3.dp)
                                        .height(30.dp)
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(accent.copy(alpha = .70f))
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    eventLabelWithHandoffs(event, cleanEventTitle(event)),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = eventTitleMaxLines(event),
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = .34f),
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanSummaryEventRow(
    event: SyncEvent,
    member: SyncMember?,
    locale: Locale,
    showDate: Boolean,
    reminder: Boolean = false,
    onClick: () -> Unit,
) {
    val accent =
        when {
            reminder -> Color(0xFF8FB8FF)
            member != null -> Color(member.colorArgb.toInt())
            event.memberId == ALL_FAMILY_MEMBER_ID -> Color(0xFFFFD75E)
            else -> CleanPurpleBright
        }
    val memberName =
        when {
            event.memberId == ALL_FAMILY_MEMBER_ID -> "Hela familjen"
            member != null -> member.name
            else -> "Familjen"
        }
    Surface(
        color = Color.White.copy(alpha = .045f),
        shape = RoundedCornerShape(17.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = .18f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(3.dp)
                    .height(38.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(accent)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.width(if (showDate) 88.dp else 64.dp)) {
                if (showDate) {
                    Text(
                        event.date.format(DateTimeFormatter.ofPattern("EEE d/M", locale))
                            .replaceFirstChar { it.uppercase(locale) },
                        color = CleanMuted,
                        fontSize = 9.sp,
                    )
                }
                Text(
                    event.time.ifBlank { "Hela dagen" },
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (isLaundryEvent(event)) {
                Image(
                    painter = painterResource(R.drawable.ic_laundry_machine),
                    contentDescription = "Tvätt",
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    eventLabelWithHandoffs(event, cleanEventTitle(event).removePrefix("🔔").trim()),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = eventTitleMaxLines(event),
                    overflow = TextOverflow.Ellipsis,
                )
                Text(memberName, color = CleanMuted, fontSize = 9.sp)
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = .38f),
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun CleanHeader(onSearch: () -> Unit, onAdd: () -> Unit) {
    val spec = LocalCleanThemeSpec.current
    val theme = LocalCleanVisualTheme.current
    val oak = theme == CleanVisualTheme.OAK_WOOD
    val headerText = if (oak) Color(0xFF332013) else spec.text
    val headerMuted = if (oak) Color(0xFF593B26) else spec.muted
    val actionShape =
        if (theme == CleanVisualTheme.BRUTALIST || theme == CleanVisualTheme.SWISS) {
            RoundedCornerShape(spec.buttonRadius)
        } else {
            CircleShape
        }
    val title =
        if (theme == CleanVisualTheme.BRUTALIST) "FAMILJEKALENDER" else "Familjekalender"

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    color = headerText,
                    fontFamily = spec.titleFont,
                    fontSize = if (theme == CleanVisualTheme.BRUTALIST) 25.sp else 30.sp,
                    fontWeight = spec.titleWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "♡",
                    color = if (oak) Color(0xFF7D4625) else spec.accentStrong,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                "TILLSAMMANS VARJE DAG",
                color = headerMuted.copy(alpha = .95f),
                fontSize = 9.sp,
                letterSpacing = if (theme == CleanVisualTheme.BRUTALIST) 2.5.sp else 2.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(42.dp)
                    .shadow(spec.shadow.coerceAtMost(7.dp), actionShape, clip = false)
                    .clip(actionShape)
                    .background(
                        Brush.verticalGradient(
                            if (theme == CleanVisualTheme.CURRENT) {
                                listOf(
                                    Color.White.copy(alpha = .24f),
                                    Color(0xB91D1B23),
                                )
                            } else {
                                listOf(spec.panelTop, spec.panelBottom)
                            }
                        )
                    )
                    .border(
                        1.dp,
                        if (theme == CleanVisualTheme.CURRENT) {
                            Color.White.copy(alpha = .28f)
                        } else {
                            spec.border
                        },
                        actionShape,
                    )
                    .clickable(onClick = onSearch),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = "Sök",
                    tint = spec.text,
                    modifier = Modifier.size(21.dp),
                )
            }
            Box(
                Modifier.size(50.dp)
                    .shadow(spec.shadow, actionShape, clip = false)
                    .clip(actionShape)
                    .background(
                        Brush.verticalGradient(
                            if (theme == CleanVisualTheme.CURRENT) {
                                listOf(
                                    Color(0xFFC777FF),
                                    Color(0xFF8A43FF),
                                    Color(0xFF6A24DB),
                                )
                            } else {
                                listOf(spec.selectedTop, spec.selectedBottom)
                            }
                        )
                    )
                    .border(
                        1.2.dp,
                        if (theme == CleanVisualTheme.CURRENT) {
                            Color(0xFFE2C2FF)
                        } else {
                            spec.selectedBorder
                        },
                        actionShape,
                    )
                    .clickable(onClick = onAdd),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Lägg till aktivitet",
                    tint = spec.selectedText,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}
@Composable
private fun CleanCalendarCard(
    month: YearMonth,
    selectedDate: LocalDate,
    today: LocalDate,
    locale: Locale,
    eventsByDate: Map<LocalDate, List<SyncEvent>>,
    memberById: Map<String, SyncMember>,
    onSelect: (LocalDate) -> Unit,
    onMonthChange: (Long) -> Unit,
) {
    val spec = LocalCleanThemeSpec.current
    val theme = LocalCleanVisualTheme.current
    val isOak = theme == CleanVisualTheme.OAK_WOOD
    val calendarInk = if (isOak) Color(0xFF372417) else spec.text
    val calendarMuted = if (isOak) Color(0xFF826244) else spec.muted
    val calendarShape = RoundedCornerShape(spec.calendarRadius)
    val calendarColors =
        if (theme == CleanVisualTheme.CURRENT) {
            listOf(
                Color.White.copy(alpha = .16f),
                Color(0xCB23212A),
                Color(0xE319171F),
            )
        } else if (isOak) {
            // Same Current 32dp calendar container, finished as light oak parchment.
            listOf(
                Color(0xFFF7E7CB),
                Color(0xFFEFD4AC),
                Color(0xFFE2BE89),
            )
        } else {
            listOf(spec.panelTop, spec.panelMid, spec.panelBottom)
        }
    val calendarBorder =
        if (theme == CleanVisualTheme.CURRENT) Color.White.copy(alpha = .28f)
        else if (isOak) Color(0xB88A5934) else spec.border
    val scope = rememberCoroutineScope()
    val dragOffset = remember { Animatable(0f) }

    BoxWithConstraints(
        modifier =
            Modifier.fillMaxWidth()
                .shadow(
                    if (theme == CleanVisualTheme.CURRENT || isOak) 13.dp else spec.shadow,
                    calendarShape,
                    clip = false,
                )
                .clip(calendarShape)
                .background(Brush.verticalGradient(calendarColors))
                .border(
                    if (theme == CleanVisualTheme.BRUTALIST) 1.7.dp else 1.2.dp,
                    calendarBorder,
                    calendarShape,
                )
                .clipToBounds()
                .pointerInput(month) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            scope.launch {
                                dragOffset.snapTo(
                                    (dragOffset.value + amount).coerceIn(
                                        -size.width.toFloat(),
                                        size.width.toFloat(),
                                    )
                                )
                            }
                        },
                        onDragEnd = {
                            val widthPx = size.width.toFloat().coerceAtLeast(1f)
                            val threshold = widthPx * 0.14f
                            val delta =
                                when {
                                    dragOffset.value <= -threshold -> 1L
                                    dragOffset.value >= threshold -> -1L
                                    else -> 0L
                                }
                            scope.launch {
                                if (delta == 0L) {
                                    dragOffset.animateTo(0f, tween(180))
                                } else {
                                    val target = if (delta > 0) -widthPx else widthPx
                                    dragOffset.animateTo(target, tween(260))
                                    onMonthChange(delta)
                                    dragOffset.snapTo(0f)
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch { dragOffset.animateTo(0f, tween(180)) }
                        },
                    )
                },
    ) {
        if (isOak) {
            // A genuine photographed wood-fiber sample sits behind the same month grid.
            OakPhotographicSurface(Modifier.matchParentSize(), opacity = .12f)
        }
        Box(
            Modifier.fillMaxWidth().graphicsLayer {
                translationX = dragOffset.value
                alpha =
                    1f -
                        (kotlin.math.abs(dragOffset.value) /
                            constraints.maxWidth.coerceAtLeast(1)) * .12f
            }
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 11.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        month.month.getDisplayName(TextStyle.FULL, locale).replaceFirstChar {
                            it.uppercase(locale)
                        } + " ${month.year}",
                        color = calendarInk,
                        fontFamily =
                            if (theme == CleanVisualTheme.LUXURY_GOLD ||
                                theme == CleanVisualTheme.BIOPHILIC ||
                                theme == CleanVisualTheme.RETRO_70S ||
                                theme == CleanVisualTheme.JAPANDI
                            ) spec.titleFont else FontFamily.Default,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CleanMonthArrow(
                            icon = Icons.Default.ChevronLeft,
                            contentDescription = "Föregående månad",
                            onClick = { onMonthChange(-1) },
                        )
                        CleanMonthArrow(
                            icon = Icons.Default.ChevronRight,
                            contentDescription = "Nästa månad",
                            onClick = { onMonthChange(1) },
                        )
                    }
                }

                Spacer(Modifier.height(9.dp))

                val weekdays = listOf("MÅN", "TIS", "ONS", "TOR", "FRE", "LÖR", "SÖN")
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        "V",
                        color = calendarMuted.copy(alpha = .72f),
                        fontSize = 9.sp,
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(24.dp),
                    )
                    weekdays.forEach { day ->
                        Text(
                            day,
                            color = calendarMuted.copy(alpha = .95f),
                            fontSize = 9.sp,
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                val first = month.atDay(1)
                val gridStart = first.minusDays((first.dayOfWeek.value - 1).toLong())
                val weekFields = java.time.temporal.WeekFields.ISO
                repeat(6) { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val weekDate = gridStart.plusDays((row * 7).toLong())
                        Text(
                            weekDate.get(weekFields.weekOfWeekBasedYear()).toString(),
                            color = calendarMuted.copy(alpha = .70f),
                            fontSize = 9.sp,
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.width(24.dp),
                        )

                        repeat(7) { column ->
                            val date = gridStart.plusDays((row * 7 + column).toLong())
                            val inMonth = YearMonth.from(date) == month
                            val isSelected = date == selectedDate
                            val isToday = date == today
                            val dayEvents = eventsByDate[date].orEmpty()
                            val dayShape = RoundedCornerShape(spec.dayRadius)

                            val glassBrush =
                                when {
                                    isSelected ->
                                        Brush.verticalGradient(
                                            if (theme == CleanVisualTheme.CURRENT) {
                                                listOf(
                                                    Color(0xFFD07BFF),
                                                    Color(0xFF9E43FF),
                                                    Color(0xFF7224E7),
                                                )
                                            } else {
                                                listOf(spec.selectedTop, spec.selectedBottom)
                                            }
                                        )

                                    isToday ->
                                        Brush.verticalGradient(
                                            if (theme == CleanVisualTheme.CURRENT) {
                                                listOf(
                                                    Color.White.copy(alpha = .34f),
                                                    Color.White.copy(alpha = .16f),
                                                    Color.White.copy(alpha = .08f),
                                                )
                                            } else {
                                                listOf(
                                                    spec.accent.copy(alpha = .30f),
                                                    spec.accent.copy(alpha = .12f),
                                                    spec.dayBottom,
                                                )
                                            }
                                        )

                                    inMonth ->
                                        Brush.verticalGradient(
                                            if (theme == CleanVisualTheme.CURRENT) {
                                                listOf(
                                                    Color.White.copy(alpha = .18f),
                                                    Color.White.copy(alpha = .075f),
                                                    Color(0x16000000),
                                                )
                                            } else {
                                                listOf(spec.dayTop, spec.dayBottom)
                                            }
                                        )

                                    else ->
                                        Brush.verticalGradient(
                                            listOf(
                                                spec.dayTop.copy(alpha = .42f),
                                                spec.dayBottom.copy(alpha = .30f),
                                                Color.Transparent,
                                            )
                                        )
                                }

                            val glassBorder =
                                when {
                                    isSelected -> spec.selectedBorder
                                    isToday ->
                                        if (theme == CleanVisualTheme.CURRENT) {
                                            Color(0xFFB993FF).copy(alpha = .75f)
                                        } else {
                                            spec.accentStrong.copy(alpha = .78f)
                                        }
                                    inMonth -> spec.border
                                    else -> spec.border.copy(alpha = .42f)
                                }

                            Box(
                                modifier =
                                    Modifier.weight(1f)
                                        .height(50.dp)
                                        .padding(horizontal = 2.dp, vertical = 2.dp)
                                        .shadow(
                                            elevation =
                                                when {
                                                    isSelected -> 9.dp
                                                    isToday -> 5.dp
                                                    inMonth -> 2.dp
                                                    else -> 0.dp
                                                },
                                            shape = dayShape,
                                            clip = false,
                                        )
                                        .clip(dayShape)
                                        .background(glassBrush, dayShape)
                                        .border(
                                            width =
                                                when {
                                                    isSelected -> 1.7.dp
                                                    isToday -> 1.3.dp
                                                    else -> .9.dp
                                                },
                                            color = glassBorder,
                                            shape = dayShape,
                                        )
                                        .clickable { onSelect(date) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(.82f)
                                        .height(1.dp)
                                        .background(
                                            (if (isSelected) spec.selectedText else calendarInk).copy(
                                                alpha = if (isSelected) .54f else .18f
                                            )
                                        )
                                        .align(Alignment.TopCenter)
                                )

                                val hasBirthday =
                                    dayEvents.any { it.title.trimStart().startsWith("🌈") }
                                if (hasBirthday) {
                                    Canvas(
                                        modifier =
                                            Modifier.align(Alignment.TopCenter)
                                                .padding(top = 3.dp)
                                                .width(25.dp)
                                                .height(12.dp)
                                    ) {
                                        val stroke = 2.dp.toPx()
                                        val inset = stroke / 2f
                                        val arcBox =
                                            androidx.compose.ui.geometry.Rect(
                                                inset,
                                                inset,
                                                size.width - inset,
                                                size.height * 1.85f,
                                            )
                                        val rainbowColors =
                                            listOf(
                                                Color(0xFFFF5A67),
                                                Color(0xFFFFA63D),
                                                Color(0xFFFFE45C),
                                                Color(0xFF55D98B),
                                                Color(0xFF55B8FF),
                                                Color(0xFFA66CFF),
                                            )
                                        rainbowColors.forEachIndexed { index, color ->
                                            val offset = index * stroke * .72f
                                            drawArc(
                                                color = color,
                                                startAngle = 180f,
                                                sweepAngle = 180f,
                                                useCenter = false,
                                                topLeft =
                                                    Offset(
                                                        arcBox.left + offset,
                                                        arcBox.top + offset,
                                                    ),
                                                size =
                                                    androidx.compose.ui.geometry.Size(
                                                        arcBox.width - offset * 2f,
                                                        arcBox.height - offset * 2f,
                                                    ),
                                                style =
                                                    androidx.compose.ui.graphics.drawscope.Stroke(
                                                        width = stroke,
                                                        cap = StrokeCap.Round,
                                                    ),
                                            )
                                        }
                                    }
                                }

                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        date.dayOfMonth.toString(),
                                        color =
                                            when {
                                                isSelected -> spec.selectedText
                                                inMonth -> calendarInk
                                                else -> calendarMuted.copy(alpha = .52f)
                                            },
                                        fontSize = if (isSelected) 17.sp else 15.sp,
                                        fontWeight =
                                            when {
                                                isSelected -> FontWeight.ExtraBold
                                                isToday -> FontWeight.Bold
                                                inMonth -> FontWeight.SemiBold
                                                else -> FontWeight.Normal
                                            },
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        modifier = Modifier.height(6.dp),
                                    ) {
                                        dayEvents
                                            .filterNot { it.title.trimStart().startsWith("🌈") }
                                            .take(4)
                                            .forEach { event ->
                                                val dotColor =
                                                    memberById[event.memberId]?.let {
                                                        Color(it.colorArgb.toInt())
                                                    } ?: CleanPurpleBright
                                                Box(
                                                    Modifier.size(5.dp)
                                                        .clip(CircleShape)
                                                        .background(dotColor)
                                                )
                                            }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanMonthArrow(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val spec = LocalCleanThemeSpec.current
    val theme = LocalCleanVisualTheme.current
    val shape =
        if (theme == CleanVisualTheme.BRUTALIST || theme == CleanVisualTheme.SWISS) {
            RoundedCornerShape(spec.buttonRadius)
        } else {
            CircleShape
        }
    Box(
        Modifier.size(40.dp)
            .shadow(spec.shadow.coerceAtMost(5.dp), shape, clip = false)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(spec.panelTop, spec.panelBottom)
                )
            )
            .border(1.dp, spec.border, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = spec.text,
            modifier = Modifier.size(24.dp),
        )
    }
}
@Composable
private fun SingleGlassArrowButton(
    glyph: String,
    description: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(15.dp)
    Box(
        modifier = Modifier.size(42.dp)
            .shadow(8.dp, shape, clip = false)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = .15f), Color.White.copy(alpha = .055f))
                )
            )
            .border(1.dp, Color.White.copy(alpha = .23f), shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val stroke = 2.6.dp.toPx()
            val xLeft = if (glyph == "‹") size.width * .66f else size.width * .34f
            val xRight = if (glyph == "‹") size.width * .34f else size.width * .66f
            drawLine(Color.White, Offset(xLeft, size.height * .18f), Offset(xRight, size.height * .50f), stroke, StrokeCap.Round)
            drawLine(Color.White, Offset(xRight, size.height * .50f), Offset(xLeft, size.height * .82f), stroke, StrokeCap.Round)
        }
    }
}

@Composable
private fun SmallGlassIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Surface(
        color = Color.White.copy(alpha = .10f),
        shape = RoundedCornerShape(15.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = .23f)),
        shadowElevation = 4.dp,
        tonalElevation = 0.dp,
        modifier = Modifier.size(42.dp).clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = description,
                tint = Color.White.copy(alpha = .90f),
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
private fun CleanAgendaCard(
    date: LocalDate,
    today: LocalDate,
    events: List<SyncEvent>,
    memberById: Map<String, SyncMember>,
    locale: Locale,
    onEventClick: (SyncEvent) -> Unit,
    onDayClick: (LocalDate) -> Unit,
    onShowAll: () -> Unit,
) {
    val weekStart = date.minusDays((date.dayOfWeek.value - 1).toLong())
    val weekEnd = weekStart.plusDays(6)
    val weekEvents = remember(events, weekStart) {
        events.filter { !it.date.isBefore(weekStart) && !it.date.isAfter(weekEnd) }
    }
    val eventsByDay = remember(weekEvents) { weekEvents.groupBy { it.date } }
    val weekLabel = weekStart.format(DateTimeFormatter.ofPattern("d MMM", locale)) + " – " +
        weekEnd.format(DateTimeFormatter.ofPattern("d MMM", locale))

    Surface(
        color = CleanGlassSoft,
        shape = RoundedCornerShape(25.dp),
        border = BorderStroke(1.dp, CleanBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Veckan", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(weekLabel, color = Color.White.copy(alpha = .55f), fontSize = 11.sp)
                }
                Text(
                    if (weekEvents.size == 1) "1 aktivitet" else "${weekEvents.size} aktiviteter",
                    color = Color.White.copy(alpha = .58f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            (0L..6L).forEach { offset ->
                val day = weekStart.plusDays(offset)
                val dayEvents = eventsByDay[day].orEmpty()
                val isToday = day == today
                val dayName = day.format(DateTimeFormatter.ofPattern("EEEE", locale))
                    .replaceFirstChar { it.uppercase(locale) }
                val conflicts = analyzeCalendarConflicts(events, memberById.values.toList(), day)
                val hasConflict = conflicts.isNotEmpty()

                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .clickable { onDayClick(day) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isToday) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(CleanPurpleBright))
                        Spacer(Modifier.width(7.dp))
                    }
                    Text(
                        dayName,
                        color = if (isToday) Color.White else Color.White.copy(alpha = .76f),
                        fontSize = 12.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.SemiBold,
                        modifier = Modifier.width(74.dp),
                    )
                    Text(
                        day.dayOfMonth.toString(),
                        color = Color.White.copy(alpha = .50f),
                        fontSize = 11.sp,
                        modifier = Modifier.width(28.dp),
                    )
                    if (hasConflict) {
                        Text("!", color = Color(0xFFFF8A94), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(6.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        when (dayEvents.size) {
                            0 -> "Ledigt"
                            1 -> "1 aktivitet"
                            else -> "${dayEvents.size} aktiviteter"
                        },
                        color = if (hasConflict) Color(0xFFFFA0A8) else Color.White.copy(alpha = .52f),
                        fontSize = 10.sp,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("›", color = CleanPurpleBright, fontSize = 15.sp)
                }
                if (offset < 6L) {
                    HorizontalDivider(color = Color.White.copy(alpha = .045f), thickness = .5.dp)
                }
            }
        }
    }
}

@Composable
private fun CleanAssistantCard(
    eventCount: Int,
    conflicts: List<CalendarConflict>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = CleanGlassSoft,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, CleanBorder),
        modifier = modifier.heightIn(min = 100.dp).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(CleanPurple.copy(alpha = .22f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("✦", color = CleanPurpleBright, fontSize = 20.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Assistenten",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    when {
                        conflicts.isNotEmpty() ->
                            if (conflicts.size == 1) conflicts.first().message
                            else "${conflicts.size} saker behöver din uppmärksamhet."
                        eventCount == 0 -> "Allt ser bra ut idag! 🎉"
                        else -> "Du har $eventCount aktiviteter idag."
                    },
                    color =
                        if (conflicts.isNotEmpty()) Color(0xFFFFA0A8)
                        else Color.White.copy(alpha = .67f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = .32f),
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun CleanDayAgendaCard(
    selectedDate: LocalDate,
    today: LocalDate,
    events: List<SyncEvent>,
    locale: Locale,
    members: Map<String, SyncMember>,
    onShowAll: () -> Unit,
    onOpenEvent: (SyncEvent) -> Unit,
) {
    val spec = LocalCleanThemeSpec.current
    val current = LocalCleanVisualTheme.current == CleanVisualTheme.CURRENT
    val shape = RoundedCornerShape(if (current) 26.dp else spec.cardRadius)
    val heading =
        if (selectedDate == today) "Dagens agenda"
        else selectedDate.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
            .replaceFirstChar { it.uppercase(locale) }
    val maxPreviewRows = 3

    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    if (current) listOf(Color(0xDB25232D), Color(0xEC19171F))
                    else listOf(spec.panelTop, spec.panelMid, spec.panelBottom)
                )
            )
            .border(1.dp, if (current) Color.White.copy(alpha = .26f) else spec.border, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(heading, Modifier.weight(1f), color = spec.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            if (events.isNotEmpty()) Text(
                if (events.size == 1) "1 aktivitet" else "${events.size} aktiviteter",
                color = spec.muted, fontSize = 11.sp,
            )
        }
        if (events.isEmpty()) {
            Text(
                "Inga aktiviteter planerade",
                color = spec.muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 5.dp, bottom = 2.dp),
            )
        } else {
            events.take(maxPreviewRows).forEach { event ->
                val member = members[event.memberId]
                val memberName = member?.name ?: if (event.memberId == ALL_FAMILY_MEMBER_ID) "Hela familjen" else null
                val accent = member?.let { Color(it.colorArgb.toInt()) } ?: spec.accentStrong
                val pickup = agendaPickupFor(event, today)
                val rowShape = RoundedCornerShape(10.dp)
                Row(
                    Modifier.padding(top = 5.dp).fillMaxWidth()
                        .clip(rowShape)
                        .background(spec.accent.copy(alpha = .08f))
                        .clickable(onClickLabel = "Öppna aktivitet") { onOpenEvent(event) }
                        .heightIn(min = 49.dp)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.width(3.dp).height(28.dp).background(accent, RoundedCornerShape(3.dp)))
                    Column(Modifier.widthIn(min = 40.dp, max = 76.dp)) {
                        Text(
                            event.time.ifBlank { "Hela dagen" }, color = spec.text,
                            fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold,
                        )
                        if (event.time.isNotBlank()) event.endTime?.takeIf(String::isNotBlank)?.let { end ->
                            Text("till $end", color = spec.muted, fontSize = 11.sp, lineHeight = 14.sp)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            listOfNotNull(cleanEventTitle(event).ifBlank { "Aktivitet" }, memberName).joinToString(" · "),
                            color = spec.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        )
                        pickup?.let { Text(it.text, color = if (it.canAssign) spec.warning else spec.text, fontSize = 11.sp) }
                        otherAgendaHandoffCaption(event)?.let { Text(it, color = spec.muted, fontSize = 11.sp) }
                        AgendaPackingLabel(event, spec.muted)
                        AgendaSyncLabel(event, spec.muted)
                    }
                    ChooseAgendaPickup(event, pickup, spec.warning)
                    if (pickup?.canAssign != true) Icon(
                        Icons.Default.ChevronRight, contentDescription = null,
                        tint = spec.muted, modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (events.size > maxPreviewRows) {
                TextButton(onClick = onShowAll) {
                    Text("Visa alla ${events.size} aktiviteter", color = spec.accentStrong)
                }
            }
        }
    }
}

@Composable
private fun CleanWeatherCard(
    weather: CleanWeatherSnapshot?,
    loading: Boolean,
    hasLocationPermission: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spec = LocalCleanThemeSpec.current
    val theme = LocalCleanVisualTheme.current
    val shape =
        RoundedCornerShape(
            if (theme == CleanVisualTheme.CURRENT) 30.dp else spec.cardRadius
        )
    val cardColors =
        if (theme == CleanVisualTheme.CURRENT) {
            listOf(
                Color.White.copy(alpha = .20f),
                Color(0xDB25232D),
                Color(0xEC19171F),
            )
        } else {
            listOf(spec.panelTop, spec.panelMid, spec.panelBottom)
        }

    Box(
        modifier
            .heightIn(min = 88.dp)
            .shadow(
                if (theme == CleanVisualTheme.CURRENT) 10.dp else spec.shadow,
                shape,
                clip = false,
            )
            .clip(shape)
            .background(Brush.verticalGradient(cardColors))
            .border(
                if (theme == CleanVisualTheme.BRUTALIST) 1.7.dp else 1.dp,
                if (theme == CleanVisualTheme.CURRENT) {
                    Color.White.copy(alpha = .26f)
                } else {
                    spec.border
                },
                shape,
            )
            .clickable(onClick = onClick)
    ) {
        if (theme == CleanVisualTheme.OAK_WOOD) {
            OakPhotographicSurface(Modifier.matchParentSize(), opacity = .22f)
        }
        Row(
            Modifier.fillMaxSize().padding(horizontal = 17.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Cloud,
                contentDescription = null,
                tint =
                    when (theme) {
                        CleanVisualTheme.CURRENT -> Color.White
                        CleanVisualTheme.RETRO_70S -> spec.warning
                        CleanVisualTheme.MEMPHIS -> Color(0xFFFFB928)
                        else -> spec.accentStrong
                    },
                modifier = Modifier.size(34.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        weather != null -> "${weather.temperatureC}°"
                        loading -> "…"
                        else -> "—°"
                    },
                    color = spec.text,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    "Väder",
                    color = spec.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    when {
                        weather != null -> weather.description
                        loading -> "Hämtar…"
                        hasLocationPermission -> "Tryck för aktuell prognos"
                        else -> "Aktivera plats"
                    },
                    color = spec.muted,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val arrowShape =
                if (theme == CleanVisualTheme.BRUTALIST ||
                    theme == CleanVisualTheme.SWISS ||
                    theme == CleanVisualTheme.CYBERPUNK
                ) {
                    RoundedCornerShape(spec.buttonRadius)
                } else {
                    CircleShape
                }
            Box(
                Modifier.size(38.dp)
                    .clip(arrowShape)
                    .background(
                        Brush.verticalGradient(
                            if (theme == CleanVisualTheme.CURRENT) {
                                listOf(
                                    Color.White.copy(alpha = .24f),
                                    Color.White.copy(alpha = .07f),
                                )
                            } else {
                                listOf(
                                    spec.accent.copy(alpha = .24f),
                                    spec.panelBottom,
                                )
                            }
                        )
                    )
                    .border(
                        1.dp,
                        if (theme == CleanVisualTheme.CURRENT) {
                            Color.White.copy(alpha = .25f)
                        } else {
                            spec.border
                        },
                        arrowShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = spec.text,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

