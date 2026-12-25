// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/screens/CurrencyTravelScreen.kt
// REASON: REFACTOR (Testing) - The composable no longer instantiates its own
// ViewModel. It now accepts the CurrencyViewModel as a parameter, allowing a
// ViewModel created with a factory to be passed in from the NavHost, which is
// essential for proper dependency injection and testing.
// =================================================================================
package io.pm.finlight.ui.screens

import android.os.Build
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import io.pm.finlight.data.db.dao.TripWithStats
import io.pm.finlight.ui.auth.RouteExitEffect
import io.pm.finlight.ui.components.GlassPanel
import io.pm.finlight.ui.components.PrivacyAwareText
import io.pm.finlight.ui.theme.PopupSurfaceDark
import io.pm.finlight.ui.theme.PopupSurfaceLight
import io.pm.finlight.utils.SecureLog
import io.pm.finlight.ui.viewmodel.CurrencyViewModel
import io.pm.finlight.utils.CurrencyHelper
import kotlinx.coroutines.launch
import io.pm.finlight.utils.CurrencyInfo
import io.pm.finlight.utils.FormatUtils
import java.time.Instant
import java.time.ZoneId
import java.util.*

private fun Color.isDark() = (red * 0.299 + green * 0.587 + blue * 0.114) < 0.5

/** Saves the selected travel currency by its ISO code. */
private val CurrencyInfoSaver: Saver<CurrencyInfo?, String> =
    Saver(save = { it?.currencyCode }, restore = { CurrencyHelper.getCurrencyInfo(it) })

