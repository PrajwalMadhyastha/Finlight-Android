// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/screens/SearchScreen.kt
// REASON: FEATURE (Refined UI) - Simplification.
// 1. Removed `SpendingBarChart` and chart-related dependencies.
// 2. Updated `SearchScreen` to handle `isDrilldown` state.
// 3. If in Drilldown mode: Hides search bar and filters. Displays a clean
//    `DrilldownHeader` with the merchant name and total stats.
// 4. `SearchInsightsHeader` replaced by `DrilldownHeader` for a list-focused look.
// FIX - Updated the visibility condition for `DaySummaryCard` to include
// `safeToSpend`. This ensures the summary (with the safe-to-spend metric) is
// visible even on days with no transactions.
// UI REFINEMENT - Moved "Safe to Spend" to the header card for better legibility
// when income and expense numbers are large.
// =================================================================================
package io.pm.finlight.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import io.pm.finlight.*
import io.pm.finlight.FinancialSummary
import io.pm.finlight.ui.components.GlassPanel
import io.pm.finlight.ui.components.PrivacyAwareText
import io.pm.finlight.ui.components.TransactionItem
import io.pm.finlight.ui.viewmodel.SearchViewModel
import io.pm.finlight.ui.theme.PopupSurfaceDark
import io.pm.finlight.ui.theme.PopupSurfaceLight
import io.pm.finlight.utils.DateUtils
import io.pm.finlight.utils.FormatUtils
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToLong

