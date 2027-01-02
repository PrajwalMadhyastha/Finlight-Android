package io.pm.finlight.domain.usecase

import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import io.pm.finlight.data.db.entity.Trip
import io.pm.finlight.data.repository.ITripRepository

/**
 * Picks the travel settings that apply to an SMS dated by its timestamp, from the active settings
 * and the stored Trip rows (trips completed or expired keep their Trip row).
 *
 * [invoke] serves catch-up: the active settings when they cover that date, otherwise the stored
 * INTERNATIONAL trip covering it, otherwise the active settings unchanged.
 * [findInternationalCovering] serves user-confirmed foreign SMS approval and never returns
 * settings whose window excludes the SMS date.
 */
class ResolveCatchupTravelSettingsUseCase(
    private val tripRepository: ITripRepository,
) {
    suspend operator fun invoke(
        activeSettings: TravelModeSettings?,
        atMillis: Long,
    ): TravelModeSettings? {
        if (activeSettings != null && activeSettings.isEnabledCovering(atMillis)) {
            return activeSettings
        }
        return tripRepository.findInternationalTripCovering(atMillis)?.toTravelModeSettings() ?: activeSettings
    }

    /**
     * The INTERNATIONAL trip covering [atMillis] for a user-confirmed foreign SMS approval:
     * [activeSettings] when enabled, INTERNATIONAL and covering [atMillis], otherwise the stored
     * INTERNATIONAL trip covering it, otherwise null. Never returns settings whose window excludes [atMillis].
     */
    suspend fun findInternationalCovering(
        activeSettings: TravelModeSettings?,
        atMillis: Long,
    ): TravelModeSettings? {
        if (activeSettings != null &&
            activeSettings.tripType == TripType.INTERNATIONAL &&
            activeSettings.isEnabledCovering(atMillis)
        ) {
            return activeSettings
        }
        return tripRepository.findInternationalTripCovering(atMillis)?.toTravelModeSettings()
    }

    private fun TravelModeSettings.isEnabledCovering(atMillis: Long): Boolean = isEnabled && atMillis in startDate..endDate

    private fun Trip.toTravelModeSettings(): TravelModeSettings =
        TravelModeSettings(
            isEnabled = true,
            tripName = name,
            tripType = tripType,
            startDate = startDate,
            endDate = endDate,
            currencyCode = currencyCode,
            conversionRate = conversionRate,
        )
}
