// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/screens/AnalysisScreen.kt
// REASON: FEATURE (Help System - Phase 2) - Integrated the HelpActionIcon by
// wrapping the screen's content in a Scaffold and adding a TopAppBar. This
// provides users with contextual guidance on how to use the analysis tools.
// FIX (UI) - Removed the local Scaffold and TopAppBar. The main NavHost now
// provides a centralized TopAppBar, and this change removes the duplicate,
// resolving a UI bug.
// FEATURE (Search) - An OutlinedTextField has been added below the dimension tabs
// to act as a search bar. It's styled to match the "Project Aurora" aesthetic,
// with its value and onValueChange connected to the AnalysisViewModel to drive
// the real-time, database-level filtering. The placeholder text dynamically
// updates based on the selected dimension.
//
// REASON: FEATURE (Analysis Filters) - Added a new `Row` with a `Switch` to
// the `FilterSheetContent` composable. This UI element is now wired to
// `uiState.includeExcluded` and calls `viewModel.onIncludeExcludedChanged`
// when toggled, completing the feature.
// =================================================================================
package io.pm.finlight.ui.screens

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import io.pm.finlight.Category
import io.pm.finlight.Tag
import io.pm.finlight.data.model.SpendingAnalysisItem
import io.pm.finlight.ui.components.GlassPanel
import io.pm.finlight.ui.components.PrivacyAwareText
import io.pm.finlight.ui.navigation.ReportDrilldownRoutes
import io.pm.finlight.ui.theme.PopupSurfaceDark
import io.pm.finlight.ui.theme.PopupSurfaceLight
import io.pm.finlight.di.FinlightViewModelFactory
import io.pm.finlight.ui.viewmodel.AnalysisDimension
import io.pm.finlight.ui.viewmodel.AnalysisTimePeriod
import io.pm.finlight.ui.viewmodel.AnalysisUiState
import io.pm.finlight.ui.viewmodel.AnalysisViewModel
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.*

