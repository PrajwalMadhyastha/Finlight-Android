// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/components/MerchantPredictionSheet.kt
// REASON: FIX (Crash) - Fixed "Key already used" crash in LazyColumn by making
// the item key more unique. Since the search query groups by description,
// category, and account, all three must be part of the key.
// UI REFINEMENT - Updated `PredictionItem` to display the account name as
// supporting text. This helps users distinguish between similar suggestions
// (e.g., same merchant used with different accounts) and brings it in line
// with the `PredictionCarousel` in the Add Transaction screen.
// FIX (Copy/Paste) - Replaced the system text selection popup toolbar with the
// shared InlineTextToolbar workaround (see InlineTextToolbar.kt). The system
// PopupWindow-based toolbar cannot receive touch events inside a ModalBottomSheet
// due to a Compose AnchoredDraggable conflict.
// =================================================================================
package io.pm.finlight.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.data.model.MerchantPrediction
import io.pm.finlight.ui.auth.RouteExitEffect
import kotlinx.coroutines.delay

/**
 * Holds the merchant search query in the caller's composition (outside the ModalBottomSheet popup), so it is
 * saved by the route's SaveableStateRegistry across an App Lock relock, and clears the ViewModel's merchant
 * search when the caller leaves the composition for real (RouteExitEffect). Call it only while the merchant
 * sheet is selected: each new selection starts from [initialDescription] with the cursor at the end.
 */
@Composable
fun rememberMerchantSheetQuery(
    viewModel: TransactionViewModel,
    initialDescription: String,
): MutableState<TextFieldValue> {
    val query =
        rememberSaveable(stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(initialDescription, TextRange(initialDescription.length)))
        }
    RouteExitEffect { viewModel.clearMerchantSearch() }
    return query
}

@Composable
fun MerchantPredictionSheet(
    viewModel: TransactionViewModel,
    query: TextFieldValue,
    onQueryValueChange: (TextFieldValue) -> Unit,
    onQueryChanged: (String) -> Unit,
    onPredictionSelected: (prediction: MerchantPrediction) -> Unit,
    onManualSave: (newDescription: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var isSelectionCommitted by remember { mutableStateOf(false) }
    val predictions by viewModel.merchantPredictions.collectAsState()
    val focusRequester = remember { FocusRequester() }

    // Custom inline toolbar — sidesteps the ModalBottomSheet PopupWindow bug.
    val inlineToolbar = rememberInlineTextToolbar()

    // Trigger search when the description text changes
    // Also re-pushes a query restored after an App Lock relock.
    LaunchedEffect(query.text) {
        viewModel.onMerchantSearchQueryChanged(query.text)
    }

    // Request focus when the sheet appears
    LaunchedEffect(Unit) {
        delay(100) // Small delay to ensure UI is ready
        focusRequester.requestFocus()
    }

    // Provide the custom toolbar to all children
    CompositionLocalProvider(LocalTextToolbar provides inlineToolbar) {
        Column(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .statusBarsPadding()
                    .padding(16.dp)
                    .navigationBarsPadding(),
        ) {
            Text(
                "Merchant / Description",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(16.dp))

            // Inline Cut / Copy / Paste action bar — visible when text is selected.
            InlineTextToolbarActionBar(inlineToolbar)

            OutlinedTextField(
                value = query,
                onValueChange = {
                    val previousText = query.text
                    onQueryValueChange(it)
                    if (!isSelectionCommitted && it.text != previousText) {
                        onQueryChanged(it.text)
                    }
                },
                label = { Text("Search or enter new merchant") },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("description_text_field")
                        .focusRequester(focusRequester),
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
            Spacer(Modifier.height(16.dp))

            if (predictions.isNotEmpty()) {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    // --- FIX: Use a more unique key (description + category + account) ---
                    items(predictions, key = { "${it.description}_${it.categoryId}_${it.accountId}" }) { prediction ->
                        PredictionItem(
                            prediction = prediction,
                            onClick = {
                                isSelectionCommitted = true
                                onQueryValueChange(
                                    TextFieldValue(
                                        prediction.description,
                                        TextRange(prediction.description.length),
                                    ),
                                )
                                onPredictionSelected(prediction)
                            },
                        )
                    }
                }
            } else if (query.text.length > 1) {
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "No past transactions found matching '${query.text}'",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        isSelectionCommitted = true
                        onManualSave(query.text)
                    },
                    enabled = query.text.isNotBlank(),
                    modifier = Modifier.testTag("merchant_save_button")
                ) {
                    Text("Save")
                }
            }
        }
    }
}

@Composable
private fun PredictionItem(
    prediction: MerchantPrediction,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = {
            Text(
                text = prediction.description,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        supportingContent = {
            // --- NEW: Display account name if available ---
            prediction.accountName?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingContent = {
            if (prediction.categoryName != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = prediction.categoryName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    CategoryIconDisplay(
                        iconKey = prediction.categoryIconKey,
                        colorKey = prediction.categoryColorKey,
                        name = prediction.categoryName,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
