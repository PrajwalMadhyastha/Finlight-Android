package io.pm.finlight.ui.screens

import android.Manifest
import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.content.FileProvider
import androidx.navigation.NavController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.canhub.cropper.CropImageContract
import com.canhub.cropper.CropImageContractOptions
import com.canhub.cropper.CropImageView
import io.mockk.MockKVerificationScope
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.spyk
import io.mockk.unmockkStatic
import io.mockk.verify
import io.pm.finlight.Category
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionType
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.TripType
import io.pm.finlight.data.db.dao.TripWithStats
import io.pm.finlight.data.model.ManualTransactionData
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.MerchantComposerSheetHost
import io.pm.finlight.ui.auth.RelockTestHarness
import io.pm.finlight.ui.auth.runOnUiAndWait
import io.pm.finlight.ui.auth.withBiometricStatus
import io.pm.finlight.ui.common.ComposerSheetSaver
import io.pm.finlight.ui.createTestTransactionViewModel
import io.pm.finlight.ui.currencyViewModelStub
import io.pm.finlight.ui.privacyTestDetails
import io.pm.finlight.ui.privacyTestTransaction
import io.pm.finlight.ui.profileViewModelStub
import io.pm.finlight.ui.screens.addtransaction.ComposerSheet
import io.pm.finlight.ui.screens.sms.ApproveTransactionScreen
import io.pm.finlight.ui.stubApproveTransactionFlows
import io.pm.finlight.ui.stubTransactionScreenFlows
import io.pm.finlight.ui.viewmodel.GoalViewModel
import io.pm.finlight.utils.FormatUtils
import io.pm.finlight.utils.withDefaultTimeZone
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Issue #525: each screen keeps its in-progress state across a genuine App Lock relock, and still clears its
 * ViewModel state when the user really leaves it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class RelockStateRetentionTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val harness = RelockTestHarness(composeTestRule)
    private var onRoute by mutableStateOf(true)
    private val navController = mockk<NavController>(relaxed = true) { every { currentBackStackEntry } returns null }

    /** The merchant sheet selection of the latest composition of [SavedMerchantComposerSheet]. */
    private lateinit var merchantSheet: MutableState<ComposerSheet?>

    @After
    fun tearDown() {
        ServiceLocator.reset()
    }

    private fun relockTest(block: () -> Unit) = withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS, block)

    /** Hosts [content] as the route, removable with [exitRoute]. */
    private fun setRouteContent(content: @Composable () -> Unit) = harness.setContent { if (onRoute) content() }

    private fun exitRoute() = composeTestRule.runOnUiAndWait { onRoute = false }

    private fun relockAndUnlock() {
        harness.relock()
        composeTestRule.onNodeWithText("Unlock App").assertExists()
        harness.unlock()
    }

    /** Relocks and unlocks without [clear] running, then leaves the route and asserts [clear] ran exactly once. */
    private fun assertClearSkippedOnRelockAndRunOnExit(clear: MockKVerificationScope.() -> Unit) {
        relockAndUnlock()
        verify(exactly = 0, verifyBlock = clear)
        exitRoute()
        verify(exactly = 1, verifyBlock = clear)
    }

    private fun assertMerchantQuery(expected: String) {
        val node = composeTestRule.onNodeWithTag(MERCHANT_FIELD).fetchSemanticsNode()
        assertEquals(expected, node.config.getOrNull(SemanticsProperties.EditableText)?.text)
    }

    private fun typeIntoMerchantField(text: String) {
        composeTestRule.onNodeWithTag(MERCHANT_FIELD).performTextInput(text)
        composeTestRule.waitForIdle()
    }

    private fun merchantSearchViewModel(): TransactionViewModel =
        mockk(relaxed = true) { every { merchantPredictions } returns MutableStateFlow(emptyList()) }

    /** The real Add Transaction merchant sheet, with the selection saved exactly as AddTransactionScreen saves it. */
    @Composable
    private fun SavedMerchantComposerSheet(vm: TransactionViewModel) {
        val sheet = rememberSaveable(stateSaver = ComposerSheetSaver) { mutableStateOf<ComposerSheet?>(ComposerSheet.Merchant) }
        SideEffect { merchantSheet = sheet }
        MerchantComposerSheetHost(
            viewModel = vm,
            activeSheet = sheet.value,
            onDismissSheet = { sheet.value = null },
            merchantDescription = "Init",
        )
    }

    @Test
    fun approveTransaction_keepsSelectedCategoryAndTagsAcrossRelock_andClearsTagsOnExit() =
        relockTest {
            val vm = mockk<TransactionViewModel>(relaxed = true)
            stubApproveTransactionFlows(vm, listOf(FOOD, TRAVEL))
            setRouteContent {
                ApproveTransactionScreen(
                    navController = navController,
                    transactionViewModel = vm,
                    settingsViewModel = mockk(relaxed = true),
                    potentialTxn = approvalCandidate(learnedCategoryId = FOOD.id),
                )
            }
            composeTestRule.onNodeWithText(FOOD.name).performClick()
            composeTestRule.onNodeWithText(TRAVEL.name).performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText(TRAVEL.name).assertIsDisplayed()

            relockAndUnlock()

            composeTestRule.onNodeWithText(TRAVEL.name).assertIsDisplayed()
            composeTestRule.onNodeWithText(FOOD.name).assertDoesNotExist()
            verify(exactly = 0) { vm.clearSelectedTags() }
            exitRoute()
            verify(exactly = 1) { vm.clearSelectedTags() }
        }

    @Test
    fun transactionList_keepsSelectionModeAcrossRelock_andClearsOnExit() =
        relockTest {
            val vm = mockk<TransactionViewModel>(relaxed = true)
            stubTransactionScreenFlows(vm)
            setRouteContent { TransactionListScreen(navController = navController, viewModel = vm) }

            assertClearSkippedOnRelockAndRunOnExit { vm.clearSelectionMode() }
        }

    @Test
    @Config(qualifiers = "en-rUS-w420dp-h2400dp")
    fun currencyTravel_keepsUnsavedTripEditsAcrossRelock_andClearsTripOnExit() =
        withDefaultTimeZone(TRIP_ZONE, FormatUtils.getFormatter("dd MMM, yyyy", Locale.US)) {
            relockTest {
                val tripToEdit = MutableStateFlow<TripWithStats?>(GOA_TRIP)
                val vm = currencyViewModelStub(tripToEdit = tripToEdit)
                setRouteContent { CurrencyTravelScreen(navController = navController, tripId = GOA_TRIP.tripId, viewModel = vm) }
                composeTestRule.onNodeWithTag("trip_name_input").performTextReplacement("Bali Trip")
                composeTestRule.onNodeWithTag("conversion_rate_input").performTextReplacement("55.5")
                composeTestRule.onNodeWithTag("foreign_currency_button").performClick()
                composeTestRule.onNodeWithText("Australia (AUD)").performClick()
                composeTestRule.onNodeWithTag("start_date_button").performClick()
                composeTestRule.onNode(hasText("November 12, 2026", substring = true) and hasClickAction()).performClick()
                composeTestRule.onNodeWithText("OK").performClick()
                composeTestRule.waitForIdle()

                relockAndUnlock()
                // The remount's loadTripForEditing re-emits an equal trip, which must not re-seed the fields.
                composeTestRule.runOnUiAndWait { tripToEdit.value = GOA_TRIP.copy() }

                composeTestRule.onNodeWithText("Bali Trip").assertIsDisplayed()
                composeTestRule.onNodeWithText("55.5").assertIsDisplayed()
                composeTestRule.onNodeWithText("AUD").assertIsDisplayed()
                composeTestRule.onNodeWithText("12 Nov, 2026").assertIsDisplayed()
                verify(exactly = 0) { vm.clearTripToEdit() }

                // As before the fix, a changed trip re-seeds the fields.
                composeTestRule.runOnUiAndWait { tripToEdit.value = GOA_TRIP.copy(tripName = "Goa 2") }
                composeTestRule.onNodeWithText("Goa 2").assertIsDisplayed()
                exitRoute()
                verify(exactly = 1) { vm.clearTripToEdit() }
            }
        }

    @Test
    fun addTransactionMerchantSheet_keepsSheetAndQueryAcrossRelock_andClearsOnDismiss() =
        relockTest {
            val vm = merchantSearchViewModel()
            setRouteContent { SavedMerchantComposerSheet(vm) }
            typeIntoMerchantField("Swig")

            relockAndUnlock()

            assertMerchantQuery("InitSwig")
            verify(exactly = 0) { vm.clearMerchantSearch() }
            verify(exactly = 2) { vm.onMerchantSearchQueryChanged("InitSwig") }
            composeTestRule.runOnUiAndWait { merchantSheet.value = null }
            verify(exactly = 1) { vm.clearMerchantSearch() }
            composeTestRule.runOnUiAndWait { merchantSheet.value = ComposerSheet.Merchant }
            assertMerchantQuery("Init")
        }

    @Test
    fun addTransactionMerchantSheet_routeFrozenMidPopClearsSearchAtRelock() =
        relockTest {
            val vm = merchantSearchViewModel()
            harness.setNavHostContent { SavedMerchantComposerSheet(vm) }
            typeIntoMerchantField("Swig")

            harness.popFrozenThenRelock(
                whileLeaving = {
                    composeTestRule.onNodeWithTag(MERCHANT_FIELD).assertExists()
                    verify(exactly = 0) { vm.clearMerchantSearch() }
                },
                afterRelock = { verify(exactly = 1) { vm.clearMerchantSearch() } },
            )

            composeTestRule.onNodeWithText("Screen A").assertIsDisplayed()
            verify(exactly = 1) { vm.clearMerchantSearch() }
        }

    @Test
    fun addTransactionMerchantSheet_visibleRouteKeepsQueryAcrossRelock_andClearsOnPop() =
        relockTest {
            val vm = merchantSearchViewModel()
            harness.setNavHostContent { SavedMerchantComposerSheet(vm) }
            typeIntoMerchantField("Swig")

            relockAndUnlock()

            assertMerchantQuery("InitSwig")
            verify(exactly = 0) { vm.clearMerchantSearch() }
            composeTestRule.runOnUiAndWait { harness.navController.popBackStack() }
            verify(exactly = 1) { vm.clearMerchantSearch() }
        }

    @Test
    fun addTransactionMerchantSheet_pendingNudgeDoesNotReplaceRestoredMerchantSheet() =
        relockTest {
            val nudge = MutableStateFlow<ManualTransactionData?>(null)
            val vm = spyk(createTestTransactionViewModel(emptyList())).also { every { it.showCategoryNudge } returns nudge }
            val goalVm = mockk<GoalViewModel>(relaxed = true) { every { activeGoals } returns MutableStateFlow(emptyList()) }
            setRouteContent { AddTransactionScreen(navController = navController, viewModel = vm, goalViewModel = goalVm) }
            composeTestRule.onNodeWithContentDescription("Search Predictions").performClick()
            composeTestRule.waitForIdle()

            composeTestRule.runOnUiAndWait { nudge.value = PENDING_NUDGE }
            assertMerchantSheetShownInsteadOfCategorySheet()
            relockAndUnlock()
            assertMerchantSheetShownInsteadOfCategorySheet()
        }

    private fun assertMerchantSheetShownInsteadOfCategorySheet() {
        composeTestRule.onNodeWithText("Merchant / Description").assertIsDisplayed()
        composeTestRule.onNodeWithText("Select Category").assertDoesNotExist()
    }

    private fun setTransactionDetailContent(stubs: TransactionViewModel.() -> Unit = {}): TransactionViewModel {
        val vm = mockk<TransactionViewModel>(relaxed = true).apply(stubs)
        stubTransactionScreenFlows(vm, details = privacyTestDetails(privacyTestTransaction(description = "Dinner")))
        ServiceLocator.setSettingsViewModel(harness.settingsViewModel)
        setRouteContent {
            TransactionDetailScreen(
                navController = navController,
                transactionId = 1,
                viewModel = vm,
                accountViewModel = mockk(relaxed = true),
            )
        }
        return vm
    }

    private fun openDetailMerchantSheet() {
        composeTestRule.onNodeWithText("Dinner").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun transactionDetail_keepsTagsAndSmsAcrossRelock_andClearsOnExit() =
        relockTest {
            val ownerKeys = mutableListOf<Any>()
            val vm = setTransactionDetailContent { every { loadTransactionForDetailScreen(1, capture(ownerKeys)) } just runs }

            assertClearSkippedOnRelockAndRunOnExit { vm.clearDetailScreenState(any()) }
            // The exit clears with the key of the composition restored after unlock, never a stale pre-lock one.
            verify(exactly = 1) { vm.clearDetailScreenState(ownerKeys.last()) }
        }

    @Test
    fun transactionDetailMerchantSheet_keepsSheetAndQueryAcrossRelock_andClearsOnDismiss() =
        relockTest {
            val vm = setTransactionDetailContent()
            openDetailMerchantSheet()
            typeIntoMerchantField("Swig")

            relockAndUnlock()

            assertMerchantQuery("DinnerSwig")
            verify(exactly = 0) { vm.clearMerchantSearch() }
            composeTestRule.onNodeWithText("Cancel").performClick()
            composeTestRule.waitForIdle()
            verify(exactly = 1) { vm.clearMerchantSearch() }
            openDetailMerchantSheet()
            assertMerchantQuery("Dinner")
        }

    private fun requestCodeOf(contract: Class<out ActivityResultContract<*, *>>): Int = harness.launches.last { contract.isInstance(it.second) }.first

    private fun dispatchResult(
        contract: Class<out ActivityResultContract<*, *>>,
        result: Any,
    ) = composeTestRule.runOnUiAndWait { harness.registry.dispatchResult(requestCodeOf(contract), result) }

    private fun cropResult(uri: Uri): CropImageView.CropResult =
        mockk(relaxed = true) {
            every { isSuccessful } returns true
            every { uriContent } returns uri
        }

    /** Hosts EditProfileScreen and picks [source] ("Gallery" or "Camera") from the avatar dialog. */
    private fun setEditProfileContentAndChoose(source: String) =
        profileViewModelStub().also { vm ->
            setRouteContent { EditProfileScreen(navController = navController, viewModel = vm) }
            composeTestRule.onNodeWithContentDescription("User Profile Picture").performClick()
            composeTestRule.onNodeWithText(source).performClick()
            composeTestRule.waitForIdle()
        }

    private fun assertEditProfileKeepsCroppedPhoto(cropWhileLocked: Boolean) =
        relockTest {
            val vm = setEditProfileContentAndChoose("Gallery")
            dispatchResult(ActivityResultContracts.GetContent::class.java, PICKED_URI)
            if (!cropWhileLocked) dispatchResult(CropImageContract::class.java, cropResult(CROPPED_URI))

            harness.relock()
            if (cropWhileLocked) dispatchResult(CropImageContract::class.java, cropResult(CROPPED_URI))
            harness.unlock()

            composeTestRule.onNodeWithText("Save").performClick()
            verify { vm.saveProfilePictureUri(CROPPED_URI) }
        }

    @Test
    fun editProfile_keepsCroppedPhotoAcrossRelock() = assertEditProfileKeepsCroppedPhoto(cropWhileLocked = false)

    @Test
    fun editProfile_appliesCropResultDeliveredWhileLocked() = assertEditProfileKeepsCroppedPhoto(cropWhileLocked = true)

    @Test
    fun editProfile_keepsCameraPhotoUriForCropAfterRelock() =
        relockTest {
            shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA)
            // FileProvider caches its path roots statically; stub it so no Robolectric sandbox path leaks into later tests.
            mockkStatic(FileProvider::class)
            try {
                every { FileProvider.getUriForFile(any(), any(), any<File>()) } returns CAMERA_URI
                setEditProfileContentAndChoose("Camera")
                assertEquals(CAMERA_URI, harness.launchInputs.getValue(requestCodeOf(ActivityResultContracts.TakePicture::class.java)))

                harness.relock()
                dispatchResult(ActivityResultContracts.TakePicture::class.java, true)
                harness.unlock()

                val cropInput = harness.launchInputs.getValue(requestCodeOf(CropImageContract::class.java)) as CropImageContractOptions
                assertEquals(CAMERA_URI, cropInput.uri)
            } finally {
                unmockkStatic(FileProvider::class)
            }
        }

    private companion object {
        const val MERCHANT_FIELD = "description_text_field"
        val FOOD = Category(id = 1, name = "Food & Dining", iconKey = "food", colorKey = "orange")
        val TRAVEL = Category(id = 2, name = "Travel", iconKey = "travel", colorKey = "blue")
        val PICKED_URI: Uri = Uri.parse("content://media/external/images/1")
        val CROPPED_URI: Uri = Uri.parse("content://io.pm.finlight/cropped/1.jpg")
        val CAMERA_URI: Uri = Uri.parse("content://io.pm.finlight.provider/camera/1.jpg")
        val PENDING_NUDGE =
            ManualTransactionData(
                description = "Coffee",
                amountStr = "120",
                accountId = 1,
                notes = null,
                date = 0L,
                transactionType = TransactionType.EXPENSE,
                imageUris = emptyList(),
                tags = emptySet(),
            )

        private const val TRIP_ZONE = "America/New_York"

        private fun localMidnight(day: Int): Long = LocalDate.of(2026, 11, day).atStartOfDay(ZoneId.of(TRIP_ZONE)).toInstant().toEpochMilli()

        val GOA_TRIP =
            TripWithStats(
                tripId = 7,
                tripName = "Goa Trip",
                startDate = localMidnight(10),
                endDate = localMidnight(20),
                totalSpend = 0.0,
                transactionCount = 0,
                tagId = 3,
                tripType = TripType.INTERNATIONAL,
                currencyCode = "USD",
                conversionRate = 83.0f,
            )

        fun approvalCandidate(learnedCategoryId: Int?) =
            PotentialTransaction(
                sourceSmsId = 888L,
                smsSender = "AD-SWIGGY",
                amount = 450.0,
                transactionType = "expense",
                merchantName = "Swiggy Delivery",
                originalMessage = "Spent Rs.450 at Swiggy",
                categoryId = learnedCategoryId,
            )
    }
}
