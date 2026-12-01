// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/screens/AccountDetailScreen.kt
// REASON: FEATURE (Help System - Phase 3) - Wrapped the screen in a Scaffold
// and added a TopAppBar with a HelpActionIcon to provide users with contextual
// guidance.
// FIX (UI) - Removed the local Scaffold and TopAppBar. The main NavHost now
// provides a centralized TopAppBar, and this change removes the duplicate,
// resolving a UI bug.
// =================================================================================
package io.pm.finlight.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import io.pm.finlight.Account
import io.pm.finlight.CreditCardMetrics
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.isCreditCard
import io.pm.finlight.ui.components.GlassPanel
import io.pm.finlight.ui.components.rememberSafeBankLogoPainter
import io.pm.finlight.ui.theme.ExpenseRedDark
import io.pm.finlight.ui.theme.ExpenseRedLight
import io.pm.finlight.ui.theme.IncomeGreenDark
import io.pm.finlight.ui.theme.IncomeGreenLight
import io.pm.finlight.ui.theme.getUtilizationColor
import io.pm.finlight.ui.viewmodel.AccountViewModel
import io.pm.finlight.utils.FormatUtils
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountDetailScreen(
    navController: NavController,
    viewModel: AccountViewModel,
    accountId: Int,
) {
    val account by viewModel.getAccountById(accountId).collectAsState(initial = null)
    val balance by viewModel.getAccountBalance(accountId).collectAsState(initial = 0L)
    val transactions by viewModel.getTransactionsForAccount(accountId).collectAsState(initial = emptyList())
    val creditCardMetrics by remember(accountId) { viewModel.getCreditCardMetrics(accountId) }.collectAsState(initial = null)

    val currentAccount = account ?: return // Don't compose if account is not loaded yet

    var showOnlyCurrentCycle by rememberSaveable { mutableStateOf(true) }

    val displayedTransactions =
        remember(transactions, creditCardMetrics, showOnlyCurrentCycle) {
            val metrics = creditCardMetrics
            if (metrics != null && showOnlyCurrentCycle) {
                transactions.filter {
                    it.transaction.date in metrics.cycleStartDate..metrics.cycleEndDate
                }
            } else {
                transactions
            }
        }

    LazyColumn(
        modifier =
            Modifier
                .fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            AccountDetailHeader(
                account = currentAccount,
                balance = balance,
                transactionCount = transactions.size,
                creditCardMetrics = creditCardMetrics,
            )
        }

        if (creditCardMetrics != null) {
            item {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (showOnlyCurrentCycle) "Current Cycle Transactions" else "All Transactions",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilterChip(
                        selected = showOnlyCurrentCycle,
                        onClick = { showOnlyCurrentCycle = !showOnlyCurrentCycle },
                        label = { Text(if (showOnlyCurrentCycle) "This Cycle" else "All") },
                        leadingIcon =
                            if (showOnlyCurrentCycle) {
                                {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                                    )
                                }
                            } else {
                                null
                            },
                    )
                }
            }
        } else if (transactions.isNotEmpty()) {
            item {
                Text(
                    text = "Recent Transactions",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        if (displayedTransactions.isNotEmpty()) {
            items(displayedTransactions, key = { it.transaction.id }) { details ->
                // --- UPDATED: Pass the navigation logic to the item ---
                AccountDetailTransactionItem(
                    transactionDetails = details,
                    onClick = {
                        navController.navigate("transaction_detail/${details.transaction.id}")
                    },
                )
            }
        } else {
            item {
                GlassPanel(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                    ) {
                        Text(
                            text =
                                if (creditCardMetrics != null && showOnlyCurrentCycle) {
                                    "No transactions in the current billing cycle."
                                } else {
                                    "No transactions for this account yet."
                                },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountDetailHeader(
    account: Account,
    balance: Long,
    transactionCount: Int,
    creditCardMetrics: CreditCardMetrics? = null,
) {
    val currencyFormat =
        remember {
            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")).apply {
                maximumFractionDigits = 0
                roundingMode = RoundingMode.HALF_EVEN
            }
        }
    val balanceColor =
        when {
            balance > 0 -> MaterialTheme.colorScheme.primary
            balance < 0 -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurface
        }

    GlassPanel {
        // Transaction count badge — anchored to the top-right of the GlassPanel
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp),
        ) {
            Text(
                text = if (transactionCount == 1) "1 Txn" else "$transactionCount Txns",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(
                painter = rememberSafeBankLogoPainter(account.name),
                contentDescription = "${account.name} Logo",
                modifier = Modifier.size(50.dp),
            )

            if (creditCardMetrics != null) {
                val roundedUnbilled =
                    BigDecimal.valueOf(creditCardMetrics.currentCycleUnbilled)
                        .setScale(0, RoundingMode.HALF_EVEN)
                val roundedSpend =
                    BigDecimal.valueOf(creditCardMetrics.currentCycleSpend)
                        .setScale(0, RoundingMode.HALF_EVEN)
                val displayedExcludedDelta = roundedUnbilled.subtract(roundedSpend)

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Total Unbilled",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = currencyFormat.format(roundedUnbilled),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Personal Spend: ${currencyFormat.format(roundedSpend)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (displayedExcludedDelta > BigDecimal.ZERO) {
                        Text(
                            text = "Excluded / Repaid: ${currencyFormat.format(displayedExcludedDelta)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val cycleDateFormatter = remember { FormatUtils.getFormatter("dd MMM", Locale.getDefault()) }
                    val startFormatted = cycleDateFormatter.format(Date(creditCardMetrics.cycleStartDate))
                    val endFormatted = cycleDateFormatter.format(Date(creditCardMetrics.cycleEndDate))
                    Text(
                        text = "Cycle: $startFormatted – $endFormatted (${creditCardMetrics.daysRemainingInCycle}d left)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Total Balance: ${currencyFormat.format(balance)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = balanceColor,
                    )
                }

                if (creditCardMetrics.creditLimit != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val utilization = creditCardMetrics.utilizationPercentage ?: 0f
                            val progress = (utilization / 100f).coerceIn(0f, 1f)
                            val statusColor = getUtilizationColor(utilization)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Credit Utilization",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "${String.format(Locale.getDefault(), "%.1f", utilization)}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = statusColor,
                                )
                            }

                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                color = statusColor,
                                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Available: ${currencyFormat.format(creditCardMetrics.availableLimit ?: 0.0)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "Limit: ${currencyFormat.format(creditCardMetrics.creditLimit)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            } else if (account.isCreditCard && (account.creditLimit ?: 0.0) > 0.0) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Credit Limit",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = currencyFormat.format(account.creditLimit),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Total Balance: ${currencyFormat.format(balance)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = balanceColor,
                    )
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Current Balance",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = currencyFormat.format(balance),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = balanceColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountDetailTransactionItem(
    transactionDetails: TransactionDetails,
    // --- NEW: Accept an onClick lambda ---
    onClick: () -> Unit,
) {
    val contentAlpha = if (transactionDetails.transaction.isExcluded) 0.5f else 1f
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")) }
    val dateFormatter = remember { FormatUtils.getFormatter("dd MMM, yyyy", Locale.getDefault()) }

    // --- UPDATED: Apply the clickable modifier to the GlassPanel ---
    GlassPanel(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = transactionDetails.transaction.description,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                )
                Text(
                    text = dateFormatter.format(Date(transactionDetails.transaction.date)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                )
            }
            Spacer(Modifier.width(16.dp))

            val isIncome = transactionDetails.transaction.transactionType == TransactionType.INCOME
            val amountColor =
                if (isSystemInDarkTheme()) {
                    if (isIncome) IncomeGreenDark else ExpenseRedDark
                } else {
                    if (isIncome) IncomeGreenLight else ExpenseRedLight
                }.copy(alpha = contentAlpha)

            Text(
                text = currencyFormat.format(transactionDetails.transaction.amount),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                color = amountColor,
            )
        }
    }
}