private fun Color.isDark() = (red * 0.299 + green * 0.587 + blue * 0.114) < 0.5

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    navController: NavController,
    searchViewModel: SearchViewModel,
    transactionViewModel: TransactionViewModel,
    focusSearch: Boolean,
    expandFilters: Boolean,
    safeToSpend: Long?,
) {
    val searchUiState by searchViewModel.uiState.collectAsState()
    val searchResults by searchViewModel.searchResults.collectAsState()
    val daySummary by searchViewModel.daySummary.collectAsState()

    var showFilters by rememberSaveable { mutableStateOf(false) }
    var filtersAlreadyExpanded by rememberSaveable { mutableStateOf(false) }
    var focusAlreadyRequested by rememberSaveable { mutableStateOf(false) }

    val focusRequester = remember { FocusRequester() }
    val dateFormatter = FormatUtils.getFormatter("dd/MM/yyyy", Locale.getDefault())

    LaunchedEffect(searchUiState.selectedCategory, expandFilters) {
        if (searchUiState.selectedCategory != null && expandFilters && !filtersAlreadyExpanded) {
            showFilters = true
            filtersAlreadyExpanded = true
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // --- 1. SEARCH BAR & FILTERS (Only if NOT in Drilldown mode) ---
        if (!searchUiState.isDrilldown) {
            Column(modifier = Modifier.padding(16.dp)) {
                OutlinedTextField(
                    value = searchUiState.keyword,
                    onValueChange = { searchViewModel.onKeywordChange(it) },
                    label = { Text("Keyword (description, notes)") },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                    singleLine = true,
                )

                Spacer(modifier = Modifier.height(16.dp))

                GlassPanel {
                    Column {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { showFilters = !showFilters }
                                    .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.FilterList,
                                contentDescription = "Filters",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Filters",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = if (showFilters) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = if (showFilters) "Collapse Filters" else "Expand Filters",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        AnimatedVisibility(
                            visible = showFilters,
                            enter = expandVertically(animationSpec = tween(200)),
                            exit = shrinkVertically(animationSpec = tween(200)),
                        ) {
                            Column(
                                modifier =
                                    Modifier.padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        bottom = 16.dp,
                                    ),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                HorizontalDivider(
                                    color =
                                        MaterialTheme.colorScheme.onSurface.copy(
                                            alpha = 0.12f,
                                        ),
                                )
                                SearchableDropdown(
                                    label = "Account",
                                    options = searchUiState.accounts,
                                    selectedOption = searchUiState.selectedAccount,
                                    onOptionSelected = { searchViewModel.onAccountChange(it) },
                                    getDisplayName = { it.name },
                                )
                                SearchableDropdown(
                                    label = "Category",
                                    options = searchUiState.categories,
                                    selectedOption = searchUiState.selectedCategory,
                                    onOptionSelected = { searchViewModel.onCategoryChange(it) },
                                    getDisplayName = { it.name },
                                )
                                SearchableDropdown(
                                    label = "Tag",
                                    options = searchUiState.tags,
                                    selectedOption = searchUiState.selectedTag,
                                    onOptionSelected = { searchViewModel.onTagChange(it) },
                                    getDisplayName = { it.name },
                                )
                                SearchableDropdown(
                                    label = "Transaction Type",
                                    options = listOf("All", "Income", "Expense"),
                                    selectedOption = searchUiState.transactionType.replaceFirstChar { it.uppercase() },
                                    onOptionSelected = { searchViewModel.onTypeChange(it) },
                                    getDisplayName = { it },
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    DateTextField(
                                        label = "Start Date",
                                        date = searchUiState.startDate,
                                        formatter = dateFormatter,
                                        onClick = { searchViewModel.onShowStartDatePicker(true) },
                                        onClear = { searchViewModel.onClearStartDate() },
                                        modifier = Modifier.weight(1f),
                                    )
                                    DateTextField(
                                        label = "End Date",
                                        date = searchUiState.endDate,
                                        formatter = dateFormatter,
                                        onClick = { searchViewModel.onShowEndDatePicker(true) },
                                        onClear = { searchViewModel.onClearEndDate() },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                OutlinedButton(
                                    onClick = { searchViewModel.clearFilters() },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("Clear All Filters") }
                            }
                        }
                    }
                }
            }
        }

        // --- 2. HEADER FOR CALENDAR NAVIGATION ---
        AnimatedVisibility(
            visible = searchUiState.displayDate != null,
            enter = expandVertically(),
            exit = shrinkVertically(),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                GlassPanel {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Showing results for",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = searchUiState.displayDate ?: "",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        // UI REFINEMENT: Safe to Spend moved here
                        if (safeToSpend != null) {
                            Spacer(Modifier.height(8.dp))
                            HorizontalDivider(
                                modifier = Modifier.width(40.dp),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Safe to Spend",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            PrivacyAwareText(
                                amount = safeToSpend,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maximumFractionDigits = 0,
                            )
                        }
                    }
                }

                if (daySummary != null && (daySummary!!.totalIncome > 0 || daySummary!!.totalExpenses > 0)) {
                    DaySummaryCard(summary = daySummary!!)
                }
            }
        }

        // --- 3. RESULTS LIST ---
        HorizontalDivider()

        if (searchResults.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // --- NEW: Header for Drilldown Mode ---
                if (searchUiState.isDrilldown) {
                    item {
                        val totalAmount = searchResults.sumOf { it.transaction.amount }
                        DrilldownHeader(
                            title = searchUiState.keyword,
                            totalAmount = totalAmount,
                            count = searchResults.size,
                        )
                    }
                } else {
                    item {
                        Text(
                            text = "Results (${searchResults.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }

                items(searchResults) { transactionDetails ->
                    TransactionItem(
                        transactionDetails = transactionDetails,
                        onClick = { navController.navigate("transaction_detail/${transactionDetails.transaction.id}") },
                        onCategoryClick = { transactionViewModel.requestCategoryChange(it) },
                    )
                }
            }
        } else if (searchUiState.hasSearched) {
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text("No transactions match your criteria.")
            }
        }
    }

    LaunchedEffect(Unit) {
        if (focusSearch && !focusAlreadyRequested && !searchUiState.isDrilldown) { // Update focus logic
            focusRequester.requestFocus()
            focusAlreadyRequested = true
        }
    }

    val isThemeDark = MaterialTheme.colorScheme.background.isDark()
    val popupContainerColor = if (isThemeDark) PopupSurfaceDark else PopupSurfaceLight

    if (searchUiState.showStartDatePicker) {
        val datePickerState =
            rememberDatePickerState(
                initialSelectedDateMillis =
                    searchUiState.startDate?.let { DateUtils.localMillisToPickerUtcMillis(it, TimeZone.getDefault()) },
            )
        DatePickerDialog(
            onDismissRequest = { searchViewModel.onShowStartDatePicker(false) },
            confirmButton = {
                TextButton(onClick = {
                    searchViewModel.onStartDateSelected(
                        datePickerState.selectedDateMillis?.let {
                            DateUtils.pickerUtcMillisToStartOfLocalDay(it, TimeZone.getDefault())
                        },
                    )
                    searchViewModel.onShowStartDatePicker(false)
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { searchViewModel.onShowStartDatePicker(false) }) { Text("Cancel") }
            },
            colors = DatePickerDefaults.colors(containerColor = popupContainerColor.copy(alpha = 1f)),
        ) {
            DatePicker(
                state = datePickerState,
                colors = DatePickerDefaults.colors(containerColor = popupContainerColor.copy(alpha = 1f)),
            )
        }
    }

    if (searchUiState.showEndDatePicker) {
        val datePickerState =
            rememberDatePickerState(
                initialSelectedDateMillis =
                    searchUiState.endDate?.let { DateUtils.localMillisToPickerUtcMillis(it, TimeZone.getDefault()) },
            )
        DatePickerDialog(
            onDismissRequest = { searchViewModel.onShowEndDatePicker(false) },
            confirmButton = {
                TextButton(onClick = {
                    searchViewModel.onEndDateSelected(
                        datePickerState.selectedDateMillis?.let {
                            DateUtils.pickerUtcMillisToEndOfLocalDay(it, TimeZone.getDefault())
                        },
                    )
                    searchViewModel.onShowEndDatePicker(false)
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { searchViewModel.onShowEndDatePicker(false) }) { Text("Cancel") }
            },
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
fun <T> SearchableDropdown(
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

@Composable
fun DateTextField(
    label: String,
    date: Long?,
    formatter: SimpleDateFormat,
    onClick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.clickable(onClick = onClick)) {
        OutlinedTextField(
            value = date?.let { formatter.format(Date(it)) } ?: "",
            onValueChange = {},
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth(),
            enabled = false,
            trailingIcon = {
                if (date != null) {
                    Box(Modifier.clickable(onClick = onClear)) {
                        Icon(Icons.Default.Clear, "Clear Date")
                    }
                } else {
                    Icon(Icons.Default.DateRange, "Select Date")
                }
            },
            colors =
                OutlinedTextFieldDefaults.colors(
                    disabledTextColor = MaterialTheme.colorScheme.onSurface,
                    disabledContainerColor = Color.Transparent,
                    disabledBorderColor = MaterialTheme.colorScheme.outline,
                    disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
        )
    }
}

@Composable
private fun DaySummaryCard(summary: FinancialSummary) {
    val incomeColor = MaterialTheme.colorScheme.primary
    val expenseColor = MaterialTheme.colorScheme.error

    GlassPanel {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Total Income",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PrivacyAwareText(
                    amount = summary.totalIncome.roundToLong(),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = incomeColor,
                    maximumFractionDigits = 0,
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Total Expense",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PrivacyAwareText(
                    amount = summary.totalExpenses.roundToLong(),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = expenseColor,
                    maximumFractionDigits = 0,
                )
            }
        }
    }
}

// --- NEW: A simple, clean header for the drilldown view (No Chart) ---
@Composable
private fun DrilldownHeader(
    title: String,
    totalAmount: Double,
    count: Int,
) {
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
                "Transactions for",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Total Value",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PrivacyAwareText(
                        amount = totalAmount,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maximumFractionDigits = 2,
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Visits",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "$count",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}
