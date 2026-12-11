package io.pm.finlight.domain.usecase

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.pm.finlight.Account
import io.pm.finlight.BaseViewModelTest
import io.pm.finlight.BuildConfig
import io.pm.finlight.IAccountRepository
import io.pm.finlight.IMerchantMappingRepository
import io.pm.finlight.ISmsRepository
import io.pm.finlight.ITagRepository
import io.pm.finlight.ITransactionRepository
import io.pm.finlight.ITravelSettingsRepository
import io.pm.finlight.MerchantMapping
import io.pm.finlight.PotentialAccount
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.SmsParser
import io.pm.finlight.Tag
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionType
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.SecureLog
import io.pm.finlight.utils.TestDispatcherProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class AutoSaveSmsTransactionUseCaseTest : BaseViewModelTest() {
    private val transactionRepository: ITransactionRepository = mockk(relaxed = true)
    private val accountRepository: IAccountRepository = mockk(relaxed = true)
    private val smsRepository: ISmsRepository = mockk(relaxed = true)
    private val merchantMappingRepository: IMerchantMappingRepository = mockk(relaxed = true)
    private val travelSettingsRepository: ITravelSettingsRepository = mockk(relaxed = true)
    private val resolveTravelModeTagUseCase: ResolveTravelModeTagUseCase = mockk(relaxed = true)
    private lateinit var testDispatcherProvider: TestDispatcherProvider
    private lateinit var useCase: AutoSaveSmsTransactionUseCase

    @Before
    override fun setup() {
        super.setup()
        testDispatcherProvider = TestDispatcherProvider(testDispatcher)
        every { merchantMappingRepository.allMappings } returns flowOf(emptyList())
        coEvery { transactionRepository.existsBySmsHash(any()) } returns false
        coEvery { transactionRepository.existsDeletedSmsHash(any()) } returns false
        coEvery { accountRepository.findOrCreateByName(any(), any<String>()) } returns Account(1, "Test Account", "General")
        coEvery { transactionRepository.insertTransactionWithTags(any(), any()) } returns 1L
        coEvery { resolveTravelModeTagUseCase.getFinalTags(any(), any(), any()) } returns emptySet()
        coEvery { travelSettingsRepository.getCurrentTravelModeSettings() } returns null

        useCase =
            AutoSaveSmsTransactionUseCase(
                transactionRepository = transactionRepository,
                accountRepository = accountRepository,
                merchantMappingRepository = merchantMappingRepository,
                travelSettingsRepository = travelSettingsRepository,
                resolveTravelModeTagUseCase = resolveTravelModeTagUseCase,
                dispatcherProvider = testDispatcherProvider,
            )
    }

    @After
    override fun tearDown() {
        super.tearDown()
        ServiceLocator.reset()
    }

    private fun createBaseTransaction(
        amount: Double = 100.0,
        merchantName: String? = "Swiggy",
        originalMerchantName: String? = "SWIGGY-RAW",
        sourceSmsHash: String? = "hash_123",
        accountName: String? = "HDFC Bank - 1234",
        accountType: String? = "Bank Account",
        sender: String = "AM-HDFCBK",
        body: String = "Spent Rs.100 at Swiggy",
        transactionType: String = "expense",
        smsSignature: String? = "sig_swiggy_123",
        needsReview: Boolean = false,
    ): PotentialTransaction {
        return PotentialTransaction(
            sourceSmsId = 1L,
            smsSender = sender,
            amount = amount,
            transactionType = transactionType,
            merchantName = merchantName,
            originalMessage = body,
            potentialAccount = accountName?.let { PotentialAccount(formattedName = it, accountType = accountType ?: "General") },
            sourceSmsHash = sourceSmsHash,
            categoryId = 5,
            originalMerchantName = originalMerchantName,
            smsSignature = smsSignature,
            needsReview = needsReview,
        )
    }

    @Test
    fun `invoke saves valid transaction and propagates all metadata`() =
        runTest(testDispatcher) {
            val potentialTxn =
                createBaseTransaction(
                    smsSignature = "swiggy_sig_999",
                    needsReview = true,
                )
            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 42L

            val result = useCase(potentialTxn, source = "Auto-Captured")

            assertTrue(result)
            assertEquals("Swiggy", txnSlot.captured.description)
            assertEquals("SWIGGY-RAW", txnSlot.captured.originalDescription)
            assertEquals(100.0, txnSlot.captured.amount, 0.001)
            assertEquals(1, txnSlot.captured.accountId)
            assertEquals(5, txnSlot.captured.categoryId)
            assertEquals("Auto-Captured", txnSlot.captured.source)
            assertEquals(TransactionType.EXPENSE, txnSlot.captured.transactionType)
            assertEquals("swiggy_sig_999", txnSlot.captured.smsSignature)
            assertTrue(txnSlot.captured.needsReview)
        }

    @Test
    fun `invoke drops invalid amount values and returns false`() =
        runTest(testDispatcher) {
            assertFalse(useCase(createBaseTransaction(amount = 0.0)))
            assertFalse(useCase(createBaseTransaction(amount = -10.0)))
            assertFalse(useCase(createBaseTransaction(amount = Double.NaN)))
            assertFalse(useCase(createBaseTransaction(amount = Double.POSITIVE_INFINITY)))
            assertFalse(useCase(createBaseTransaction(amount = Double.NEGATIVE_INFINITY)))

            coVerify(exactly = 0) { transactionRepository.insertTransactionWithTags(any(), any()) }
        }

    @Test
    fun `invoke proceeds when sourceSmsHash is null`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(sourceSmsHash = null)
            coEvery { transactionRepository.insertTransactionWithTags(any(), any()) } returns 10L

            val result = useCase(potentialTxn)

            assertTrue(result)
            coVerify(exactly = 0) { transactionRepository.existsBySmsHash(any()) }
            coVerify(exactly = 0) { transactionRepository.existsDeletedSmsHash(any()) }
            coVerify(exactly = 1) { transactionRepository.insertTransactionWithTags(any(), any()) }
        }

    @Test
    fun `invoke suppresses duplicate when current sourceSmsHash exists in transactionRepository`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(sourceSmsHash = "existing_hash")
            coEvery { transactionRepository.existsBySmsHash("existing_hash") } returns true

            val result = useCase(potentialTxn)

            assertFalse(result)
            coVerify(exactly = 0) { transactionRepository.insertTransactionWithTags(any(), any()) }
        }

    @Test
    fun `invoke suppresses duplicate and upgrades hash when legacy hash exists in transactionRepository`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(sender = "AM-HDFCBK", body = "Spent Rs.100 at Swiggy", sourceSmsHash = "new_v2_hash")
            val legacyHash = SmsParser.computeLegacySmsHash("AM-HDFCBK", "Spent Rs.100 at Swiggy")
            coEvery { transactionRepository.existsBySmsHash("new_v2_hash") } returns false
            coEvery { transactionRepository.existsBySmsHash(legacyHash) } returns true

            val result = useCase(potentialTxn)

            assertFalse(result)
            coVerify(exactly = 1) { transactionRepository.updateSmsHashByLegacy(oldHash = legacyHash, newHash = "new_v2_hash") }
            coVerify(exactly = 0) { transactionRepository.insertTransactionWithTags(any(), any()) }
        }

    @Test
    fun `invoke suppresses duplicate when current hash exists in deleted sms hash deny-list`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(sourceSmsHash = "deleted_hash")
            coEvery { transactionRepository.existsDeletedSmsHash("deleted_hash") } returns true

            val result = useCase(potentialTxn)

            assertFalse(result)
            coVerify(exactly = 0) { transactionRepository.insertTransactionWithTags(any(), any()) }
        }

    @Test
    fun `invoke suppresses duplicate and upgrades hash when legacy hash exists in deleted sms hash deny-list`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(sender = "AM-HDFCBK", body = "Spent Rs.100 at Swiggy", sourceSmsHash = "new_hash")
            val legacyHash = SmsParser.computeLegacySmsHash("AM-HDFCBK", "Spent Rs.100 at Swiggy")
            coEvery { transactionRepository.existsDeletedSmsHash("new_hash") } returns false
            coEvery { transactionRepository.existsDeletedSmsHash(legacyHash) } returns true

            val result = useCase(potentialTxn)

            assertFalse(result)
            coVerify(exactly = 1) { transactionRepository.insertDeletedSmsHash("new_hash") }
            coVerify(exactly = 0) { transactionRepository.insertTransactionWithTags(any(), any()) }
        }

    @Test
    fun `invoke delegates existing account resolution to accountRepository`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(accountName = "ICICI Bank - 4321", accountType = "Savings")
            val existingAccount = Account(id = 88, name = "ICICI Bank - 4321", type = "Savings")
            coEvery { accountRepository.findOrCreateByName("ICICI Bank - 4321", "Savings") } returns existingAccount

            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 10L

            val result = useCase(potentialTxn)

            assertTrue(result)
            assertEquals(88, txnSlot.captured.accountId)
            coVerify(exactly = 1) { accountRepository.findOrCreateByName("ICICI Bank - 4321", "Savings") }
        }

    @Test
    fun `invoke handles null potentialAccount and falls back to Unknown Account`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(accountName = null)
            val defaultAccount = Account(id = 77, name = "Unknown Account", type = "General")
            coEvery { accountRepository.findOrCreateByName("Unknown Account", "General") } returns defaultAccount

            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 11L

            val result = useCase(potentialTxn)

            assertTrue(result)
            assertEquals(77, txnSlot.captured.accountId)
            coVerify(exactly = 1) { accountRepository.findOrCreateByName("Unknown Account", "General") }
        }

    @Test
    fun `invoke delegates new account creation to accountRepository`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(accountName = "Brand New Bank", accountType = "Current")
            val newCreatedAccount = Account(id = 99, name = "Brand New Bank", type = "Current")
            coEvery { accountRepository.findOrCreateByName("Brand New Bank", "Current") } returns newCreatedAccount

            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 12L

            val result = useCase(potentialTxn)

            assertTrue(result)
            assertEquals(99, txnSlot.captured.accountId)
            coVerify(exactly = 1) { accountRepository.findOrCreateByName("Brand New Bank", "Current") }
        }

    @Test
    fun `invoke returns false when accountRepository throws exception`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction()
            coEvery { accountRepository.findOrCreateByName(any(), any<String>()) } throws RuntimeException("DB locked")

            val result = useCase(potentialTxn)

            assertFalse(result)
            coVerify(exactly = 0) { transactionRepository.insertTransactionWithTags(any(), any()) }
        }

    @Test
    fun `invoke resolves merchant name from merchantMappingRepository when merchantName is null`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(merchantName = null, originalMerchantName = null, sender = "VK-AMAZON")
            val mappings =
                listOf(
                    MerchantMapping(smsSender = "VK-AMAZON", merchantName = "Amazon India"),
                    MerchantMapping(smsSender = "AM-FLIPKT", merchantName = "Flipkart"),
                )
            every { merchantMappingRepository.allMappings } returns flowOf(mappings)

            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 15L

            val result = useCase(potentialTxn)

            assertTrue(result)
            assertEquals("Amazon India", txnSlot.captured.description)
            assertEquals("Amazon India", txnSlot.captured.originalDescription)
        }

    @Test
    fun `invoke resolves merchant name from merchantMappingRepository when merchantName is Unknown Merchant and harmonizes originalDescription`() =
        runTest(testDispatcher) {
            val potentialTxnUnknown = createBaseTransaction(merchantName = "Unknown Merchant", originalMerchantName = null, sender = "AM-ZOMATO")
            val mappings = listOf(MerchantMapping(smsSender = "AM-ZOMATO", merchantName = "Zomato"))
            every { merchantMappingRepository.allMappings } returns flowOf(mappings)

            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 16L

            val resultUnknown = useCase(potentialTxnUnknown)
            assertTrue(resultUnknown)
            assertEquals("Zomato", txnSlot.captured.description)
            assertEquals("Zomato", txnSlot.captured.originalDescription)
        }

    @Test
    fun `invoke handles exception from merchantMappingRepository and falls back gracefully`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(merchantName = null, originalMerchantName = null, sender = "AM-FAIL")
            every { merchantMappingRepository.allMappings } returns flow { throw RuntimeException("Flow error") }

            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 17L

            val result = useCase(potentialTxn)

            assertTrue(result)
            assertEquals("Unknown Merchant", txnSlot.captured.description)
            assertEquals("Unknown Merchant", txnSlot.captured.originalDescription)
        }

    @Test
    fun `invoke falls back to Unknown Merchant when no mapping exists for sender`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(merchantName = null, originalMerchantName = null, sender = "UNKNOWN-SENDER")
            every { merchantMappingRepository.allMappings } returns flowOf(emptyList())

            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 17L

            val result = useCase(potentialTxn)

            assertTrue(result)
            assertEquals("Unknown Merchant", txnSlot.captured.description)
            assertEquals("Unknown Merchant", txnSlot.captured.originalDescription)
        }

    @Test
    fun `invoke falls back to merchantName when originalMerchantName is blank or Unknown Merchant`() =
        runTest(testDispatcher) {
            val txnBlank = createBaseTransaction(merchantName = "Starbucks", originalMerchantName = "   ")
            val txnUnknown = createBaseTransaction(merchantName = "Starbucks", originalMerchantName = "Unknown Merchant")

            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 18L

            assertTrue(useCase(txnBlank))
            assertEquals("Starbucks", txnSlot.captured.originalDescription)

            assertTrue(useCase(txnUnknown))
            assertEquals("Starbucks", txnSlot.captured.originalDescription)
        }

    @Test
    fun `invoke falls back safely to EXPENSE on unrecognized transactionType without throwing`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction(transactionType = "UNKNOWN_CUSTOM_TYPE")
            val txnSlot = slot<Transaction>()
            coEvery { transactionRepository.insertTransactionWithTags(capture(txnSlot), any()) } returns 19L

            val result = useCase(potentialTxn)

            assertTrue(result)
            assertEquals(TransactionType.EXPENSE, txnSlot.captured.transactionType)
        }

    @Test
    fun `invoke attaches tags from resolveTravelModeTagUseCase using travelSettings parameter`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction()
            val expectedTags = setOf(Tag(id = 1, name = "Vacation"))
            val explicitSettings =
                TravelModeSettings(
                    isEnabled = true,
                    tripName = "Goa",
                    tripType = TripType.DOMESTIC,
                    startDate = 0L,
                    endDate = 2000L,
                    currencyCode = null,
                    conversionRate = null,
                )
            coEvery { resolveTravelModeTagUseCase.getFinalTags(any(), any(), eq(explicitSettings)) } returns expectedTags

            val tagsSlot = slot<Set<Tag>>()
            coEvery { transactionRepository.insertTransactionWithTags(any(), capture(tagsSlot)) } returns 20L

            val result = useCase(potentialTxn, travelSettings = explicitSettings)

            assertTrue(result)
            assertEquals(expectedTags, tagsSlot.captured)
            coVerify(exactly = 0) { travelSettingsRepository.getCurrentTravelModeSettings() }
        }

    @Test
    fun `invoke attaches tags by querying travelSettingsRepository when travelSettings parameter is null`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction()
            val expectedTags = setOf(Tag(id = 2, name = "Business"))
            val storedSettings =
                TravelModeSettings(
                    isEnabled = true,
                    tripName = "London",
                    tripType = TripType.INTERNATIONAL,
                    startDate = 0L,
                    endDate = 3000L,
                    currencyCode = "GBP",
                    conversionRate = 100.0f,
                )
            coEvery { travelSettingsRepository.getCurrentTravelModeSettings() } returns storedSettings
            coEvery { resolveTravelModeTagUseCase.getFinalTags(any(), any(), eq(storedSettings)) } returns expectedTags

            val tagsSlot = slot<Set<Tag>>()
            coEvery { transactionRepository.insertTransactionWithTags(any(), capture(tagsSlot)) } returns 21L

            val result = useCase(potentialTxn, travelSettings = null)

            assertTrue(result)
            assertEquals(expectedTags, tagsSlot.captured)
            coVerify(exactly = 1) { travelSettingsRepository.getCurrentTravelModeSettings() }
        }

    @Test
    fun `invoke works when resolveTravelModeTagUseCase is null`() =
        runTest(testDispatcher) {
            val useCaseWithoutTagResolver =
                AutoSaveSmsTransactionUseCase(
                    transactionRepository = transactionRepository,
                    accountRepository = accountRepository,
                    merchantMappingRepository = merchantMappingRepository,
                    travelSettingsRepository = travelSettingsRepository,
                    resolveTravelModeTagUseCase = null,
                    dispatcherProvider = testDispatcherProvider,
                )

            val tagsSlot = slot<Set<Tag>>()
            coEvery { transactionRepository.insertTransactionWithTags(any(), capture(tagsSlot)) } returns 22L

            val result = useCaseWithoutTagResolver(createBaseTransaction())

            assertTrue(result)
            assertTrue(tagsSlot.captured.isEmpty())
        }

    @Test
    fun `invoke returns false when insertTransactionWithTags returns non-positive id`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction()
            coEvery { transactionRepository.insertTransactionWithTags(any(), any()) } returns -1L

            val result = useCase(potentialTxn)

            assertFalse(result)
        }

    @Test
    fun `invoke catches unexpected exception and returns false`() =
        runTest(testDispatcher) {
            val potentialTxn = createBaseTransaction()
            coEvery { transactionRepository.insertTransactionWithTags(any(), any()) } throws RuntimeException("Disk full")

            val result = useCase(potentialTxn)

            assertFalse(result)
        }

    @Test
    fun `secondary constructor with dispatcher provider executes invoke with deleted hash filtering`() =
        runTest(testDispatcher) {
            val customDispatcherUseCase =
                AutoSaveSmsTransactionUseCase(
                    transactionRepository = transactionRepository,
                    accountRepository = accountRepository,
                    merchantMappingRepository = merchantMappingRepository,
                    dispatcherProvider = testDispatcherProvider,
                )

            // 1. Verify deleted transaction suppression works via transactionRepository
            coEvery { transactionRepository.existsDeletedSmsHash("hash_deleted_test") } returns true
            val deletedTxn = createBaseTransaction(sourceSmsHash = "hash_deleted_test")
            val deletedResult = customDispatcherUseCase(deletedTxn)
            assertFalse(deletedResult)
            coVerify(exactly = 1) { transactionRepository.existsDeletedSmsHash("hash_deleted_test") }

            // 2. Verify normal save works
            coEvery { transactionRepository.existsDeletedSmsHash("hash_clean_test") } returns false
            coEvery { transactionRepository.insertTransactionWithTags(any(), any()) } returns 50L
            val validTxn = createBaseTransaction(sourceSmsHash = "hash_clean_test")
            val validResult = customDispatcherUseCase(validTxn)
            assertTrue(validResult)
        }

    @Test
    fun `secondary constructor instantiates successfully with context and resolvedDb`() {
        val mockDb: AppDatabase = mockk(relaxed = true)
        val mockTagRepository: ITagRepository = mockk(relaxed = true)
        val mockTravelSettingsRepo: ITravelSettingsRepository = mockk(relaxed = true)
        val context: Context = ApplicationProvider.getApplicationContext()

        ServiceLocator.setTransactionRepository(transactionRepository)
        ServiceLocator.setAccountRepository(accountRepository)
        ServiceLocator.setSmsRepository(smsRepository)
        ServiceLocator.setMerchantMappingRepository(merchantMappingRepository)
        ServiceLocator.setTravelSettingsRepository(mockTravelSettingsRepo)
        ServiceLocator.setTagRepository(mockTagRepository)
        ServiceLocator.setDispatcherProvider(testDispatcherProvider)

        val constructedUseCaseWithDb =
            AutoSaveSmsTransactionUseCase(
                context = context,
                resolvedDb = mockDb,
            )
        assertNotNull(constructedUseCaseWithDb)

        val constructedUseCaseWithoutDb =
            AutoSaveSmsTransactionUseCase(
                context = context,
                resolvedDb = null,
            )
        assertNotNull(constructedUseCaseWithoutDb)
    }

    @Test
    fun `auto-save logs omit amounts account names and sms senders and gate debug logs`() =
        runTest(testDispatcher) {
            try {
                SecureLog.isDebugProvider = { true }
                ShadowLog.clear()

                // 1. Invalid amount must not leak numeric value
                assertFalse(useCase(createBaseTransaction(amount = -42.5)))

                // 2. Account creation error must not leak account name
                coEvery { accountRepository.findOrCreateByName(any(), any<String>()) } throws RuntimeException("DB fail")
                assertFalse(
                    useCase(
                        createBaseTransaction(
                            accountName = "SecretSavings9981",
                            accountType = "Bank",
                        ),
                    ),
                )

                // 3. Merchant mapping error must not leak SMS sender
                coEvery { accountRepository.findOrCreateByName(any(), any<String>()) } returns Account(1, "Test", "Bank")
                every { merchantMappingRepository.allMappings } returns flow { throw RuntimeException("Mapping fail") }
                useCase(createBaseTransaction(merchantName = null, sender = "+919876543210"))

                // 4. Duplicate hash check in debug mode
                coEvery { transactionRepository.existsBySmsHash("secret-hash-123") } returns true
                assertFalse(useCase(createBaseTransaction(sourceSmsHash = "secret-hash-123")))

                val logs = ShadowLog.getLogsForTag("AutoSaveSmsTxnUseCase")
                assertTrue(logs.isNotEmpty())
                val secrets = listOf("-42.5", "SecretSavings9981", "+919876543210", "secret-hash-123")
                secrets.forEach { secret ->
                    assertFalse("Must not log '$secret'", logs.any { it.msg.contains(secret) })
                }

                // 5. Release mode suppresses debug logs
                ShadowLog.clear()
                SecureLog.isDebugProvider = { false }
                assertFalse(useCase(createBaseTransaction(sourceSmsHash = "secret-hash-123")))
                assertTrue(ShadowLog.getLogsForTag("AutoSaveSmsTxnUseCase").none { it.type == Log.DEBUG })
            } finally {
                SecureLog.isDebugProvider = { BuildConfig.DEBUG }
                ShadowLog.clear()
            }
        }
}
