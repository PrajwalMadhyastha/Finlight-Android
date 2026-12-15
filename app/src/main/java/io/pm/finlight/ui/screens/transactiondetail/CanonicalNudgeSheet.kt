package io.pm.finlight.ui.screens.transactiondetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.pm.finlight.CanonicalNudgeSheetState

internal val CANONICAL_NUDGE_TOP_GAP: Dp = 48.dp
internal val CANONICAL_NUDGE_ADAPTIVE_GAP_MIN_HEIGHT: Dp = 480.dp

internal fun canonicalNudgeContainerColor(base: Color): Color = base.copy(alpha = 1f)

internal fun canonicalNudgeTopReservedHeight(
    topInset: Dp,
    windowHeight: Dp,
): Dp = topInset + if (windowHeight >= CANONICAL_NUDGE_ADAPTIVE_GAP_MIN_HEIGHT) CANONICAL_NUDGE_TOP_GAP else 0.dp

internal fun canonicalNudgeMaxContentHeight(
    availableHeight: Dp,
    topReservedHeight: Dp,
): Dp = (availableHeight - topReservedHeight).coerceAtLeast(0.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanonicalNudgeSheet(
    state: CanonicalNudgeSheetState,
    onToggleVariant: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    containerColor: Color,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val topInset = WindowInsets.safeDrawing.only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding()
    val windowHeight = LocalConfiguration.current.screenHeightDp.dp
    val topReservedHeight = canonicalNudgeTopReservedHeight(topInset = topInset, windowHeight = windowHeight)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        windowInsets = WindowInsets(0),
        containerColor = canonicalNudgeContainerColor(containerColor),
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.onSurfaceVariant) },
        modifier = modifier,
    ) {
        CanonicalNudgeSheetContent(
            state = state,
            onToggleVariant = onToggleVariant,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            topReservedHeight = topReservedHeight,
        )
    }
}

/**
 * Bottom sheet content displayed after a rename rule is saved, surfacing historical transactions
 * from other accounts whose raw merchant name is canonically equivalent to the newly
 * saved canonical name. The user can tick each variant and apply the rename in bulk.
 *
 * Precondition: requires a height-bounded parent; in an unbounded parent (`Constraints.Infinity`),
 * the `weight(1f, fill = false)` list receives zero height.
 */
@Composable
fun CanonicalNudgeSheetContent(
    state: CanonicalNudgeSheetState,
    onToggleVariant: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    topReservedHeight: Dp = 0.dp,
) {
    val selectedCount = state.selectedRawNames.size

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = canonicalNudgeMaxContentHeight(maxHeight, topReservedHeight))
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
            ) {
                item {
                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Similar merchants found",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "These merchant names from other accounts look like \"${state.canonicalName}\". Apply the rename to them too?",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                }

                items(state.variants, key = { it.rawName }) { variant ->
                    val isSelected = variant.rawName in state.selectedRawNames
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onToggleVariant(variant.rawName) }
                                .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = { onToggleVariant(variant.rawName) },
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = variant.rawName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${variant.transactionCount} transaction${if (variant.transactionCount != 1) "s" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Skip")
                }
                Button(
                    onClick = onConfirm,
                    enabled = selectedCount > 0,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = if (selectedCount > 0) "Apply to $selectedCount variant${if (selectedCount != 1) "s" else ""}" else "Apply",
                    )
                }
            }
        }
    }
}