private fun Color.isDark() = (red * 0.299 + green * 0.587 + blue * 0.114) < 0.5

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalysisScreen(navController: NavController) {
    val application = LocalContext.current.applicationContext as Application
    val factory = FinlightViewModelFactory.create(application)
    val viewModel: AnalysisViewModel = viewModel(factory = factory)
    val uiState by viewModel.uiState.collectAsState()
    var showDateRangePicker by remember { mutableStateOf(false) }

    val areFiltersActive by remember(uiState) {
        derivedStateOf {
            uiState.selectedFilterCategory != null ||
                uiState.selectedFilterTag != null ||
                uiState.selectedFilterMerchant != null ||
                uiState.includeExcluded // --- ADDED ---
        }
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize(),
    ) {
        TabRow(
            selectedTabIndex = uiState.selectedDimension.ordinal,
        ) {
            AnalysisDimension.entries.forEach { dimension ->
                Tab(
                    selected = uiState.selectedDimension == dimension,
                    onClick = { viewModel.selectDimension(dimension) },
                    text = { Text(dimension.name.replaceFirstChar { it.titlecase() }) },
                )
            }
        }

        // --- NEW: Search Bar ---
        GlassPanel(modifier = Modifier.padding(16.dp)) {
            val placeholderText = "Search ${uiState.selectedDimension.name.lowercase()}s..."
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = { viewModel.onSearchQueryChanged(it) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(placeholderText) },
                leadingIcon = { Icon(Icons.Default.Search, "Search") },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchQueryChanged("") }) {
                            Icon(Icons.Default.Clear, "Clear search")
                        }
                    }
                },
                singleLine = true,
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        cursorColor = MaterialTheme.colorScheme.primary,
                    ),
            )
        }

        // --- NEW: Filter Bar ---
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp, start = 16.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimePeriodFilter(
                modifier = Modifier.weight(1f),
                selectedPeriod = uiState.selectedTimePeriod,
                customStartDate = uiState.customStartDate,
                customEndDate = uiState.customEndDate,
                onPeriodSelected = { viewModel.selectTimePeriod(it) },
                onCustomRangeClick = { showDateRangePicker = true },
            )
            BadgedBox(
                badge = {
                    if (areFiltersActive) {
                        Box(
                            modifier =
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                },
                modifier = Modifier.padding(end = 8.dp),
            ) {
                IconButton(onClick = { viewModel.onFilterSheetToggled(true) }) {
                    Icon(Icons.Default.FilterList, "Advanced Filters")
                }
            }
        }

        if (uiState.isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    TotalSpendingHero(
                        total = uiState.totalSpending,
                        dimension = uiState.selectedDimension,
                        timePeriod = uiState.selectedTimePeriod,
                    )
                }

                if (uiState.analysisItems.isEmpty()) {
                    item {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "No spending data for this selection.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(uiState.analysisItems, key = { it.dimensionId }) { item ->
                        AnalysisItemRow(
                            item = item,
                            onClick = {
                                val (start, end) =
                                    viewModel.run {
                                        val (s, e) =
                                            calculateDateRange(
                                                uiState.selectedTimePeriod,
                                                uiState.customStartDate,
                                                uiState.customEndDate,
                                            )
                                        s to e
                                    }
                                navController.navigate(
                                    ReportDrilldownRoutes.analysisDetail(
                                        uiState.selectedDimension,
                                        item.dimensionId,
                                        start,
                                        end,
                                        item.dimensionName,
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    if (showDateRangePicker) {
        val dateRangePickerState =
            rememberDateRangePickerState(
                initialSelectedStartDateMillis = uiState.customStartDate,
                initialSelectedEndDateMillis = uiState.customEndDate,
            )
        val isThemeDark = MaterialTheme.colorScheme.background.isDark()
        val popupContainerColor = if (isThemeDark) PopupSurfaceDark else PopupSurfaceLight

        ModalBottomSheet(
            onDismissRequest = { showDateRangePicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = popupContainerColor,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxHeight(0.9f)
                        .navigationBarsPadding(),
            ) {
                Text(
                    "Select Date Range",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(16.dp),
                )
                DateRangePicker(
                    state = dateRangePickerState,
                    modifier = Modifier.weight(1f),
                    colors =
                        DatePickerDefaults.colors(
                            containerColor = Color.Transparent,
                            titleContentColor = MaterialTheme.colorScheme.onSurface,
                            headlineContentColor = MaterialTheme.colorScheme.onSurface,
                            weekdayContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            dayContentColor = MaterialTheme.colorScheme.onSurface,
                            disabledDayContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                            selectedDayContentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledSelectedDayContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                            selectedDayContainerColor = MaterialTheme.colorScheme.primary,
                            todayContentColor = MaterialTheme.colorScheme.primary,
                            todayDateBorderColor = MaterialTheme.colorScheme.primary,
                        ),
                )
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { showDateRangePicker = false }) {
                        Text("Cancel")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val startMillis = dateRangePickerState.selectedStartDateMillis
                            val endMillis = dateRangePickerState.selectedEndDateMillis
                            if (startMillis != null && endMillis != null) {
                                val localStartDate =
                                    Instant.ofEpochMilli(startMillis)
                                        .atZone(ZoneOffset.UTC)
                                        .toLocalDate()
                                val startOfDay =
                                    localStartDate.atStartOfDay(ZoneId.systemDefault())
                                        .toInstant()
                                        .toEpochMilli()

                                val localEndDate =
                                    Instant.ofEpochMilli(endMillis)
                                        .atZone(ZoneOffset.UTC)
                                        .toLocalDate()
                                val endOfDay =
                                    localEndDate.atTime(23, 59, 59, 999_000_000)
                                        .atZone(ZoneId.systemDefault())
                                        .toInstant()
                                        .toEpochMilli()

                                viewModel.setCustomDateRange(startOfDay, endOfDay)
                            }
                            showDateRangePicker = false
                        },
                        enabled = dateRangePickerState.selectedEndDateMillis != null,
                    ) {
                        Text("Apply")
                    }
                }
            }
        }
    }

    if (uiState.showFilterSheet) {
        val isThemeDark = MaterialTheme.colorScheme.background.isDark()
        val popupContainerColor = if (isThemeDark) PopupSurfaceDark else PopupSurfaceLight
        ModalBottomSheet(
            onDismissRequest = { viewModel.onFilterSheetToggled(false) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = popupContainerColor,
        ) {
            FilterSheetContent(
                uiState = uiState,
                onCategorySelected = viewModel::selectFilterCategory,
                onTagSelected = viewModel::selectFilterTag,
                onMerchantSelected = viewModel::selectFilterMerchant,
                // --- NEW: Pass the handler to the sheet ---
                onIncludeExcludedChanged = viewModel::onIncludeExcludedChanged,
                onTransactionTypeSelected = viewModel::selectTransactionType,
                onClearFilters = viewModel::clearFilters,
            )
        }
    }
}

@Composable
private fun TimePeriodFilter(
    modifier: Modifier = Modifier,
    selectedPeriod: AnalysisTimePeriod,
    customStartDate: Long? = null,
    customEndDate: Long? = null,
    onPeriodSelected: (AnalysisTimePeriod) -> Unit,
    onCustomRangeClick: () -> Unit,
) {
    val customLabel =
        remember(selectedPeriod, customStartDate, customEndDate) {
            if (selectedPeriod == AnalysisTimePeriod.CUSTOM && customStartDate != null && customEndDate != null) {
                val formatter = SimpleDateFormat("dd MMM", Locale.getDefault())
                "${formatter.format(Date(customStartDate))} - ${formatter.format(Date(customEndDate))}"
            } else {
                "Custom"
            }
        }

    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(AnalysisTimePeriod.entries.filter { it != AnalysisTimePeriod.CUSTOM }) { period ->
            FilterChip(
                selected = selectedPeriod == period,
                onClick = { onPeriodSelected(period) },
                label = { Text(period.name.replaceFirstChar { it.titlecase() }.replace("_", " ")) },
                leadingIcon =
                    if (selectedPeriod == period) {
                        { Icon(Icons.Default.Check, "Selected", Modifier.size(FilterChipDefaults.IconSize)) }
                    } else {
                        null
                    },
            )
        }
        item {
            FilterChip(
                selected = selectedPeriod == AnalysisTimePeriod.CUSTOM,
                onClick = onCustomRangeClick,
                label = { Text(customLabel) },
                leadingIcon = { Icon(Icons.Default.EditCalendar, "Custom Range", Modifier.size(FilterChipDefaults.IconSize)) },
            )
        }
    }
}

@Composable
private fun TotalSpendingHero(
    total: Double,
    dimension: AnalysisDimension,
    timePeriod: AnalysisTimePeriod,
) {
    val timeText =
        when (timePeriod) {
            AnalysisTimePeriod.CUSTOM -> "in custom range"
            AnalysisTimePeriod.ALL_TIME -> "for all time"
            else -> "in the last ${timePeriod.name.lowercase()}"
        }

    GlassPanel {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Total spent by ${dimension.name.lowercase()} $timeText",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PrivacyAwareText(
                amount = total,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maximumFractionDigits = 0,
            )
        }
    }
}

@Composable
private fun AnalysisItemRow(
    item: SpendingAnalysisItem,
    onClick: () -> Unit,
) {
    GlassPanel(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("analysis_item_${item.dimensionId}")
                .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    item.dimensionName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "${item.transactionCount} transaction(s)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PrivacyAwareText(
                amount = item.totalAmount,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error,
                maximumFractionDigits = 2,
            )
        }
    }
}

