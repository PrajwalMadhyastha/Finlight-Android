package io.pm.finlight.data.model

import io.pm.finlight.CreditCardMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CreditCardMetricsTest {
    private fun createMetrics(
        creditLimit: Double? = 100_000.0,
        billingCycleDay: Int = 15,
        currentCycleSpend: Double = 25_000.0,
        availableLimit: Double? = 75_000.0,
        utilizationPercentage: Float? = 25.0f,
        cycleStartDate: Long = 1_729_036_800_000L,
        cycleEndDate: Long = 1_731_628_800_000L,
        daysRemainingInCycle: Int = 11,
    ) = CreditCardMetrics(
        creditLimit = creditLimit,
        billingCycleDay = billingCycleDay,
        currentCycleSpend = currentCycleSpend,
        availableLimit = availableLimit,
        utilizationPercentage = utilizationPercentage,
        cycleStartDate = cycleStartDate,
        cycleEndDate = cycleEndDate,
        daysRemainingInCycle = daysRemainingInCycle,
    )

    @Test
    fun `currentCycleUnbilled defaults to currentCycleSpend and excludedAndRepaidAmount is zero`() {
        val metrics = createMetrics(currentCycleSpend = 18_500.0)

        assertEquals(18_500.0, metrics.currentCycleUnbilled, 0.001)
        assertEquals(0.0, metrics.excludedAndRepaidAmount, 0.001)
    }

    @Test
    fun `excludedAndRepaidAmount returns positive difference when unbilled exceeds spend`() {
        val metrics =
            CreditCardMetrics(
                creditLimit = 100_000.0,
                billingCycleDay = 15,
                currentCycleSpend = 15_000.0,
                availableLimit = 72_500.0,
                utilizationPercentage = 27.5f,
                cycleStartDate = 1_729_036_800_000L,
                cycleEndDate = 1_731_628_800_000L,
                daysRemainingInCycle = 11,
                currentCycleUnbilled = 27_500.0,
            )

        assertEquals(27_500.0, metrics.currentCycleUnbilled, 0.001)
        assertEquals(12_500.0, metrics.excludedAndRepaidAmount, 0.001)
    }

    @Test
    fun `excludedAndRepaidAmount clamps negative delta to zero`() {
        val metrics =
            createMetrics(
                currentCycleSpend = 20_000.0,
            ).copy(currentCycleUnbilled = 12_000.0)

        assertEquals(12_000.0, metrics.currentCycleUnbilled, 0.001)
        assertEquals(0.0, metrics.excludedAndRepaidAmount, 0.001)
    }

    @Test
    fun `optional limit properties default to null and copy equality reflects unbilled changes`() {
        val minimal =
            CreditCardMetrics(
                billingCycleDay = 1,
                currentCycleSpend = 5_000.0,
                cycleStartDate = 1_000L,
                cycleEndDate = 2_000L,
                daysRemainingInCycle = 5,
            )

        assertNull(minimal.creditLimit)
        assertNull(minimal.availableLimit)
        assertNull(minimal.utilizationPercentage)
        assertEquals(5_000.0, minimal.currentCycleUnbilled, 0.001)
        assertEquals(0.0, minimal.excludedAndRepaidAmount, 0.001)

        val modified = minimal.copy(currentCycleUnbilled = 8_000.0)
        assertNotEquals(minimal, modified)
        assertEquals(3_000.0, modified.excludedAndRepaidAmount, 0.001)
    }
}
