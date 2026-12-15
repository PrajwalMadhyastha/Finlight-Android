package io.pm.finlight.ui.screens.transactiondetail

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.pm.finlight.ui.theme.PopupSurfaceDark
import io.pm.finlight.ui.theme.PopupSurfaceLight
import org.junit.Assert.assertEquals
import org.junit.Test

class CanonicalNudgeSheetHelpersTest {
    @Test
    fun canonicalNudgeMaxContentHeight_subtractsReservedHeight() {
        assertEquals(708.dp, canonicalNudgeMaxContentHeight(780.dp, 72.dp))
    }

    @Test
    fun canonicalNudgeMaxContentHeight_coercesToZero() {
        assertEquals(0.dp, canonicalNudgeMaxContentHeight(40.dp, 72.dp))
    }

    @Test
    fun canonicalNudgeMaxContentHeight_unboundedStaysUnbounded() {
        assertEquals(Dp.Infinity, canonicalNudgeMaxContentHeight(Dp.Infinity, 72.dp))
    }

    @Test
    fun canonicalNudgeContainerColor_isFullyOpaque() {
        listOf(PopupSurfaceDark, PopupSurfaceLight).forEach { base ->
            val opaque = canonicalNudgeContainerColor(base)
            assertEquals(1f, opaque.alpha, 0.0001f)
            assertEquals(base.red, opaque.red, 0.0001f)
            assertEquals(base.green, opaque.green, 0.0001f)
            assertEquals(base.blue, opaque.blue, 0.0001f)
        }
    }

    @Test
    fun canonicalNudgeTopReservedHeight_reservesGapOnlyWhenWindowTallEnough() {
        val topInset = 24.dp
        assertEquals(
            topInset + CANONICAL_NUDGE_TOP_GAP,
            canonicalNudgeTopReservedHeight(topInset = topInset, windowHeight = CANONICAL_NUDGE_ADAPTIVE_GAP_MIN_HEIGHT),
        )
        assertEquals(
            topInset + CANONICAL_NUDGE_TOP_GAP,
            canonicalNudgeTopReservedHeight(topInset = topInset, windowHeight = 640.dp),
        )
        assertEquals(
            topInset,
            canonicalNudgeTopReservedHeight(topInset = topInset, windowHeight = 479.dp),
        )
        assertEquals(
            topInset,
            canonicalNudgeTopReservedHeight(topInset = topInset, windowHeight = 250.dp),
        )
    }
}
