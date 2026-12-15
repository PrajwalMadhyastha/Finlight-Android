package io.pm.finlight

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.ui.screens.transactiondetail.CANONICAL_NUDGE_TOP_GAP
import io.pm.finlight.ui.screens.transactiondetail.CanonicalNudgeSheet
import io.pm.finlight.ui.screens.transactiondetail.CanonicalNudgeSheetContent
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import io.pm.finlight.ui.theme.PopupSurfaceDark
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CanonicalNudgeSheetLayoutTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun enableEdgeToEdgeForRealInsets() {
        composeTestRule.runOnUiThread {
            composeTestRule.activity.enableEdgeToEdge()
        }
    }

    private fun variants(n: Int): CanonicalNudgeSheetState =
        CanonicalNudgeSheetState(
            canonicalName = "SWIGGY",
            variants = (1..n).map { CanonicalVariant("SWIGGY VARIANT $it", it, listOf(it)) },
        )

    private fun renderContent(
        n: Int,
        fontScale: Float,
        maxHeight: Dp,
        topReservedHeight: Dp = 0.dp,
    ) {
        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale)) {
                PersonalFinanceAppTheme {
                    Column(modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight)) {
                        CanonicalNudgeSheetContent(
                            state = variants(n),
                            onToggleVariant = {},
                            onConfirm = {},
                            onDismiss = {},
                            topReservedHeight = topReservedHeight,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun realSheet_manyVariants_actionsVisibleAndTopBelowInset() {
        var topInsetDp = 0.dp
        var navBottomDp = 0.dp

        composeTestRule.setContent {
            topInsetDp = WindowInsets.safeDrawing.only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding()
            navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            PersonalFinanceAppTheme {
                CanonicalNudgeSheet(
                    state = variants(12),
                    onToggleVariant = {},
                    onConfirm = {},
                    onDismiss = {},
                    containerColor = PopupSurfaceDark,
                )
            }
        }

        composeTestRule.onNodeWithText("Apply to 12 variants").assertIsDisplayed()
        composeTestRule.onNodeWithText("Skip").assertIsDisplayed()

        // The bounds below are relative to the device's real insets. Headless CI emulators run without
        // System UI and report 0dp insets, so the inset values themselves are not asserted.
        val titleBounds = composeTestRule.onNodeWithText("Similar merchants found").getUnclippedBoundsInRoot()
        val expectedMinTop = topInsetDp + CANONICAL_NUDGE_TOP_GAP + 48.dp
        assertTrue(
            "Expected title top (${titleBounds.top}) >= $expectedMinTop",
            titleBounds.top >= expectedMinTop,
        )
        assertTrue(
            "Expected title top (${titleBounds.top}) < ${expectedMinTop + 24.dp}",
            titleBounds.top < expectedMinTop + 24.dp,
        )

        val popupRootBounds =
            composeTestRule
                .onNode(isRoot() and hasAnyDescendant(hasText("Apply to 12 variants")))
                .getUnclippedBoundsInRoot()
        val applyBounds = composeTestRule.onNodeWithText("Apply to 12 variants").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Apply bottom (${applyBounds.bottom}) <= popupHeight (${popupRootBounds.height}) - navBottom ($navBottomDp)",
            applyBounds.bottom <= popupRootBounds.height - navBottomDp,
        )

        composeTestRule.onNode(hasScrollAction()).performScrollToNode(hasText("SWIGGY VARIANT 12"))
        composeTestRule.onNodeWithText("SWIGGY VARIANT 12").assertIsDisplayed()
    }

    @Test
    fun content_fontScale1_fits() {
        renderContent(n = 4, fontScale = 1.0f, maxHeight = 560.dp)
        composeTestRule.onNodeWithText("Apply to 4 variants").assertIsDisplayed()
    }

    @Test
    fun content_fontScale2_keepsActionsVisible() {
        renderContent(n = 4, fontScale = 2.0f, maxHeight = 560.dp)
        composeTestRule.onNodeWithText("Apply to 4 variants").assertIsDisplayed()
    }

    @Test
    fun content_portraitEnvelope_fontScale2_showsFirstVariant() {
        renderContent(
            n = 6,
            fontScale = 2.0f,
            maxHeight = 552.dp,
            topReservedHeight = 24.dp + CANONICAL_NUDGE_TOP_GAP,
        )
        composeTestRule.onNodeWithText("Apply to 6 variants").assertIsDisplayed()
        composeTestRule.onNodeWithText("SWIGGY VARIANT 1").assertIsDisplayed()
    }
}
