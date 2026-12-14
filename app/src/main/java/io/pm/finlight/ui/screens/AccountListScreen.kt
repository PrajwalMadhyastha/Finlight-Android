// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/screens/AccountListScreen.kt
// REASON: FEATURE - The screen now observes the new `suggestedMerges` StateFlow.
// If potential duplicates are found, a dismissible `MergeSuggestionCard` is
// displayed at the top of the list. This card allows the user to either dismiss
// the suggestion or tap "View" to automatically enter selection mode with the
// suggested accounts pre-selected, creating a seamless, intelligent workflow.
// =================================================================================
package io.pm.finlight.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.navigation.NavController
import io.pm.finlight.Account
import io.pm.finlight.AccountWithBalance
import io.pm.finlight.CreditCardMetrics
import io.pm.finlight.isCreditCard
import io.pm.finlight.ui.components.GlassPanel
import io.pm.finlight.ui.components.PrivacyAwareText
import io.pm.finlight.ui.components.rememberDragDropState
import io.pm.finlight.ui.components.rememberSafeBankLogoPainter
import io.pm.finlight.ui.theme.LocalPrivacyMode
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import io.pm.finlight.ui.theme.PopupSurfaceDark
import io.pm.finlight.ui.theme.PopupSurfaceLight
import io.pm.finlight.ui.theme.getUtilizationColor
import io.pm.finlight.ui.viewmodel.AccountViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.*

