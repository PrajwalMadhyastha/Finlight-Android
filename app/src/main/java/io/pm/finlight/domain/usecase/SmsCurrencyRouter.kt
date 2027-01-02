package io.pm.finlight.domain.usecase

import io.pm.finlight.PotentialTransaction
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType

/** Outcome of travel-mode currency routing for one parsed SMS. */
sealed interface SmsCurrencyRoute {
    /** Save unconverted (isForeign = false). */
    data object Home : SmsCurrencyRoute

    /** Save converted with the trip's currency and rate (isForeign = true). */
    data object Foreign : SmsCurrencyRoute

    /** Currency could not be matched during an international trip: never auto-save. */
    data object Unresolved : SmsCurrencyRoute
}

/** Outcome of an automatic SMS import save after travel currency routing. */
sealed interface SmsAutoSaveOutcome {
    data object Saved : SmsAutoSaveOutcome

    /** International trip covers the SMS date but its currency is not the trip's or home currency. Nothing saved. */
    data object SkippedUnresolved : SmsAutoSaveOutcome

    /** Invalid amount, duplicate/deleted hash, insert conflict or error. Nothing saved. */
    data object NotSaved : SmsAutoSaveOutcome
}

/**
 * Shared travel-mode currency routing rules for SMS workers and inbox scans/imports.
 */
object SmsCurrencyRouter {
    /**
     * Returns [travelSettings]'s conversion rate when positive and finite, otherwise `1.0`.
     */
    fun effectiveConversionRate(travelSettings: TravelModeSettings): Double {
        val rawRate = travelSettings.conversionRate?.toDouble()
        return if (rawRate != null && rawRate > 0.0 && !rawRate.isNaN() && !rawRate.isInfinite()) {
            rawRate
        } else {
            1.0
        }
    }

    /**
     * @param atMillis the instant the trip window is checked against
     *   (SmsCatchupWorker: potentialTxn.date; SmsProcessorWorker: the run time, unchanged).
     *   SmsCatchupWorker supplies per-SMS [travelSettings] from ResolveCatchupTravelSettingsUseCase.
     */
    fun route(
        potentialTxn: PotentialTransaction,
        travelSettings: TravelModeSettings?,
        homeCurrency: String,
        atMillis: Long,
    ): SmsCurrencyRoute {
        if (travelSettings == null ||
            !travelSettings.isEnabled ||
            atMillis !in travelSettings.startDate..travelSettings.endDate ||
            travelSettings.tripType != TripType.INTERNATIONAL
        ) {
            return SmsCurrencyRoute.Home
        }
        val detected = potentialTxn.detectedCurrencyCode ?: return SmsCurrencyRoute.Unresolved
        return when (detected) {
            travelSettings.currencyCode -> SmsCurrencyRoute.Foreign
            homeCurrency -> SmsCurrencyRoute.Home
            else -> SmsCurrencyRoute.Unresolved
        }
    }
}
