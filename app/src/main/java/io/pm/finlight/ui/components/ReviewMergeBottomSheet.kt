package io.pm.finlight.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.pm.finlight.Category
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.ui.theme.ExpenseRedDark
import io.pm.finlight.ui.theme.ExpenseRedLight
import io.pm.finlight.ui.theme.IncomeGreenDark
import io.pm.finlight.ui.theme.IncomeGreenLight
import io.pm.finlight.ui.theme.LocalPrivacyMode
import io.pm.finlight.ui.theme.PopupSurfaceDark
import io.pm.finlight.ui.theme.PopupSurfaceLight
import io.pm.finlight.utils.FormatUtils

@Composable
fun ReviewMergeBottomSheet(
    selectedTransactions: List<TransactionDetails>,
    anchorTransactionId: Int?,
    categories: List<Category>,
    onAnchorSelected: (Int) -> Unit,
    onSaveAnchorDetails: (String, Int?, String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    var isEditingAnchor by remember { mutableStateOf(false) }

    if (isEditingAnchor) {
        val anchorTxn = selectedTransactions.find { it.transaction.id == anchorTransactionId }?.transaction
        if (anchorTxn != null) {
            EditAnchorView(
                transaction = anchorTxn,
                categories = categories,
                onSave = { desc, catId, notes ->
                    onSaveAnchorDetails(desc, catId, notes)
                    isEditingAnchor = false
                },
                onCancel = { isEditingAnchor = false }
            )
        } else {
            isEditingAnchor = false
        }
        return
    }

    // Calculate net amount using signed arithmetic
    fun signedAmount(txn: TransactionDetails): Double =
        if (txn.transaction.transactionType == TransactionType.INCOME) txn.transaction.amount else -txn.transaction.amount

    val netSigned = selectedTransactions.sumOf { signedAmount(it) }
    val finalAmount = kotlin.math.abs(netSigned)
    val finalType = if (netSigned >= 0.0) "Income" else "Expense"

    val isDark = isSystemInDarkTheme()
    val incomeGreen = if (isDark) IncomeGreenDark else IncomeGreenLight
    val expenseRed = if (isDark) ExpenseRedDark else ExpenseRedLight

    val pillColor = if (netSigned >= 0.0) incomeGreen else expenseRed
    val isPrivacyMode = LocalPrivacyMode.current
    val formattedAmount = if (isPrivacyMode) "₹ ****" else FormatUtils.currencyFormatter.format(finalAmount)

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.9f) // Prevents ModalBottomSheet from dismissing due to height shrinkage
                .animateContentSize()
                .padding(16.dp)
                .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            "Review Merge",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Text(
            "Select the main (anchor) transaction. All other transactions will be merged into it, keeping its category and date. Notes and tags will be combined.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Net Result Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(pillColor.copy(alpha = 0.2f))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Net Result: $formattedAmount ($finalType)",
                    color = pillColor,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { if (isPrivacyMode) contentDescription = "Hidden balance" },
                )
            }
        }

        HorizontalDivider()

        Text(
            "Selected Transactions (${selectedTransactions.size})",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        // Cross-account info banner — shown when the selection spans multiple accounts.
        val uniqueAccountNames = selectedTransactions.mapNotNull { it.accountName }.toSet()
        if (uniqueAccountNames.size > 1) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f))
                        .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.AccountBalance,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text =
                        "Merging across ${uniqueAccountNames.size} accounts. " +
                            "The result will be recorded under the anchor's account.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(selectedTransactions, key = { it.transaction.id }) { item ->
                val isSelected = item.transaction.id == anchorTransactionId
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onAnchorSelected(item.transaction.id) }
                            .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = { onAnchorSelected(item.transaction.id) }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.transaction.description,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!item.accountName.isNullOrBlank()) {
                            Text(
                                text = item.accountName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = FormatUtils.displayDateFormatter.format(item.transaction.date),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    PrivacyAwareText(
                        amount = item.transaction.amount,
                        maximumFractionDigits = 2,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (item.transaction.transactionType == TransactionType.INCOME) incomeGreen else expenseRed,
                    )
                }
            }
        }

        OutlinedButton(
            onClick = { isEditingAnchor = true },
            modifier = Modifier.fillMaxWidth(),
            enabled = anchorTransactionId != null
        ) {
            Text("Edit Anchor Details")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f)
            ) {
                Text("Cancel")
            }
            Button(
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                enabled = anchorTransactionId != null
            ) {
                Text("Confirm Merge")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditAnchorView(
    transaction: Transaction,
    categories: List<Category>,
    onSave: (String, Int?, String) -> Unit,
    onCancel: () -> Unit
) {
    var description by remember { mutableStateOf(transaction.description) }
    var notes by remember { mutableStateOf(transaction.notes ?: "") }
    var selectedCategoryId by remember { mutableStateOf(transaction.categoryId) }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .animateContentSize()
                .padding(16.dp)
                .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            "Edit Anchor Details",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text("Description") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        var expanded by remember { mutableStateOf(false) }
        val selectedCat = categories.find { it.id == selectedCategoryId }

        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = !expanded }
        ) {
            OutlinedTextField(
                value = selectedCat?.name ?: "Select Category",
                onValueChange = {},
                readOnly = true,
                label = { Text("Category") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier.menuAnchor().fillMaxWidth()
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier =
                    Modifier
                        .background(if (isSystemInDarkTheme()) PopupSurfaceDark else PopupSurfaceLight)
                        .heightIn(max = 250.dp)
            ) {
                categories.forEach { cat ->
                    DropdownMenuItem(
                        text = { Text(cat.name) },
                        onClick = {
                            selectedCategoryId = cat.id
                            expanded = false
                        }
                    )
                }
            }
        }

        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text("Notes") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f)
            ) {
                Text("Cancel")
            }
            Button(
                onClick = { onSave(description, selectedCategoryId, notes) },
                modifier = Modifier.weight(1f),
                enabled = description.isNotBlank()
            ) {
                Text("Save")
            }
        }
    }
}