private fun Color.isDark() = (red * 0.299 + green * 0.587 + blue * 0.114) < 0.5

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AccountListScreen(
    navController: NavController,
    viewModel: AccountViewModel,
    initialReorder: Boolean = false,
) {
    val accounts by viewModel.accountsWithBalance.collectAsState(initial = emptyList())
    val snackbarHostState = remember { SnackbarHostState() }

    val isSelectionMode by viewModel.isSelectionModeActive.collectAsState()
    val selectedIds by viewModel.selectedAccountIds.collectAsState()
    val isReorderMode by viewModel.isReorderModeActive.collectAsState()
    val reorderDraftAccounts by viewModel.reorderDraftAccounts.collectAsState()
    val suggestedMerges by viewModel.suggestedMerges.collectAsState()
    val ccMetricsMap by viewModel.creditCardMetrics.collectAsState()
    var showMergeDialog by remember { mutableStateOf(false) }

    var hasHandledInitialReorder by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(initialReorder) {
        if (initialReorder && !hasHandledInitialReorder) {
            hasHandledInitialReorder = true
            viewModel.enterReorderMode()
        }
    }

    BackHandler(enabled = isReorderMode) {
        viewModel.cancelReorderMode()
    }

    val coroutineScope = rememberCoroutineScope()
    var overscrollJob by remember { mutableStateOf<Job?>(null) }
    val dragDropState =
        rememberDragDropState(
            pinnedIndices = emptySet(),
            onMove = viewModel::moveReorderAccount,
        )

    LaunchedEffect(isReorderMode) {
        if (!isReorderMode) {
            overscrollJob?.cancel()
            overscrollJob = null
            dragDropState.onDragEnd()
        }
    }

    LaunchedEffect(key1 = viewModel.uiEvent) {
        viewModel.uiEvent.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        topBar = {
            AnimatedVisibility(
                visible = isSelectionMode || isReorderMode,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                if (isReorderMode) {
                    TopAppBar(
                        title = { Text("Reorder Accounts") },
                        navigationIcon = {
                            IconButton(onClick = { viewModel.cancelReorderMode() }) {
                                Icon(Icons.Default.Close, contentDescription = "Cancel Reorder")
                            }
                        },
                        actions = {
                            TextButton(onClick = { viewModel.saveReorder() }) {
                                Icon(Icons.Default.Check, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Done")
                            }
                        },
                        colors =
                            TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp),
                            ),
                    )
                } else {
                    TopAppBar(
                        title = { Text("${selectedIds.size} selected") },
                        navigationIcon = {
                            TextButton(onClick = { viewModel.clearSelectionMode() }) {
                                Icon(Icons.Default.Close, contentDescription = "Cancel Selection")
                                Spacer(Modifier.width(4.dp))
                                Text("Cancel")
                            }
                        },
                        actions = {
                            TextButton(
                                onClick = { showMergeDialog = true },
                                enabled = selectedIds.size >= 2,
                            ) {
                                Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = "Merge Accounts")
                                Spacer(Modifier.width(4.dp))
                                Text("Merge")
                            }
                        },
                        colors =
                            TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp),
                            ),
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = Color.Transparent,
    ) { innerPadding ->
        val displayedAccounts =
            if (isReorderMode && reorderDraftAccounts.isNotEmpty()) {
                reorderDraftAccounts
            } else {
                accounts.distinctBy { it.account.id }
            }

        val dragModifier =
            if (isReorderMode) {
                Modifier.pointerInput(isReorderMode) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { offset -> dragDropState.onDragStart(offset) },
                        onDrag = { change, offset ->
                            change.consume()
                            dragDropState.onDrag(offset)
                            if (overscrollJob?.isActive == true) return@detectDragGesturesAfterLongPress
                            dragDropState
                                .checkForOverScroll()
                                .takeIf { it != 0f }
                                ?.let { overscrollJob = coroutineScope.launch { dragDropState.lazyListState.scrollBy(it) } }
                                ?: run { overscrollJob?.cancel() }
                        },
                        onDragEnd = {
                            overscrollJob?.cancel()
                            overscrollJob = null
                            dragDropState.onDragEnd()
                        },
                        onDragCancel = {
                            overscrollJob?.cancel()
                            overscrollJob = null
                            dragDropState.onDragEnd()
                        },
                    )
                }
            } else {
                Modifier
            }

        LazyColumn(
            state = dragDropState.lazyListState,
            modifier =
                Modifier
                    .padding(innerPadding)
                    .then(dragModifier),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (suggestedMerges.isNotEmpty() && !isSelectionMode && !isReorderMode) {
                item {
                    MergeSuggestionCard(
                        suggestion = suggestedMerges.first(),
                        onViewClick = {
                            viewModel.enterSelectionModeWithSuggestions(listOf(it.first, it.second))
                        },
                        onDismissClick = {
                            viewModel.dismissMergeSuggestion(it)
                        },
                    )
                }
            }

            itemsIndexed(
                items = displayedAccounts,
                key = { _, item -> "acc_${item.account.id}" },
            ) { index, accountWithBalance ->
                val itemKey = "acc_${accountWithBalance.account.id}"
                val isBeingDragged = isReorderMode && dragDropState.draggingItemKey == itemKey
                val dragElevation by animateFloatAsState(if (isBeingDragged) 8f else 0f, label = "accountDragElevation")

                AccountListItem(
                    modifier = Modifier.animateItemPlacement(),
                    accountWithBalance = accountWithBalance,
                    creditCardMetrics = ccMetricsMap[accountWithBalance.account.id],
                    isSelectionMode = isSelectionMode,
                    isSelected = accountWithBalance.account.id in selectedIds,
                    isReorderMode = isReorderMode,
                    index = index,
                    lastIndex = displayedAccounts.lastIndex,
                    isBeingDragged = isBeingDragged,
                    dragTranslationY = dragDropState.draggingItemTranslationY,
                    dragElevation = dragElevation,
                    onToggleSelection = { viewModel.toggleAccountSelection(accountWithBalance.account.id) },
                    onEnterSelectionMode = { viewModel.enterSelectionMode(accountWithBalance.account.id) },
                    onNavigateToDetail = { navController.navigate("account_detail/${accountWithBalance.account.id}") },
                    onEditClick = { navController.navigate("edit_account/${accountWithBalance.account.id}") },
                    onMoveUp = { viewModel.moveReorderAccount(index, index - 1) },
                    onMoveDown = { viewModel.moveReorderAccount(index, index + 1) },
                )
            }
        }
    }

    if (showMergeDialog) {
        val accountsToMerge = accounts.filter { it.account.id in selectedIds }
        MergeConfirmationDialog(
            accountsToMerge = accountsToMerge,
            onDismiss = { showMergeDialog = false },
            onConfirm = { destinationAccountId ->
                viewModel.mergeSelectedAccounts(destinationAccountId)
                showMergeDialog = false
            },
        )
    }
}

