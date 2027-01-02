// =================================================================================
// FILE: ./app/src/test/java/io/pm/finlight/ui/viewmodel/SmsDebugViewModelTest.kt
// REASON: FIX (Flaky Test) - Resolved a race condition that caused intermittent
// `TurbineTimeoutCancellationException` and `AssertionError` failures when running
// as part of a large test suite. The test now uses `advanceUntilIdle()` *inside*
// the `test` block. This ensures the test explicitly waits for the coroutine
// launched in the ViewModel's `init` block to complete before awaiting the final
// state, making the test deterministic and robust against timing variations.
//
// REASON: FIX (Test) - The `runAutoImportAndRefresh` test was failing because
// a recent parser improvement (adding "Txn" as a keyword) caused the generic
// parser to get a false positive. The test's SMS data has been modified
// (removed "Txn") to ensure the generic parser fails as intended, allowing
// the test to correctly validate the custom rule logic.
// =================================================================================
package io.pm.finlight.ui.viewmodel

import android.app.Application
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import io.pm.finlight.*
import io.pm.finlight.domain.usecase.AutoSaveSmsTransactionUseCase
import io.pm.finlight.domain.usecase.SmsAutoSaveOutcome
import io.pm.finlight.ml.SmsClassifier
import io.pm.finlight.ml.SmsEntityExtractor
import io.pm.finlight.utils.DispatcherProvider
import io.pm.finlight.utils.TestDispatcherProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.Mockito.*
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import org.robolectric.annotation.Config

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class SmsDebugViewModelTest : BaseViewModelTest() {
    @Mock private lateinit var application: Application

    @Mock private lateinit var autoSaveSmsTransactionUseCase: AutoSaveSmsTransactionUseCase

    @Mock private lateinit var smsRepository: SmsRepository

    @Mock private lateinit var transactionRepository: ITransactionRepository

    @Mock private lateinit var customSmsRuleRepository: ICustomSmsRuleRepository

    @Mock private lateinit var merchantRenameRuleRepository: IMerchantRenameRuleRepository

    @Mock private lateinit var ignoreRuleRepository: IIgnoreRuleRepository

    @Mock private lateinit var merchantCategoryMappingRepository: IMerchantCategoryMappingRepository

    @Mock private lateinit var smsParseTemplateProvider: SmsParseTemplateProvider

    @Mock private lateinit var smsClassifier: SmsClassifier

    @Mock private lateinit var nerExtractor: SmsEntityExtractor

    private lateinit var viewModel: SmsDebugViewModel

    @Before
    override fun setup() {
        super.setup()

        `when`(application.applicationContext).thenReturn(application)

        runTest {
            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(emptyList())
        }
    }

    private fun setupDefaultRepositoryBehaviors() =
        runTest {
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(emptyList()))
            `when`(merchantRenameRuleRepository.getAllRules()).thenReturn(flowOf(emptyList()))
            `when`(ignoreRuleRepository.getEnabledRules()).thenAnswer { DEFAULT_IGNORE_PHRASES }
            `when`(smsParseTemplateProvider.getAllTemplates()).thenAnswer { emptyList<SmsParseTemplate>() }
            `when`(smsParseTemplateProvider.getTemplatesBySignature(anyString())).thenAnswer { emptyList<SmsParseTemplate>() }
            `when`(transactionRepository.getAllSmsHashes()).thenReturn(flowOf(emptyList()))
            `when`(transactionRepository.getAllDeletedSmsHashes()).thenReturn(emptyList())
            `when`(merchantCategoryMappingRepository.getCategoryIdForMerchant(anyObject())).thenAnswer { null }
        }

    private fun createViewModel(
        nerExtractorProvider: (() -> SmsEntityExtractor)? = null,
        dispatchers: DispatcherProvider = TestDispatcherProvider(testDispatcher),
    ): SmsDebugViewModel {
        return SmsDebugViewModel(
            application = application,
            smsRepository = smsRepository,
            transactionRepository = transactionRepository,
            customSmsRuleRepository = customSmsRuleRepository,
            merchantRenameRuleRepository = merchantRenameRuleRepository,
            ignoreRuleRepository = ignoreRuleRepository,
            merchantCategoryMappingRepository = merchantCategoryMappingRepository,
            smsParseTemplateProvider = smsParseTemplateProvider,
            smsClassifier = smsClassifier,
            nerExtractorProvider = nerExtractorProvider ?: { nerExtractor },
            autoSaveSmsTransactionUseCase = autoSaveSmsTransactionUseCase,
            dispatchers = dispatchers,
        )
    }

    private fun initializeViewModel() {
        viewModel = createViewModel()
    }

    @Test
    fun `refreshScan loads and parses sms messages correctly`() =
        runTest {
            // Arrange
            setupDefaultRepositoryBehaviors()
            val sms1 = SmsMessage(1, "Sender1", "Success: you spent Rs 100 on Food", 1L)
            val sms2 = SmsMessage(2, "Sender2", "Ignored by ML", 2L)
            val sms3 = SmsMessage(3, "Sender3", "Not parsed", 3L)
            val successTxnRule = CustomSmsRule(1, "spent Rs", "on (.+)", "spent Rs ([\\d,.]+)", null, null, null, null, 10, "")

            whenever(smsRepository.fetchAllSms(null)).thenReturn(listOf(sms1, sms2, sms3))
            `when`(smsClassifier.classify(sms1.body)).thenReturn(0.9f)
            `when`(smsClassifier.classify(sms2.body)).thenReturn(0.05f) // Should be ignored
            `when`(smsClassifier.classify(sms3.body)).thenReturn(0.9f)
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(listOf(successTxnRule))) // This rule will parse sms1

            // Act
            initializeViewModel()

            // Assert
            viewModel.uiState.test {
                // FIX: Don't assert on the initial loading state from init, as it's a race condition.
                // Instead, advance time until the init block is guaranteed to be finished,
                // then assert on the final state.
                advanceUntilIdle()

                val finalState = expectMostRecentItem()
                assertFalse("Final state should not be loading", finalState.isLoading)
                assertEquals(3, finalState.debugResults.size)

                assertTrue(finalState.debugResults.any { it.parseResult is ParseResult.Success })
                assertTrue(finalState.debugResults.any { it.parseResult is ParseResult.IgnoredByClassifier })
                assertTrue(finalState.debugResults.any { it.parseResult is ParseResult.NotParsed })

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `setFilter correctly filters the results`() =
        runTest {
            // Arrange
            setupDefaultRepositoryBehaviors()
            val sms1 = SmsMessage(1, "S1", "Success: spent Rs 100", 1L)
            val sms2 = SmsMessage(2, "S2", "Problem", 2L)
            val successTxnRule = CustomSmsRule(1, "spent Rs", null, "spent Rs ([\\d,.]+)", null, null, null, null, 10, "")

            whenever(smsRepository.fetchAllSms(null)).thenReturn(listOf(sms1, sms2))
            `when`(smsClassifier.classify(sms1.body)).thenReturn(0.9f)
            `when`(smsClassifier.classify(sms2.body)).thenReturn(0.9f)
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(listOf(successTxnRule))) // Will parse sms1

            initializeViewModel()

            // Assert initial state (problematic)
            viewModel.filteredDebugResults.test {
                // FIX: Wait for the init block's async work to finish before asserting.
                advanceUntilIdle()
                // The StateFlow will have its initial value (emptyList), then the new value.
                // Await the final item which is the result of the async operation.
                val initialFiltered = expectMostRecentItem()
                assertEquals(1, initialFiltered.size)

                // Act: Change to ALL
                viewModel.setFilter(SmsDebugFilter.ALL)
                assertEquals(2, awaitItem().size)

                // Act: Change back to PROBLEMATIC
                viewModel.setFilter(SmsDebugFilter.PROBLEMATIC)
                assertEquals(1, awaitItem().size)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `loadMore increases loadCount and refreshes`() =
        runTest {
            // Arrange
            setupDefaultRepositoryBehaviors()
            val initialSms = List(100) { SmsMessage(it.toLong(), "Sender", "Body", it.toLong()) }
            val moreSms = List(200) { SmsMessage(it.toLong(), "Sender", "Body", it.toLong()) }
            whenever(smsRepository.fetchAllSms(null)).thenReturn(initialSms, moreSms)
            `when`(smsClassifier.classify(anyString())).thenReturn(0.0f) // Ignore all for simplicity
            initializeViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                val initialState = expectMostRecentItem()
                assertEquals(100, initialState.loadCount) // Assert initial count

                // Act
                viewModel.loadMore()
                advanceUntilIdle()

                // Assert
                val finalState = expectMostRecentItem()
                assertEquals(200, finalState.loadCount) // Assert updated count

                // Verify that fetchAllSms was called twice (once in init, once in loadMore)
                org.mockito.kotlin.verify(smsRepository, times(2)).fetchAllSms(null)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `runAutoImportAndRefresh imports newly parsed transaction`() =
        runTest {
            // Arrange
            setupDefaultRepositoryBehaviors()
            // --- TEST FIX: Removed "Txn" from the start of the message body ---
            val sms1Body = "Update from MyBank. Order 123 completed. Val: 20."
            val sms1 = SmsMessage(1, "SENDER1", sms1Body, 1L)
            val sms1Hash = SmsParser.computeSmsHash(sms1.sender, sms1.body.replace(Regex("\\s+"), " ").trim())
            val successTxnRule =
                CustomSmsRule(
                    id = 1,
                    // --- TEST FIX: Updated trigger phrase to match new body ---
                    triggerPhrase = "Update from MyBank",
                    amountRegex = "Val: ([\\d,.]+)",
                    merchantRegex = "Order (\\d+)",
                    accountRegex = null,
                    merchantNameExample = "123",
                    amountExample = "20",
                    accountNameExample = null,
                    priority = 10,
                    sourceSmsBody = sms1.body,
                )
            var capturedTxn: PotentialTransaction? = null
            var capturedSource: String? = null

            // Mocks for the INITIAL scan (no custom rules)
            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(listOf(sms1))
            `when`(smsClassifier.classify(sms1.body)).thenReturn(0.9f)
            `when`(transactionRepository.getAllSmsHashes()).thenReturn(flowOf(emptyList()))
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(emptyList()))
            `when`(autoSaveSmsTransactionUseCase.saveWithCurrencyRouting(any(), eq("Imported"), eq(false))).thenAnswer { invocation ->
                capturedTxn = invocation.getArgument(0)
                capturedSource = invocation.getArgument(1)
                SmsAutoSaveOutcome.Saved
            }

            initializeViewModel()

            // Assert initial state before the action
            advanceUntilIdle() // let init finish
            val initialState = viewModel.uiState.value
            assertFalse("Should not be loading after init", initialState.isLoading)
            val initialResult = initialState.debugResults.find { it.smsMessage.id == 1L }
            assertTrue(
                "Initial parse result should be NotParsed, but was ${initialResult?.parseResult}",
                initialResult?.parseResult is ParseResult.NotParsed,
            )

            // Arrange mocks for the refresh action.
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(listOf(successTxnRule)))

            // Act: Call the function to be tested.
            viewModel.runAutoImportAndRefresh()
            advanceUntilIdle() // Ensure the entire action completes

            // Assert side effects
            assertNotNull("autoSaveSmsTransaction should have been called", capturedTxn)
            assertEquals("Imported", capturedSource)
            assertEquals(sms1Hash, capturedTxn!!.sourceSmsHash)
            assertEquals("123", capturedTxn!!.merchantName)
            assertEquals(20.0, capturedTxn!!.amount, 0.0) // --- ADDED: Assert correct amount
            verify(autoSaveSmsTransactionUseCase).saveWithCurrencyRouting(any(), eq("Imported"), eq(false))
            verify(autoSaveSmsTransactionUseCase, never()).invoke(anyObject(), anyString(), anyOrNull())

            // Assert final state
            val finalState = viewModel.uiState.value
            assertFalse("Should be done loading after refresh", finalState.isLoading)
            val finalResult = finalState.debugResults.find { it.smsMessage.id == 1L }
            assertTrue(
                "Final parse result should be Success, but was ${finalResult?.parseResult}",
                finalResult?.parseResult is ParseResult.Success,
            )
        }

    @Test
    fun `runAutoImportAndRefresh handles autoSave failure`() =
        runTest {
            // Arrange
            setupDefaultRepositoryBehaviors()
            val sms = SmsMessage(1, "S1", "Update from MyBank. Order 123 completed. Val: 20.", 1L)
            val successTxnRule =
                CustomSmsRule(
                    id = 1,
                    triggerPhrase = "Update from MyBank",
                    amountRegex = "Val: ([\\d,.]+)",
                    merchantRegex = "Order (\\d+)",
                    accountRegex = null,
                    merchantNameExample = "123",
                    amountExample = "20",
                    accountNameExample = null,
                    priority = 10,
                    sourceSmsBody = sms.body,
                )

            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(listOf(sms))
            `when`(smsClassifier.classify(sms.body)).thenReturn(0.9f)
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(emptyList())).thenReturn(flowOf(listOf(successTxnRule)))
            // Mocks for failure
            var autoSaveCalled = false
            `when`(autoSaveSmsTransactionUseCase.saveWithCurrencyRouting(any(), eq("Imported"), eq(false))).thenAnswer {
                autoSaveCalled = true
                SmsAutoSaveOutcome.NotSaved
            }

            initializeViewModel()
            advanceUntilIdle()

            // Act
            viewModel.runAutoImportAndRefresh()
            advanceUntilIdle()

            // Assert
            assertTrue("autoSaveSmsTransaction should have been called", autoSaveCalled)
            verify(autoSaveSmsTransactionUseCase).saveWithCurrencyRouting(any(), eq("Imported"), eq(false))
            verify(autoSaveSmsTransactionUseCase, never()).invoke(anyObject(), anyString(), anyOrNull())
        }

    @Test
    fun `runAutoImportAndRefresh handles empty sms inbox gracefully`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(emptyList())

            initializeViewModel()
            advanceUntilIdle()

            viewModel.runAutoImportAndRefresh()
            advanceUntilIdle()

            verify(autoSaveSmsTransactionUseCase, never()).saveWithCurrencyRouting(any(), anyString(), any())
            val finalState = viewModel.uiState.value
            assertFalse("Should not be loading after empty runAutoImportAndRefresh", finalState.isLoading)
            assertTrue("Debug results should be empty", finalState.debugResults.isEmpty())
        }

    @Test
    fun `onCleared closes smsClassifier but does not hold persistent nerExtractor`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            initializeViewModel()

            // Find onCleared in the hierarchy
            var clazz: Class<*>? = viewModel.javaClass
            var method: java.lang.reflect.Method? = null
            while (clazz != null && method == null) {
                try {
                    method = clazz.getDeclaredMethod("onCleared")
                } catch (e: NoSuchMethodException) {
                    clazz = clazz.superclass
                }
            }

            assertNotNull("onCleared method not found", method)
            method!!.isAccessible = true
            method.invoke(viewModel)

            verify(smsClassifier).close()
            verify(nerExtractor, never()).close()
        }

    @Test
    fun `refreshScan invokes nerExtractorProvider and closes extractor on completion`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            val sms = SmsMessage(1, "S1", "Spent Rs 500 at Swiggy.", 1L)
            whenever(smsRepository.fetchAllSms(null)).thenReturn(listOf(sms))
            `when`(smsClassifier.classify(anyString())).thenReturn(0.9f)
            `when`(nerExtractor.extract(anyString())).thenReturn(emptyMap())

            var providerInvocationCount = 0
            val countingProvider: () -> SmsEntityExtractor = {
                providerInvocationCount++
                nerExtractor
            }

            viewModel = createViewModel(countingProvider)

            advanceUntilIdle()

            assertEquals(1, providerInvocationCount)
            verify(nerExtractor).close()
        }

    @Test
    fun `refreshScan does not invoke nerExtractorProvider when no SMS found`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            whenever(smsRepository.fetchAllSms(null)).thenReturn(emptyList())

            var providerInvocationCount = 0
            val countingProvider: () -> SmsEntityExtractor = {
                providerInvocationCount++
                nerExtractor
            }

            viewModel = createViewModel(countingProvider)

            advanceUntilIdle()

            assertEquals(0, providerInvocationCount)
            verify(nerExtractor, never()).close()
        }

    @Test
    fun `refreshScan uses categoryFinderProvider for keyword lookup`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            // "Swiggy" matches "Food & Drinks" (ID 4)
            // Adding "Spent" and a period to trigger merchant extraction via regex
            val sms = SmsMessage(1, "S1", "Spent Rs 500 at Swiggy.", 1L)
            whenever(smsRepository.fetchAllSms(null)).thenReturn(listOf(sms))
            `when`(smsClassifier.classify(anyString())).thenReturn(0.9f)
            `when`(nerExtractor.extract(anyString())).thenReturn(emptyMap())
            `when`(merchantCategoryMappingRepository.getCategoryIdForMerchant(anyString())).thenReturn(null)

            initializeViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                val result = expectMostRecentItem().debugResults.first()
                val success = result.parseResult as ParseResult.Success
                assertEquals(4, success.transaction.categoryId)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `runAutoImportAndRefresh skips transaction when current hash exists in existingSmsHashes`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            val sms1 = SmsMessage(1, "SENDER1", "Update from MyBank. Order 123 completed. Val: 20.", 1L)
            val currentHash = SmsParser.computeSmsHash(sms1.sender, sms1.body)
            val successTxnRule =
                CustomSmsRule(
                    id = 1,
                    triggerPhrase = "Update from MyBank",
                    amountRegex = "Val: ([\\d,.]+)",
                    merchantRegex = "Order (\\d+)",
                    accountRegex = null,
                    merchantNameExample = "123",
                    amountExample = "20",
                    accountNameExample = null,
                    priority = 10,
                    sourceSmsBody = sms1.body,
                )

            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(listOf(sms1))
            `when`(smsClassifier.classify(sms1.body)).thenReturn(0.9f)
            `when`(transactionRepository.getAllSmsHashes()).thenReturn(flowOf(listOf(currentHash)))
            `when`(transactionRepository.getAllDeletedSmsHashes()).thenReturn(emptyList())
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(emptyList()))

            initializeViewModel()
            advanceUntilIdle()

            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(listOf(successTxnRule)))
            viewModel.runAutoImportAndRefresh()
            advanceUntilIdle()

            verify(autoSaveSmsTransactionUseCase, never()).saveWithCurrencyRouting(any(), anyString(), any())
        }

    @Test
    fun `runAutoImportAndRefresh skips transaction when legacy hash exists in existingSmsHashes`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            val sms1 = SmsMessage(1, "SENDER1", "Update from MyBank. Order 123 completed. Val: 20.", 1L)
            val legacyHash = SmsParser.computeLegacySmsHash(sms1.sender, sms1.body)
            val successTxnRule =
                CustomSmsRule(
                    id = 1,
                    triggerPhrase = "Update from MyBank",
                    amountRegex = "Val: ([\\d,.]+)",
                    merchantRegex = "Order (\\d+)",
                    accountRegex = null,
                    merchantNameExample = "123",
                    amountExample = "20",
                    accountNameExample = null,
                    priority = 10,
                    sourceSmsBody = sms1.body,
                )

            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(listOf(sms1))
            `when`(smsClassifier.classify(sms1.body)).thenReturn(0.9f)
            `when`(transactionRepository.getAllSmsHashes()).thenReturn(flowOf(listOf(legacyHash)))
            `when`(transactionRepository.getAllDeletedSmsHashes()).thenReturn(emptyList())
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(emptyList()))

            initializeViewModel()
            advanceUntilIdle()

            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(listOf(successTxnRule)))
            viewModel.runAutoImportAndRefresh()
            advanceUntilIdle()

            verify(autoSaveSmsTransactionUseCase, never()).saveWithCurrencyRouting(any(), anyString(), any())
        }

    @Test
    fun `runAutoImportAndRefresh skips transaction when current hash exists in deletedHashes`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            val sms1 = SmsMessage(1, "SENDER1", "Update from MyBank. Order 123 completed. Val: 20.", 1L)
            val currentHash = SmsParser.computeSmsHash(sms1.sender, sms1.body)
            val successTxnRule =
                CustomSmsRule(
                    id = 1,
                    triggerPhrase = "Update from MyBank",
                    amountRegex = "Val: ([\\d,.]+)",
                    merchantRegex = "Order (\\d+)",
                    accountRegex = null,
                    merchantNameExample = "123",
                    amountExample = "20",
                    accountNameExample = null,
                    priority = 10,
                    sourceSmsBody = sms1.body,
                )

            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(listOf(sms1))
            `when`(smsClassifier.classify(sms1.body)).thenReturn(0.9f)
            `when`(transactionRepository.getAllSmsHashes()).thenReturn(flowOf(emptyList()))
            `when`(transactionRepository.getAllDeletedSmsHashes()).thenReturn(listOf(currentHash))
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(emptyList()))

            initializeViewModel()
            advanceUntilIdle()

            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(listOf(successTxnRule)))
            viewModel.runAutoImportAndRefresh()
            advanceUntilIdle()

            verify(autoSaveSmsTransactionUseCase, never()).saveWithCurrencyRouting(any(), anyString(), any())
        }

    @Test
    fun `runAutoImportAndRefresh skips transaction when legacy hash exists in deletedHashes`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            val sms1 = SmsMessage(1, "SENDER1", "Update from MyBank. Order 123 completed. Val: 20.", 1L)
            val legacyHash = SmsParser.computeLegacySmsHash(sms1.sender, sms1.body)
            val successTxnRule =
                CustomSmsRule(
                    id = 1,
                    triggerPhrase = "Update from MyBank",
                    amountRegex = "Val: ([\\d,.]+)",
                    merchantRegex = "Order (\\d+)",
                    accountRegex = null,
                    merchantNameExample = "123",
                    amountExample = "20",
                    accountNameExample = null,
                    priority = 10,
                    sourceSmsBody = sms1.body,
                )

            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(listOf(sms1))
            `when`(smsClassifier.classify(sms1.body)).thenReturn(0.9f)
            `when`(transactionRepository.getAllSmsHashes()).thenReturn(flowOf(emptyList()))
            `when`(transactionRepository.getAllDeletedSmsHashes()).thenReturn(listOf(legacyHash))
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(emptyList()))

            initializeViewModel()
            advanceUntilIdle()

            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(listOf(successTxnRule)))
            viewModel.runAutoImportAndRefresh()
            advanceUntilIdle()

            verify(autoSaveSmsTransactionUseCase, never()).saveWithCurrencyRouting(any(), anyString(), any())
        }

    @Test
    fun `runAutoImportAndRefresh falls back to classifier and nerExtractor when no custom rules match, invoking and closing nerExtractor`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            val sms = SmsMessage(1, "VM-HDFCBK", "Spent Rs 500 at Swiggy on Card XX1234", 1L)
            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(listOf(sms))
            `when`(smsClassifier.classify(sms.body)).thenReturn(0.95f)
            `when`(nerExtractor.extract(sms.body)).thenReturn(
                mapOf(
                    "AMOUNT" to io.pm.finlight.core.NerEntity("500", 0.95f),
                    "MERCHANT" to io.pm.finlight.core.NerEntity("Swiggy", 0.9f),
                ),
            )
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(emptyList()))
            `when`(transactionRepository.getAllSmsHashes()).thenReturn(flowOf(emptyList()))

            var providerInvocationCount = 0
            val countingProvider: () -> SmsEntityExtractor = {
                providerInvocationCount++
                nerExtractor
            }

            viewModel = createViewModel(countingProvider)
            advanceUntilIdle()

            val initialProviderCount = providerInvocationCount

            viewModel.runAutoImportAndRefresh()
            advanceUntilIdle()

            assertEquals(initialProviderCount + 1, providerInvocationCount)
            verify(nerExtractor, times(2)).close()

            val finalState = viewModel.uiState.value
            assertFalse(finalState.isLoading)
            val result = finalState.debugResults.find { it.smsMessage.id == 1L }
            assertNotNull(result)
            assertTrue(
                "Result should be Success or parsed, was: ${result?.parseResult}",
                result?.parseResult is ParseResult.Success,
            )
        }

    @Test
    fun `runAutoImportAndRefresh sets IgnoredByClassifier when classifier confidence below threshold`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            val sms = SmsMessage(1, "VM-UNKNOWN", "Random non-transactional text", 1L)
            whenever(smsRepository.fetchAllSms(anyOrNull())).thenReturn(listOf(sms))
            `when`(smsClassifier.classify(sms.body)).thenReturn(0.05f)
            `when`(customSmsRuleRepository.getAllRules()).thenReturn(flowOf(emptyList()))

            initializeViewModel()
            advanceUntilIdle()

            viewModel.runAutoImportAndRefresh()
            advanceUntilIdle()

            val finalState = viewModel.uiState.value
            assertFalse(finalState.isLoading)
            val result = finalState.debugResults.find { it.smsMessage.id == 1L }
            assertNotNull(result)
            assertTrue(
                "Result should be IgnoredByClassifier, was: ${result?.parseResult}",
                result?.parseResult is ParseResult.IgnoredByClassifier,
            )
            assertEquals(0.05f, (result?.parseResult as ParseResult.IgnoredByClassifier).confidence, 0.001f)
            verify(nerExtractor, atLeastOnce()).close()
        }

    @Test
    fun `forceSaveTransaction calls autoSaveSmsTransactionUseCase with Manual Import and returns success`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            initializeViewModel()
            advanceUntilIdle()

            val txn =
                PotentialTransaction(
                    sourceSmsId = 1L,
                    smsSender = "Sender1",
                    amount = 150.0,
                    transactionType = "expense",
                    merchantName = "TestMerchant",
                    originalMessage = "Test message",
                    sourceSmsHash = "hash123",
                )
            whenever(
                autoSaveSmsTransactionUseCase.saveWithCurrencyRouting(
                    txn,
                    source = "Manual Import",
                    saveUnresolvedAsHome = true,
                ),
            ).thenReturn(SmsAutoSaveOutcome.Saved)

            var callbackResult: Boolean? = null
            viewModel.forceSaveTransaction(txn) { success ->
                callbackResult = success
            }
            advanceUntilIdle()

            assertTrue(callbackResult == true)
            verify(autoSaveSmsTransactionUseCase).saveWithCurrencyRouting(
                txn,
                source = "Manual Import",
                saveUnresolvedAsHome = true,
            )
            verify(autoSaveSmsTransactionUseCase, never()).invoke(anyObject(), anyString(), anyOrNull())
        }

    @Test
    fun `forceSaveTransaction returns false when autoSave fails`() =
        runTest {
            setupDefaultRepositoryBehaviors()
            initializeViewModel()
            advanceUntilIdle()

            val txn =
                PotentialTransaction(
                    sourceSmsId = 2L,
                    smsSender = "Sender2",
                    amount = 250.0,
                    transactionType = "expense",
                    merchantName = "FailedMerchant",
                    originalMessage = "Failed message",
                    sourceSmsHash = "hash456",
                )
            whenever(
                autoSaveSmsTransactionUseCase.saveWithCurrencyRouting(
                    txn,
                    source = "Manual Import",
                    saveUnresolvedAsHome = true,
                ),
            ).thenReturn(SmsAutoSaveOutcome.NotSaved)

            var callbackResult: Boolean? = null
            viewModel.forceSaveTransaction(txn) { success ->
                callbackResult = success
            }
            advanceUntilIdle()

            assertTrue(callbackResult == false)
            verify(autoSaveSmsTransactionUseCase).saveWithCurrencyRouting(
                txn,
                source = "Manual Import",
                saveUnresolvedAsHome = true,
            )
            verify(autoSaveSmsTransactionUseCase, never()).invoke(anyObject(), anyString(), anyOrNull())
        }

    @Test
    fun `secondary constructor instantiates SmsDebugViewModel successfully`() =
        runTest {
            val secondaryVm =
                SmsDebugViewModel(
                    application = application,
                    smsRepository = smsRepository,
                    transactionRepository = transactionRepository,
                    customSmsRuleRepository = customSmsRuleRepository,
                    merchantRenameRuleRepository = merchantRenameRuleRepository,
                    ignoreRuleRepository = ignoreRuleRepository,
                    merchantCategoryMappingRepository = merchantCategoryMappingRepository,
                    smsParseTemplateProvider = smsParseTemplateProvider,
                    smsClassifier = smsClassifier,
                    nerExtractor = nerExtractor,
                    autoSaveSmsTransactionUseCase = autoSaveSmsTransactionUseCase,
                    dispatchers = TestDispatcherProvider(testDispatcher),
                )
            assertNotNull(secondaryVm)
        }
}
