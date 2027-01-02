package io.pm.finlight.domain.usecase

import io.pm.finlight.PotentialTransaction
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import org.junit.Assert.assertEquals
import org.junit.Test

class SmsCurrencyRouterTest {
    private val tripStart = 1_000L
    private val tripEnd = 5_000L
    private val insideTrip = 3_000L

    private fun internationalTrip(
        isEnabled: Boolean = true,
        tripType: TripType = TripType.INTERNATIONAL,
        currencyCode: String? = "USD",
    ): TravelModeSettings =
        TravelModeSettings(
            isEnabled = isEnabled,
            tripName = "Abroad",
            tripType = tripType,
            startDate = tripStart,
            endDate = tripEnd,
            currencyCode = currencyCode,
            conversionRate = 80f,
        )

    private fun txnWithCurrency(detectedCurrencyCode: String?): PotentialTransaction =
        PotentialTransaction(
            sourceSmsId = 1L,
            smsSender = "BANK",
            amount = 50.0,
            transactionType = "expense",
            merchantName = "Cafe",
            originalMessage = "Spent 50 at Cafe",
            sourceSmsHash = "hash",
            detectedCurrencyCode = detectedCurrencyCode,
            date = insideTrip,
        )

    @Test
    fun `null travel settings routes to Home`() {
        assertEquals(
            SmsCurrencyRoute.Home,
            SmsCurrencyRouter.route(txnWithCurrency("USD"), null, "INR", insideTrip),
        )
    }

    @Test
    fun `disabled travel settings routes to Home`() {
        assertEquals(
            SmsCurrencyRoute.Home,
            SmsCurrencyRouter.route(txnWithCurrency("USD"), internationalTrip(isEnabled = false), "INR", insideTrip),
        )
    }

    @Test
    fun `instant before startDate routes to Home`() {
        assertEquals(
            SmsCurrencyRoute.Home,
            SmsCurrencyRouter.route(txnWithCurrency(null), internationalTrip(), "INR", tripStart - 1L),
        )
    }

    @Test
    fun `instant after endDate routes to Home`() {
        assertEquals(
            SmsCurrencyRoute.Home,
            SmsCurrencyRouter.route(txnWithCurrency("USD"), internationalTrip(), "INR", tripEnd + 1L),
        )
    }

    @Test
    fun `window bounds startDate and endDate are inclusive`() {
        val trip = internationalTrip()
        assertEquals(
            SmsCurrencyRoute.Foreign,
            SmsCurrencyRouter.route(txnWithCurrency("USD"), trip, "INR", tripStart),
        )
        assertEquals(
            SmsCurrencyRoute.Unresolved,
            SmsCurrencyRouter.route(txnWithCurrency(null), trip, "INR", tripEnd),
        )
    }

    @Test
    fun `domestic trip routes to Home`() {
        assertEquals(
            SmsCurrencyRoute.Home,
            SmsCurrencyRouter.route(txnWithCurrency(null), internationalTrip(tripType = TripType.DOMESTIC), "INR", insideTrip),
        )
    }

    @Test
    fun `null detected currency during international trip routes to Unresolved`() {
        assertEquals(
            SmsCurrencyRoute.Unresolved,
            SmsCurrencyRouter.route(txnWithCurrency(null), internationalTrip(), "INR", insideTrip),
        )
    }

    @Test
    fun `detected travel currency routes to Foreign`() {
        assertEquals(
            SmsCurrencyRoute.Foreign,
            SmsCurrencyRouter.route(txnWithCurrency("USD"), internationalTrip(), "INR", insideTrip),
        )
    }

    @Test
    fun `detected home currency routes to Home`() {
        assertEquals(
            SmsCurrencyRoute.Home,
            SmsCurrencyRouter.route(txnWithCurrency("INR"), internationalTrip(), "INR", insideTrip),
        )
    }

    @Test
    fun `other detected currency routes to Unresolved`() {
        assertEquals(
            SmsCurrencyRoute.Unresolved,
            SmsCurrencyRouter.route(txnWithCurrency("EUR"), internationalTrip(), "INR", insideTrip),
        )
    }

    @Test
    fun `international trip with null currencyCode and null detected currency routes to Unresolved`() {
        assertEquals(
            SmsCurrencyRoute.Unresolved,
            SmsCurrencyRouter.route(txnWithCurrency(null), internationalTrip(currencyCode = null), "INR", insideTrip),
        )
    }

    @Test
    fun `effectiveConversionRate returns positive finite rate or defaults to 1`() {
        fun rateOf(value: Float?) = SmsCurrencyRouter.effectiveConversionRate(internationalTrip().copy(conversionRate = value))

        assertEquals(80.0, rateOf(80f), 0.0001)
        assertEquals(1.0, rateOf(0f), 0.0001)
        assertEquals(1.0, rateOf(-5f), 0.0001)
        assertEquals(1.0, rateOf(null), 0.0001)
        assertEquals(1.0, rateOf(Float.NaN), 0.0001)
        assertEquals(1.0, rateOf(Float.POSITIVE_INFINITY), 0.0001)
    }
}