@Composable
private fun MergeSuggestionCard(
    suggestion: Pair<Account, Account>,
    onViewClick: (Pair<Account, Account>) -> Unit,
    onDismissClick: (Pair<Account, Account>) -> Unit,
) {
    GlassPanel {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = "Suggestion",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(end = 12.dp),
                )
                Text(
                    "Potential Duplicates Found",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "We found accounts with similar names that you might want to merge:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "• ${suggestion.first.name}\n• ${suggestion.second.name}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = { onDismissClick(suggestion) }) {
                    Text("Dismiss")
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onViewClick(suggestion) }) {
                    Text("View Suggestion")
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountListItem(
    modifier: Modifier = Modifier,
    accountWithBalance: AccountWithBalance,
    creditCardMetrics: CreditCardMetrics? = null,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    isReorderMode: Boolean = false,
    index: Int = 0,
    lastIndex: Int = 0,
    isBeingDragged: Boolean = false,
    dragTranslationY: Float = 0f,
    dragElevation: Float = 0f,
    onToggleSelection: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onNavigateToDetail: () -> Unit,
    onEditClick: () -> Unit,
    onMoveUp: () -> Unit = {},
    onMoveDown: () -> Unit = {},
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")) }
    val isPrivacyMode = LocalPrivacyMode.current
    val backgroundColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent
    val interactionModifier =
        if (isReorderMode) {
            Modifier
        } else {
            Modifier.combinedClickable(
                onClick = { if (isSelectionMode) onToggleSelection() else onNavigateToDetail() },
                onLongClick = { if (!isSelectionMode) onEnterSelectionMode() },
            )
        }

    GlassPanel(
        modifier =
            modifier
                .zIndex(if (isBeingDragged) 1f else 0f)
                .graphicsLayer {
                    translationY = if (isBeingDragged) dragTranslationY else 0f
                }
                .shadow(dragElevation.dp, RoundedCornerShape(24.dp))
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(backgroundColor)
                .then(interactionModifier),
    ) {
        Row(
            modifier =
                Modifier.padding(
                    horizontal = if (isReorderMode) 16.dp else 24.dp,
                    vertical = if (isReorderMode) 14.dp else 16.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isReorderMode) 12.dp else 16.dp),
        ) {
            Image(
                painter = rememberSafeBankLogoPainter(accountWithBalance.account.name),
                contentDescription = "${accountWithBalance.account.name} Logo",
                modifier = Modifier.size(40.dp),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = accountWithBalance.account.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (creditCardMetrics != null) {
                    Spacer(Modifier.height(2.dp))
                    if (creditCardMetrics.creditLimit != null) {
                        val unbilledText =
                            if (isPrivacyMode) {
                                "₹ ****"
                            } else {
                                currencyFormat.format(creditCardMetrics.currentCycleUnbilled)
                            }
                        val limitText =
                            if (isPrivacyMode) {
                                "₹ ****"
                            } else {
                                currencyFormat.format(creditCardMetrics.creditLimit)
                            }
                        Text(
                            text = "Unbilled: $unbilledText / $limitText",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics { if (isPrivacyMode) contentDescription = "Hidden balance" },
                        )
                        Spacer(Modifier.height(6.dp))
                        val utilization = creditCardMetrics.utilizationPercentage ?: 0f
                        val progress = (utilization / 100f).coerceIn(0f, 1f)
                        val progressColor = getUtilizationColor(utilization)
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = progressColor,
                            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${String.format(Locale.getDefault(), "%.1f", utilization)}% used • ${creditCardMetrics.daysRemainingInCycle}d left",
                            style = MaterialTheme.typography.labelSmall,
                            color = progressColor,
                        )
                    } else {
                        PrivacyAwareText(
                            amount = creditCardMetrics.currentCycleUnbilled,
                            prefix = "Unbilled: ",
                            suffix = " • ${creditCardMetrics.daysRemainingInCycle}d left",
                            maximumFractionDigits = 2,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (creditCardMetrics.excludedAndRepaidAmount >= 0.01) {
                        Spacer(Modifier.height(2.dp))
                        PrivacyAwareText(
                            amount = creditCardMetrics.currentCycleSpend,
                            prefix = "Personal spend: ",
                            maximumFractionDigits = 2,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (accountWithBalance.account.isCreditCard && (accountWithBalance.account.creditLimit ?: 0.0) > 0.0) {
                    PrivacyAwareText(
                        amount = accountWithBalance.account.creditLimit ?: 0.0,
                        prefix = "Limit: ",
                        maximumFractionDigits = 2,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    PrivacyAwareText(
                        amount = accountWithBalance.balance,
                        prefix = "Balance: ",
                        maximumFractionDigits = 2,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            when {
                isReorderMode -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(
                                onClick = onMoveUp,
                                enabled = index > 0,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowUp,
                                    contentDescription = "Move ${accountWithBalance.account.name} up",
                                )
                            }
                            IconButton(
                                onClick = onMoveDown,
                                enabled = index < lastIndex,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Move ${accountWithBalance.account.name} down",
                                )
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.DragHandle,
                            contentDescription = "Drag ${accountWithBalance.account.name} to reorder",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                isSelectionMode -> {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onToggleSelection() },
                    )
                }
                else -> {
                    IconButton(onClick = onEditClick) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "Edit Account",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MergeConfirmationDialog(
    accountsToMerge: List<AccountWithBalance>,
    onDismiss: () -> Unit,
    onConfirm: (destinationAccountId: Int) -> Unit,
) {
    var selectedDestinationId by remember { mutableStateOf<Int?>(null) }
    val isThemeDark = MaterialTheme.colorScheme.background.isDark()
    val popupContainerColor = if (isThemeDark) PopupSurfaceDark else PopupSurfaceLight

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = popupContainerColor,
        icon = { Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = "Merge") },
        title = { Text("Merge Accounts") },
        text = {
            Column {
                Text(
                    "Select one account to keep. All transactions from the other accounts will be moved to this one, and the other accounts will be permanently deleted.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                accountsToMerge.forEach { accountWithBalance ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = (accountWithBalance.account.id == selectedDestinationId),
                                onClick = { selectedDestinationId = accountWithBalance.account.id },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = (accountWithBalance.account.id == selectedDestinationId),
                            onClick = { selectedDestinationId = accountWithBalance.account.id },
                        )
                        Text(
                            text = accountWithBalance.account.name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 16.dp),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { selectedDestinationId?.let { onConfirm(it) } },
                enabled = selectedDestinationId != null,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) {
                Text("Confirm Merge")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun AccountListItemNormalPreview() {
    PersonalFinanceAppTheme {
        AccountListItem(
            accountWithBalance =
                AccountWithBalance(
                    account = Account(id = 1, name = "HDFC Salary", type = "Bank", displayOrder = 0),
                    balance = 85000.0,
                ),
            isSelectionMode = false,
            isSelected = false,
            onToggleSelection = {},
            onEnterSelectionMode = {},
            onNavigateToDetail = {},
            onEditClick = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AccountListItemReorderPreview() {
    PersonalFinanceAppTheme {
        AccountListItem(
            accountWithBalance =
                AccountWithBalance(
                    account = Account(id = 1, name = "HDFC Salary", type = "Bank", displayOrder = 0),
                    balance = 85000.0,
                ),
            isSelectionMode = false,
            isSelected = false,
            isReorderMode = true,
            index = 1,
            lastIndex = 2,
            onToggleSelection = {},
            onEnterSelectionMode = {},
            onNavigateToDetail = {},
            onEditClick = {},
        )
    }
}
