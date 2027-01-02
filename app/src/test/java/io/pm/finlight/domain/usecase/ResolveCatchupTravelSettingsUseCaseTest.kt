package io.pm.finlight.domain.usecase

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import io.pm.finlight.data.db.entity.Trip
import io.pm.finlight.data.repository.ITripRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

class ResolveCatchupTravelSettingsUseCaseTest {
    private lateinit var tripRepository: ITripRepository
    private lateinit var useCase: ResolveCatchupTravelSettingsUseCase

    private val start = 1_000L
    private val end = 2_000L

    @Before
    fun setup() {
        tripRepository = mockk()
        coEvery { tripRepository.findInternationalTripCovering(any()) } returns null
        useCase = ResolveCatchupTravelSettingsUseCase(tripRepository)
    }

    private fun settings(
        isEnabled: Boolean = true,
        tripType: TripType = TripType.DOMESTIC,
    ) = TravelModeSettings(
        isEnabled = isEnabled,
        tripName = "Active",
        tripType = tripType,
        startDate = start,
        endDate = end,
        currencyCode = null,
        conversionRate = null,
    )

    private val storedTrip =
        Trip(
            id = 7,
            name = "Abroad",
            startDate = 500L,
            endDate = 5_000L,
            tagId = 3,
            tripType = TripType.INTERNATIONAL,
            currencyCode = "USD",
            conversionRate = 80f,
        )

    private val storedTripSettings =
        TravelModeSettings(
            isEnabled = true,
            tripName = "Abroad",
            tripType = TripType.INTERNATIONAL,
            startDate = 500L,
            endDate = 5_000L,
            currencyCode = "USD",
            conversionRate = 80f,
        )

    private fun stubStoredTrip() {
        coEvery { tripRepository.findInternationalTripCovering(any()) } returns storedTrip
    }

    @Test
    fun `active enabled settings covering the date are returned without querying trips`() =
        runTest {
            val active = settings()
            for (atMillis in listOf(start, 1_500L, end)) {
                assertSame(active, useCase(active, atMillis))
            }
            coVerify(exactly = 0) { tripRepository.findInternationalTripCovering(any()) }
        }

    @Test
    fun `null active settings map the stored international trip covering the date`() =
        runTest {
            stubStoredTrip()

            assertEquals(storedTripSettings, useCase(null, 1_500L))
            coVerify { tripRepository.findInternationalTripCovering(1_500L) }
        }

    @Test
    fun `null active settings with no stored trip return null`() =
        runTest {
            assertNull(useCase(null, 1_500L))
        }

    @Test
    fun `disabled active settings covering the date fall back to the stored trip`() =
        runTest {
            stubStoredTrip()

            assertEquals(storedTripSettings, useCase(settings(isEnabled = false), 1_500L))
        }

    @Test
    fun `active settings not covering the date are returned unchanged when no stored trip matches`() =
        runTest {
            val active = settings()

            assertSame(active, useCase(active, start - 1))
            assertSame(active, useCase(active, end + 1))
        }

    @Test
    fun `active settings not covering the date yield to the stored trip covering it`() =
        runTest {
            stubStoredTrip()
            val active = settings()

            assertEquals(storedTripSettings, useCase(active, start - 1))
            assertEquals(storedTripSettings, useCase(active, end + 1))
        }

    private fun international(isEnabled: Boolean = true) = settings(isEnabled = isEnabled, tripType = TripType.INTERNATIONAL)

    @Test
    fun `findInternationalCovering returns active international settings covering the date inclusively without querying trips`() =
        runTest {
            val active = international()
            for (atMillis in listOf(start, 1_500L, end)) {
                assertSame(active, useCase.findInternationalCovering(active, atMillis))
            }
            coVerify(exactly = 0) { tripRepository.findInternationalTripCovering(any()) }
        }

    @Test
    fun `findInternationalCovering yields to the stored trip when active international settings miss the date`() =
        runTest {
            stubStoredTrip()
            val active = international()

            assertEquals(storedTripSettings, useCase.findInternationalCovering(active, start - 1))
            assertEquals(storedTripSettings, useCase.findInternationalCovering(active, end + 1))
            coVerify { tripRepository.findInternationalTripCovering(start - 1) }
            coVerify { tripRepository.findInternationalTripCovering(end + 1) }
        }

    @Test
    fun `findInternationalCovering never returns active settings that miss the date when no stored trip matches`() =
        runTest {
            val active = international()

            assertNull(useCase.findInternationalCovering(active, start - 1))
            assertNull(useCase.findInternationalCovering(active, end + 1))
        }

    @Test
    fun `findInternationalCovering skips a domestic or disabled active trip covering the date`() =
        runTest {
            stubStoredTrip()

            assertEquals(storedTripSettings, useCase.findInternationalCovering(settings(), 1_500L))
            assertEquals(storedTripSettings, useCase.findInternationalCovering(international(isEnabled = false), 1_500L))
            coVerify(exactly = 2) { tripRepository.findInternationalTripCovering(1_500L) }
        }

    @Test
    fun `findInternationalCovering maps the stored trip when there are no active settings`() =
        runTest {
            stubStoredTrip()

            assertEquals(storedTripSettings, useCase.findInternationalCovering(null, 1_500L))
        }

    @Test
    fun `findInternationalCovering returns null with no active settings and no stored trip`() =
        runTest {
            assertNull(useCase.findInternationalCovering(null, 1_500L))
            assertNull(useCase.findInternationalCovering(settings(), 1_500L))
        }
}
