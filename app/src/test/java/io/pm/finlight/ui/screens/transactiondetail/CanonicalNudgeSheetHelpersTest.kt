package io.pm.finlight.ui.screens.transactiondetail

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class CanonicalNudgeSheetHelpersTest {
    @Test
    fun canonicalNudgeMaxContentHeight_subtractsReservedHeight() {
        val reserved = 24.dp + CANONICAL_NUDGE_TOP_GAP
        assertEquals(708.dp, canonicalNudgeMaxContentHeight(780.dp, reserved))
    }

    @Test
    fun canonicalNudgeMaxContentHeight_coercesToZero() {
        assertEquals(0.dp, canonicalNudgeMaxContentHeight(40.dp, 24.dp + CANONICAL_NUDGE_TOP_GAP))
    }

    /**
     * Verifies only the subtraction arithmetic when available height is [Dp.Infinity].
     * [CanonicalNudgeSheetContent] itself rejects unbounded parents via `check(constraints.hasBoundedHeight)`.
     */
    @Test
    fun canonicalNudgeMaxContentHeight_infiniteAvailableArithmeticRemainsInfinity() {
        assertEquals(Dp.Infinity, canonicalNudgeMaxContentHeight(Dp.Infinity, 24.dp + CANONICAL_NUDGE_TOP_GAP))
    }
}
