package io.pm.finlight.domain.usecase

import io.pm.finlight.TravelModeSettings
import io.pm.finlight.data.repository.ITripRepository

/**
 * Picks the travel settings that apply to an SMS dated [atMillis] during catch-up:
 * the active settings when they cover that date, otherwise the stored INTERNATIONAL trip
 * covering it (trips completed or expired keep their Trip row), otherwise [activeSettings] unchanged.
 */
class ResolveCatchupTravelSettingsUseCase(
    private val tripRepository: ITripRepository,
) {
    suspend operator fun invoke(
        activeSettings: TravelModeSettings?,
        atMillis: Long,
    ): TravelModeSettings? {
        if (activeSettings != null &&
            activeSettings.isEnabled &&
            atMillis in activeSettings.startDate..activeSettings.endDate
        ) {
            return activeSettings
        }
        val trip = tripRepository.findInternationalTripCovering(atMillis) ?: return activeSettings
        return TravelModeSettings(
            isEnabled = true,
            tripName = trip.name,
            tripType = trip.tripType,
            startDate = trip.startDate,
            endDate = trip.endDate,
            currencyCode = trip.currencyCode,
            conversionRate = trip.conversionRate,
        )
    }
}