@RequiresApi(Build.VERSION_CODES.O)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CurrencyTravelScreen(
    navController: NavController,
    tripId: Int?,
    viewModel: CurrencyViewModel,
) {
    val isEditMode = tripId != null
    val homeCurrencyCode by viewModel.homeCurrency.collectAsState()
    val activeTravelSettings by viewModel.travelModeSettings.collectAsState()
    val tripToEdit by viewModel.tripToEdit.collectAsState()
    val historicTrips by viewModel.historicTrips.collectAsState()
    val allTags by viewModel.allTags.collectAsState()
    val context = LocalContext.current

    RouteExitEffect { viewModel.clearTripToEdit() }

    LaunchedEffect(Unit) {
        viewModel.uiEvent.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    // Load trip data if in edit mode
    LaunchedEffect(tripId) {
        if (isEditMode && tripId != null) {
            viewModel.loadTripForEditing(tripId)
        }
    }

    // The edit fields are seeded from this source. They re-seed whenever the source changes (same keys as the
    // former seeding effect) and are restored from saved state after an App Lock relock.
    val source: TravelModeSettings? =
        if (isEditMode) {
            tripToEdit?.let {
                TravelModeSettings(
                    isEnabled = true,
                    tripName = it.tripName,
                    tripType = it.tripType,
                    startDate = it.startDate,
                    endDate = it.endDate,
                    currencyCode = it.currencyCode,
                    conversionRate = it.conversionRate,
                )
            }
        } else {
            activeTravelSettings
        }

    var tripName by rememberSaveable(tripToEdit, activeTravelSettings, isEditMode, stateSaver = TextFieldValue.Saver) {
        val name = source?.tripName ?: ""
        mutableStateOf(TextFieldValue(name, TextRange(name.length)))
    }
    var tripType by rememberSaveable(tripToEdit, activeTravelSettings, isEditMode) {
        mutableStateOf(source?.tripType ?: TripType.DOMESTIC)
    }
    var selectedCurrency by rememberSaveable(tripToEdit, activeTravelSettings, isEditMode, stateSaver = CurrencyInfoSaver) {
        mutableStateOf(CurrencyHelper.getCurrencyInfo(source?.currencyCode))
    }
    var conversionRate by rememberSaveable(tripToEdit, activeTravelSettings, isEditMode, stateSaver = TextFieldValue.Saver) {
        val rateStr = source?.conversionRate?.toString() ?: ""
        mutableStateOf(TextFieldValue(rateStr, TextRange(rateStr.length)))
    }
    var startDate by rememberSaveable(tripToEdit, activeTravelSettings, isEditMode) { mutableStateOf(source?.startDate) }
    var endDate by rememberSaveable(tripToEdit, activeTravelSettings, isEditMode) { mutableStateOf(source?.endDate) }
    var tripToDelete by remember { mutableStateOf<TripWithStats?>(null) }

    // Dialog visibility states
    var showHomeCurrencyPicker by remember { mutableStateOf(false) }
    var showTravelCurrencyPicker by remember { mutableStateOf(false) }
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }
    var showCancelConfirmation by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    val isSaveEnabled =
        tripName.text.isNotBlank() &&
            startDate != null &&
            endDate != null &&
            (tripType == TripType.DOMESTIC || (selectedCurrency != null && (conversionRate.text.toFloatOrNull() ?: 0f) > 0f))

    val isThemeDark = MaterialTheme.colorScheme.background.isDark()
    val popupContainerColor = if (isThemeDark) PopupSurfaceDark else PopupSurfaceLight

    LazyColumn(
        modifier =
            Modifier
                .fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            SettingsSection(title = "Home Currency") {
                ListItem(
                    headlineContent = { Text("Default Currency") },
                    supportingContent = { Text("Used for all reports and budgets") },
                    trailingContent = {
                        TextButton(onClick = { showHomeCurrencyPicker = true }) {
                            Text(
                                "${CurrencyHelper.getCurrencyInfo(homeCurrencyCode)?.currencyCode ?: homeCurrencyCode} (${CurrencyHelper.getCurrencySymbol(
                                    homeCurrencyCode,
                                )})",
                            )
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }

        item {
            val sectionTitle =
                when {
                    isEditMode -> "Edit Trip Plan"
                    activeTravelSettings != null -> "Active Trip Plan"
                    else -> "Create New Trip Plan"
                }
            SettingsSection(title = sectionTitle) {
                TripSettingsForm(
                    tripName = tripName.text, onTripNameChange = { str ->
                        tripName = TextFieldValue(str, TextRange(str.length))
                    },
                    allTags = allTags,
                    tripType = tripType, onTripTypeChange = { tripType = it },
                    selectedCurrency = selectedCurrency, onSelectCurrencyClick = { showTravelCurrencyPicker = true },
                    conversionRate = conversionRate.text, onConversionRateChange = { str ->
                        if (str.all { c -> c.isDigit() || c == '.' }) {
                            conversionRate = TextFieldValue(str, TextRange(str.length))
                        }
                    },
                    homeCurrencyCode = homeCurrencyCode,
                    startDate = startDate, onStartDateClick = { showStartDatePicker = true },
                    endDate = endDate, onEndDateClick = { showEndDatePicker = true },
                )
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (activeTravelSettings != null && !isEditMode) {
                    Button(
                        onClick = {
                            viewModel.completeTrip()
                            Toast.makeText(context, "Trip Completed! Future transactions will not be tagged.", Toast.LENGTH_LONG).show()
                            navController.popBackStack()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Mark Trip as Completed")
                    }
                }

                SecureLog.d("TravelModeTests", "isSaveEnabled=$isSaveEnabled, hasDates=${startDate != null && endDate != null}, tripType=$tripType")
                Button(
                    onClick = {
                        val settings =
                            TravelModeSettings(
                                isEnabled = true,
                                tripName = tripName.text,
                                tripType = tripType,
                                startDate = startDate!!,
                                endDate = endDate!!,
                                currencyCode = if (tripType == TripType.INTERNATIONAL) selectedCurrency?.currencyCode else null,
                                conversionRate = if (tripType == TripType.INTERNATIONAL) conversionRate.text.toFloatOrNull() else null,
                            )
                        if (isEditMode) {
                            viewModel.updateHistoricTrip(settings)
                        } else {
                            viewModel.saveActiveTravelPlan(settings)
                        }

                        val toastMessage = if (activeTravelSettings == null && !isEditMode) "New travel plan saved!" else "Trip details updated!"
                        android.widget.Toast.makeText(context, toastMessage, android.widget.Toast.LENGTH_SHORT).show()
                        coroutineScope.launch {
                            kotlinx.coroutines.delay(500)
                            navController.popBackStack()
                        }
                    },
                    enabled = isSaveEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (activeTravelSettings == null && !isEditMode) ButtonDefaults.buttonColors() else ButtonDefaults.outlinedButtonColors(),
                ) {
                    val buttonText =
                        when {
                            isEditMode -> "Update Trip Details"
                            activeTravelSettings == null -> "Save and Activate Plan"
                            else -> "Save Changes to Active Plan"
                        }
                    Text(buttonText)
                }

                if (activeTravelSettings != null && !isEditMode) {
                    TextButton(
                        onClick = { showCancelConfirmation = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Cancel Active Trip", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        if (historicTrips.isNotEmpty()) {
            item {
                SettingsSection("Travel History") {
                    Column {
                        historicTrips.forEach { trip ->
                            HistoricTripItem(
                                trip = trip,
                                onClick = { navController.navigate("trip_detail/${trip.tripId}/${trip.tagId}") },
                                onEditClick = { navController.navigate("currency_travel_settings?tripId=${trip.tripId}") },
                                onDeleteClick = { tripToDelete = trip },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCancelConfirmation) {
        AlertDialog(
            onDismissRequest = { showCancelConfirmation = false },
            containerColor = popupContainerColor,
            title = { Text("Cancel Trip?") },
            text = {
                Text(
                    "This will untag all transactions for this specific trip instance. The trip will be removed from your history. This cannot be undone.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        activeTravelSettings?.let { viewModel.cancelTrip(it) }
                        showCancelConfirmation = false
                        Toast.makeText(context, "Trip cancelled and data removed.", Toast.LENGTH_LONG).show()
                        navController.popBackStack()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Confirm Cancellation") }
            },
            dismissButton = {
                TextButton(onClick = { showCancelConfirmation = false }) { Text("Nevermind") }
            },
        )
    }

    if (tripToDelete != null) {
        AlertDialog(
            onDismissRequest = { tripToDelete = null },
            containerColor = popupContainerColor,
            title = { Text("Delete Trip?") },
            text = {
                Text(
                    "Are you sure you want to delete '${tripToDelete?.tripName}'? This will untag ${tripToDelete?.transactionCount} transaction(s). This action cannot be undone.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteTrip(tripToDelete!!.tripId, tripToDelete!!.tagId)
                        tripToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { tripToDelete = null }) { Text("Cancel") }
            },
        )
    }

    if (showHomeCurrencyPicker) {
        CurrencyPickerDialog(
            title = "Select Home Currency",
            onDismiss = { showHomeCurrencyPicker = false },
            onCurrencySelected = {
                viewModel.saveHomeCurrency(it.currencyCode)
                showHomeCurrencyPicker = false
            },
        )
    }
    if (showTravelCurrencyPicker) {
        CurrencyPickerDialog(
            title = "Select Travel Currency",
            onDismiss = { showTravelCurrencyPicker = false },
            onCurrencySelected = {
                selectedCurrency = it
                showTravelCurrencyPicker = false
            },
        )
    }
    if (showStartDatePicker) {
        val todayMidnightUtc =
            remember {
                java.time.LocalDate.now().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            }
        val initialStart =
            remember(startDate) {
                startDate?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() } ?: todayMidnightUtc
            }
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialStart)
        DatePickerDialog(
            onDismissRequest = { showStartDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { selectedMillis ->
                        val localDate =
                            Instant.ofEpochMilli(selectedMillis)
                                .atZone(ZoneId.systemDefault())
                                .toLocalDate()
                        val startOfDayInLocalZone = localDate.atStartOfDay(ZoneId.systemDefault())
                        startDate = startOfDayInLocalZone.toInstant().toEpochMilli()
                    }
                    showStartDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showStartDatePicker = false }) { Text("Cancel") } },
            colors = DatePickerDefaults.colors(containerColor = popupContainerColor.copy(alpha = 1f)),
        ) {
            DatePicker(
                state = datePickerState,
                colors = DatePickerDefaults.colors(containerColor = popupContainerColor.copy(alpha = 1f)),
            )
        }
    }
    if (showEndDatePicker) {
        val todayMidnightUtc =
            remember {
                java.time.LocalDate.now().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            }
        val initialEnd =
            remember(endDate, startDate) {
                val baseMillis = endDate ?: startDate
                baseMillis?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() } ?: todayMidnightUtc
            }
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialEnd)
        DatePickerDialog(
            onDismissRequest = { showEndDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { selectedMillis ->
                        val localDate =
                            Instant.ofEpochMilli(selectedMillis)
                                .atZone(ZoneId.systemDefault())
                                .toLocalDate()
                        val endOfDayInLocalZone =
                            localDate.atTime(23, 59, 59, 999_999_999)
                                .atZone(ZoneId.systemDefault())
                        endDate = endOfDayInLocalZone.toInstant().toEpochMilli()
                    }
                    showEndDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showEndDatePicker = false }) { Text("Cancel") } },
            colors = DatePickerDefaults.colors(containerColor = popupContainerColor.copy(alpha = 1f)),
        ) {
            DatePicker(
                state = datePickerState,
                colors = DatePickerDefaults.colors(containerColor = popupContainerColor.copy(alpha = 1f)),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripSettingsForm(
    tripName: String,
    onTripNameChange: (String) -> Unit,
    allTags: List<io.pm.finlight.Tag>,
    tripType: TripType,
    onTripTypeChange: (TripType) -> Unit,
    selectedCurrency: CurrencyInfo?,
    onSelectCurrencyClick: () -> Unit,
    conversionRate: String,
    onConversionRateChange: (String) -> Unit,
    homeCurrencyCode: String,
    startDate: Long?,
    onStartDateClick: () -> Unit,
    endDate: Long?,
    onEndDateClick: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var textFieldWidth by remember { mutableStateOf(0) }
    val isThemeDark = MaterialTheme.colorScheme.background.isDark()
    val popupContainerColor = if (isThemeDark) io.pm.finlight.ui.theme.PopupSurfaceDark else io.pm.finlight.ui.theme.PopupSurfaceLight

    Column {
        ListItem(
            headlineContent = {
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = tripName,
                        onValueChange = {
                            onTripNameChange(it)
                            // Show suggestions when typing
                            expanded = true
                        },
                        label = { Text("Trip Name / Tag*") },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag("trip_name_input")
                                .onGloballyPositioned { coordinates ->
                                    textFieldWidth = coordinates.size.width
                                },
                        singleLine = true,
                        trailingIcon = {
                            IconButton(onClick = { expanded = !expanded }) {
                                Icon(
                                    imageVector = if (expanded) Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown,
                                    contentDescription = "Toggle Dropdown",
                                )
                            }
                        },
                    )

                    // Filter tags based on current input, or show all if empty
                    val filteredTags =
                        if (tripName.isBlank()) {
                            allTags
                        } else {
                            allTags.filter { it.name.contains(tripName, ignoreCase = true) }
                        }

                    DropdownMenu(
                        expanded = expanded && filteredTags.isNotEmpty(),
                        onDismissRequest = { expanded = false },
                        properties = androidx.compose.ui.window.PopupProperties(focusable = false),
                        modifier =
                            Modifier
                                .width(with(LocalDensity.current) { textFieldWidth.toDp() })
                                .background(popupContainerColor),
                    ) {
                        filteredTags.forEach { tag ->
                            DropdownMenuItem(
                                text = { Text(tag.name, color = MaterialTheme.colorScheme.onSurface) },
                                onClick = {
                                    onTripNameChange(tag.name)
                                    expanded = false
                                },
                            )
                        }
                    }
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
        ListItem(
            headlineContent = { Text("Trip Type") },
            trailingContent = {
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(
                        selected = tripType == TripType.DOMESTIC,
                        onClick = { onTripTypeChange(TripType.DOMESTIC) },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        modifier = Modifier.testTag("domestic_trip_button")
                    ) { Text("Domestic") }
                    SegmentedButton(
                        selected = tripType == TripType.INTERNATIONAL,
                        onClick = { onTripTypeChange(TripType.INTERNATIONAL) },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        modifier = Modifier.testTag("international_trip_button")
                    ) { Text("International") }
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        AnimatedVisibility(visible = tripType == TripType.INTERNATIONAL) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                ListItem(
                    headlineContent = { Text("Foreign Currency") },
                    trailingContent = {
                        TextButton(onClick = onSelectCurrencyClick, modifier = Modifier.testTag("foreign_currency_button")) {
                            Text(selectedCurrency?.currencyCode ?: "Select")
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                ListItem(
                    headlineContent = {
                        Column {
                            Text("Conversion Rate")
                            Text(
                                "1 ${selectedCurrency?.currencyCode ?: "Foreign"} = ? $homeCurrencyCode",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    trailingContent = {
                        OutlinedTextField(
                            value = conversionRate,
                            onValueChange = onConversionRateChange,
                            modifier = Modifier.width(100.dp).testTag("conversion_rate_input"),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            label = { Text(homeCurrencyCode) },
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
        ListItem(
            headlineContent = { Text("Trip Start Date") },
            trailingContent = {
                val formatter = remember { FormatUtils.getFormatter("dd MMM, yyyy", Locale.getDefault()) }
                TextButton(onClick = onStartDateClick, modifier = Modifier.testTag("start_date_button")) {
                    Text(startDate?.let { formatter.format(Date(it)) } ?: "Select")
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
        ListItem(
            headlineContent = { Text("Trip End Date") },
            trailingContent = {
                val formatter = remember { FormatUtils.getFormatter("dd MMM, yyyy", Locale.getDefault()) }
                TextButton(onClick = onEndDateClick, modifier = Modifier.testTag("end_date_button")) {
                    Text(endDate?.let { formatter.format(Date(it)) } ?: "Select")
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
        )
        GlassPanel {
            Column {
                content()
            }
        }
    }
}

@Composable
private fun CurrencyPickerDialog(
    title: String,
    onDismiss: () -> Unit,
    onCurrencySelected: (CurrencyInfo) -> Unit,
) {
    val isThemeDark = MaterialTheme.colorScheme.background.isDark()
    val popupContainerColor = if (isThemeDark) PopupSurfaceDark else PopupSurfaceLight

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Box(modifier = Modifier.fillMaxWidth()) {
                LazyColumn {
                    items(CurrencyHelper.commonCurrencies.size) { index ->
                        val currency = CurrencyHelper.commonCurrencies[index]
                        ListItem(
                            headlineContent = { Text("${currency.countryName} (${currency.currencyCode})") },
                            trailingContent = { Text(currency.currencySymbol) },
                            modifier = Modifier.clickable { onCurrencySelected(currency) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        containerColor = popupContainerColor.copy(alpha = 1f),
    )
}

@Composable
private fun HistoricTripItem(
    modifier: Modifier = Modifier,
    trip: TripWithStats,
    onClick: () -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val dateFormat = remember { FormatUtils.getFormatter("dd MMM, yyyy", Locale.getDefault()) }

    GlassPanel(modifier = modifier.clickable(onClick = onClick)) {
        Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trip.tripName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${dateFormat.format(Date(trip.startDate))} - ${dateFormat.format(Date(trip.endDate))}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onEditClick) {
                    Icon(Icons.Default.Edit, "Edit Trip", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onDeleteClick) {
                    Icon(Icons.Default.Delete, "Delete Trip", tint = MaterialTheme.colorScheme.error)
                }
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("Total Spend", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    PrivacyAwareText(
                        amount = trip.totalSpend,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maximumFractionDigits = 2,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Transactions", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${trip.transactionCount}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}
