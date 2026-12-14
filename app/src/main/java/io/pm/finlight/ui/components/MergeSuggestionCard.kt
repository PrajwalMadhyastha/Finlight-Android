package io.pm.finlight.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallMerge
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.pm.finlight.TransactionDetails
import io.pm.finlight.ui.theme.LocalPrivacyMode
import java.text.NumberFormat
import java.util.Locale

@Composable
fun MergeSuggestionCard(
    suggestion: Pair<TransactionDetails, List<TransactionDetails>>,
    onMerge: () -> Unit,
    onDismiss: () -> Unit
) {
    val parent = suggestion.first.transaction
    val children = suggestion.second.map { it.transaction }

    val currencyFormat = NumberFormat.getCurrencyInstance(Locale("en", "IN"))
    val isPrivacyMode = LocalPrivacyMode.current

    val childrenTotal = children.sumOf { it.amount }
    val totalAmount = if (isPrivacyMode) "₹ ****" else currencyFormat.format(parent.amount + childrenTotal)
    val merchant = parent.description

    GlassPanel(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CallMerge,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Merge Suggestion",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(24.dp).testTag("dismiss_merge_suggestion_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val countText = if (children.size == 1) "another charge" else "${children.size} similar charges"
            Text(
                text = "We noticed $countText at $merchant.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = onMerge,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("merge_button"),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
            ) {
                Text(
                    text = "Merge for a total of $totalAmount",
                    modifier = Modifier.semantics { if (isPrivacyMode) contentDescription = "Hidden balance" },
                )
            }
        }
    }
}