@Composable
private fun FilterSheetContent(
    uiState: AnalysisUiState,
    onCategorySelected: (Category?) -> Unit,
    onTagSelected: (Tag?) -> Unit,
    onMerchantSelected: (String?) -> Unit,
    // --- NEW ---
    onIncludeExcludedChanged: (Boolean) -> Unit,
    onTransactionTypeSelected: (io.pm.finlight.ui.viewmodel.AnalysisTransactionType) -> Unit,
    onClearFilters: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 32.dp)
                .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            "Filter Analysis",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Transaction Type",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                io.pm.finlight.ui.viewmodel.AnalysisTransactionType.values().forEach { type ->
                    FilterChip(
                        selected = uiState.selectedTransactionType == type,
                        onClick = { onTransactionTypeSelected(type) },
                        label = { Text(type.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    )
                }
            }
        }

        AnalysisSearchableDropdown(
            label = "Category",
            options = uiState.allCategories,
            selectedOption = uiState.selectedFilterCategory,
            onOptionSelected = onCategorySelected,
            getDisplayName = { it.name },
        )

        AnalysisSearchableDropdown(
            label = "Tag",
            options = uiState.allTags,
            selectedOption = uiState.selectedFilterTag,
            onOptionSelected = onTagSelected,
            getDisplayName = { it.name },
        )

        AnalysisSearchableDropdown(
            label = "Merchant",
            options = uiState.allMerchants,
            selectedOption = uiState.selectedFilterMerchant,
            onOptionSelected = onMerchantSelected,
            getDisplayName = { it },
        )

        // --- NEW: "Include Excluded" Toggle ---
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { onIncludeExcludedChanged(!uiState.includeExcluded) }
                    .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Include Excluded Transactions",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = uiState.includeExcluded,
                onCheckedChange = onIncludeExcludedChanged,
            )
        }
        // --- END NEW ---

        Button(
            onClick = onClearFilters,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Clear All Filters")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> AnalysisSearchableDropdown(
    label: String,
    options: List<T>,
    selectedOption: T?,
    onOptionSelected: (T?) -> Unit,
    getDisplayName: (T) -> String,
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
    ) {
        OutlinedTextField(
            value = selectedOption?.let { getDisplayName(it) } ?: "All",
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = {
                Row {
                    if (selectedOption != null) {
                        IconButton(onClick = { onOptionSelected(null) }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear selection")
                        }
                    }
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                }
            },
            modifier =
                Modifier
                    .menuAnchor()
                    .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier =
                Modifier.background(
                    if (isSystemInDarkTheme()) PopupSurfaceDark else PopupSurfaceLight,
                ),
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(getDisplayName(option)) },
                    onClick = {
                        onOptionSelected(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

private fun AnalysisViewModel.calculateDateRange(
    period: AnalysisTimePeriod,
    customStart: Long?,
    customEnd: Long?,
): Pair<Long, Long> {
    val calendar = Calendar.getInstance()
    calendar.set(Calendar.HOUR_OF_DAY, 23)
    calendar.set(Calendar.MINUTE, 59)
    calendar.set(Calendar.SECOND, 59)
    val endDate = calendar.timeInMillis

    val startDate =
        when (period) {
            AnalysisTimePeriod.WEEK -> (calendar.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -7) }.timeInMillis
            AnalysisTimePeriod.MONTH -> (calendar.clone() as Calendar).apply { add(Calendar.MONTH, -1) }.timeInMillis
            AnalysisTimePeriod.YEAR -> (calendar.clone() as Calendar).apply { add(Calendar.YEAR, -1) }.timeInMillis
            AnalysisTimePeriod.ALL_TIME -> 0L
            AnalysisTimePeriod.CUSTOM -> customStart ?: 0L
        }
    val finalEndDate = if (period == AnalysisTimePeriod.CUSTOM) customEnd ?: endDate else endDate
    return Pair(startDate, finalEndDate)
}
