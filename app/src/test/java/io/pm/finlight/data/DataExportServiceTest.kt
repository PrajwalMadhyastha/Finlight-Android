package io.pm.finlight.data

import android.app.Application
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.*
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.FakeFirstLaunchSettingsRepository
import io.pm.finlight.utils.RESTORED_SNAPSHOT_BYTES
import io.pm.finlight.utils.SecureLog
import io.pm.finlight.utils.arrangePendingRestore
import io.pm.finlight.utils.assertSnapshotBytes
import io.pm.finlight.utils.clearPendingRestore
import io.pm.finlight.utils.stubFirstLaunchState
import io.pm.finlight.utils.unimportedSnapshotFiles
import io.pm.finlight.data.db.dao.*
import io.pm.finlight.data.db.entity.AccountAlias
import io.pm.finlight.data.db.entity.DeletedSmsHash
import io.pm.finlight.data.db.entity.GoalContribution
import io.pm.finlight.data.db.entity.MergeRecord
import io.pm.finlight.data.db.entity.MergeType
import io.pm.finlight.data.db.entity.Trip
import io.pm.finlight.data.model.AppDataBackup
import io.mockk.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.util.Calendar
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
// --- FIX: Add missing kotlin.test import ---
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class DataExportServiceTest : BaseViewModelTest() {
    private lateinit var context: Application
    private lateinit var db: AppDatabase

    // Mock all DAOs
    private val transactionQueryDao: TransactionQueryDao = mockk(relaxed = true)
    private val transactionWriteDao: TransactionWriteDao = mockk(relaxed = true)
    private val transactionAnalyticsDao: TransactionAnalyticsDao = mockk(relaxed = true)
    private val transactionReimbursementDao: TransactionReimbursementDao = mockk(relaxed = true)
    private val accountDao: AccountDao = mockk(relaxed = true)
    private val categoryDao: CategoryDao = mockk(relaxed = true)
    private val budgetDao: BudgetDao = mockk(relaxed = true)
    private val merchantMappingDao: MerchantMappingDao = mockk(relaxed = true)
    private val splitTransactionDao: SplitTransactionDao = mockk(relaxed = true)
    private val customSmsRuleDao: CustomSmsRuleDao = mockk(relaxed = true)
    private val merchantRenameRuleDao: MerchantRenameRuleDao = mockk(relaxed = true)
    private val merchantCategoryMappingDao: MerchantCategoryMappingDao = mockk(relaxed = true)
    private val ignoreRuleDao: IgnoreRuleDao = mockk(relaxed = true)
    private val smsParseTemplateDao: SmsParseTemplateDao = mockk(relaxed = true)
    private val tagDao: TagDao = mockk(relaxed = true)
    private val goalDao: GoalDao = mockk(relaxed = true)
    private val goalContributionDao: GoalContributionDao = mockk(relaxed = true)
    private val tripDao: TripDao = mockk(relaxed = true)
    private val accountAliasDao: AccountAliasDao = mockk(relaxed = true)
    private val recurringPatternDao: RecurringPatternDao = mockk(relaxed = true)
    private val recurringTransactionDao: RecurringTransactionDao = mockk(relaxed = true)
    private val goalTransactionLinkDao: GoalTransactionLinkDao = mockk(relaxed = true)
    private val deletedSmsHashDao: DeletedSmsHashDao = mockk(relaxed = true)
    private val mergeRecordDao: MergeRecordDao = mockk(relaxed = true)

    @Before
    override fun setup() {
        super.setup()
        context = ApplicationProvider.getApplicationContext()

        // Mock the static AppDatabase.getInstance() to return our mocked db
        db = mockk()
        mockkObject(AppDatabase)
        every { AppDatabase.getInstance(any()) } returns db

        // Link the DAOs to the mocked db instance
        every { db.transactionQueryDao() } returns transactionQueryDao
        every { db.transactionWriteDao() } returns transactionWriteDao
        every { db.transactionAnalyticsDao() } returns transactionAnalyticsDao
        every { db.transactionReimbursementDao() } returns transactionReimbursementDao
        every { db.accountDao() } returns accountDao
        every { db.categoryDao() } returns categoryDao
        every { db.budgetDao() } returns budgetDao
        every { db.merchantMappingDao() } returns merchantMappingDao
        every { db.splitTransactionDao() } returns splitTransactionDao
        every { db.customSmsRuleDao() } returns customSmsRuleDao
        every { db.merchantRenameRuleDao() } returns merchantRenameRuleDao
        every { db.merchantCategoryMappingDao() } returns merchantCategoryMappingDao
        every { db.ignoreRuleDao() } returns ignoreRuleDao
        every { db.smsParseTemplateDao() } returns smsParseTemplateDao
        every { db.tagDao() } returns tagDao
        every { db.goalDao() } returns goalDao
        every { db.goalContributionDao() } returns goalContributionDao
        every { db.tripDao() } returns tripDao
        every { db.accountAliasDao() } returns accountAliasDao
        every { db.recurringPatternDao() } returns recurringPatternDao
        every { db.recurringTransactionDao() } returns recurringTransactionDao
        every { db.goalTransactionLinkDao() } returns goalTransactionLinkDao
        every { db.deletedSmsHashDao() } returns deletedSmsHashDao
        every { db.mergeRecordDao() } returns mergeRecordDao

        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { any<AppDatabase>().withTransaction<Any?>(any()) } coAnswers {
            val block = secondArg<suspend () -> Any?>()
            block()
        }

        // Default to an install that has completed first launch, so existing tests exercise the normal snapshot path.
        stubFirstLaunchState(complete = true)
    }

    @After
    override fun tearDown() {
        unmockkAll()
        clearPendingRestore(context)
        super.tearDown()
    }

    private fun setupMockData() {
        // Setup DAOs to return some mock data
        coEvery {
            transactionQueryDao.getAllTransactionsSimple()
        } returns flowOf(listOf(Transaction(id = 1, description = "Test Tx", amount = 100.0, date = 1L, accountId = 1, categoryId = 1, notes = null)))
        coEvery { accountDao.getAllAccountsSnapshot() } returns listOf(Account(id = 1, name = "Test Acc", type = "Bank"))
        coEvery { categoryDao.getAllCategoriesSnapshot() } returns listOf(Category(id = 1, name = "Test Cat", iconKey = "icon", colorKey = "color"))
        coEvery {
            budgetDao.getAllBudgets()
        } returns flowOf(listOf(Budget(id = 1, categoryName = "Test Cat", amount = 500.0, month = 1, year = 2025)))
        coEvery {
            merchantMappingDao.getAllMappings()
        } returns flowOf(listOf(MerchantMapping(smsSender = "TestSender", merchantName = "Test Merchant")))
        coEvery {
            splitTransactionDao.getAllSplits()
        } returns flowOf(listOf(SplitTransaction(id = 1, parentTransactionId = 1, amount = 50.0, categoryId = 1, notes = "Split")))
        coEvery {
            customSmsRuleDao.getAllRulesList()
        } returns listOf(CustomSmsRule(id = 1, triggerPhrase = "test", priority = 1, sourceSmsBody = "test sms", merchantRegex = null, amountRegex = null, accountRegex = null, merchantNameExample = null, amountExample = null, accountNameExample = null))
        coEvery { merchantRenameRuleDao.getAllRulesList() } returns listOf(MerchantRenameRule(originalName = "Old", newName = "New"))
        coEvery { merchantCategoryMappingDao.getAll() } returns listOf(MerchantCategoryMapping("Old", 1))
        coEvery { ignoreRuleDao.getAllList() } returns listOf(IgnoreRule(id = 1, pattern = "ignore"))
        coEvery {
            smsParseTemplateDao.getAllTemplates()
        } returns listOf(SmsParseTemplate(templateSignature = "sig", correctedMerchantName = "merchant", originalSmsBody = "body", originalMerchantStartIndex = 0, originalMerchantEndIndex = 1, originalAmountStartIndex = 2, originalAmountEndIndex = 3))
        coEvery { tagDao.getAllTagsList() } returns listOf(Tag(id = 1, name = "Test Tag"))
        coEvery { transactionQueryDao.getAllCrossRefs() } returns listOf(TransactionTagCrossRef(transactionId = 1, tagId = 1))
        coEvery {
            goalDao.getAll()
        } returns listOf(Goal(id = 1, name = "Test Goal", targetAmount = 1000.0, savedAmount = 100.0, targetDate = null, accountId = 1))
        coEvery {
            tripDao.getAll()
        } returns listOf(Trip(id = 1, name = "Test Trip", startDate = 1L, endDate = 2L, tagId = 1, tripType = TripType.DOMESTIC, currencyCode = null, conversionRate = null))
        coEvery { accountAliasDao.getAll() } returns listOf(AccountAlias(aliasName = "Alias Acc", destinationAccountId = 1))
        coEvery { recurringPatternDao.getAllPatterns() } returns emptyList()
        coEvery { goalTransactionLinkDao.getAll() } returns emptyList()
        coEvery { deletedSmsHashDao.getAll() } returns listOf(DeletedSmsHash(smsHash = "deleted_hash_1"))
        coEvery { mergeRecordDao.getAll() } returns emptyList()
    }

    @Test
    fun `exportToJsonString serializes all data correctly`() =
        runTest {
            // Arrange
            setupMockData()

            // Act
            val jsonString = DataExportService.exportToJsonString(context)

            // Assert
            assertNotNull(jsonString)
            val backupData = Json.decodeFromString<AppDataBackup>(jsonString!!)
            assertEquals(1, backupData.transactions.size)
            assertEquals("Test Tx", backupData.transactions.first().description)
            assertEquals(1, backupData.accounts.size)
            assertEquals(1, backupData.categories.size)
            assertEquals(1, backupData.budgets.size)
            assertEquals(1, backupData.merchantMappings.size)
            assertEquals(1, backupData.splitTransactions.size)
            assertEquals(1, backupData.customSmsRules.size)
            assertEquals(1, backupData.merchantRenameRules.size)
            assertEquals(1, backupData.merchantCategoryMappings.size)
            assertEquals(1, backupData.ignoreRules.size)
            assertEquals(1, backupData.smsParseTemplates.size)
            assertEquals(1, backupData.tags.size)
            assertEquals(1, backupData.transactionTagCrossRefs.size)
            assertEquals(1, backupData.goals.size)
            assertEquals(0, backupData.goalTransactionLinks.size)
            assertEquals(1, backupData.trips.size)
            assertEquals(1, backupData.accountAliases.size)
            assertEquals(1, backupData.deletedSmsHashes.size)
            assertEquals("deleted_hash_1", backupData.deletedSmsHashes.first().smsHash)
            assertEquals(0, backupData.mergeRecords.size)
        }

    @Test
    fun `exportToJsonString exports deletedSmsHashes, mergeRecords, and UI preferences`() =
        runTest {
            setupMockData()
            coEvery { deletedSmsHashDao.getAll() } returns listOf(DeletedSmsHash(smsHash = "deleted_hash_abc"))
            coEvery { mergeRecordDao.getAll() } returns
                listOf(
                    MergeRecord(
                        id = 1,
                        parentTxnId = 1,
                        mergeGroupId = "group_abc",
                        mergeType = MergeType.MANUAL,
                        originalParentAmount = 100.0,
                        originalParentDate = 1000L,
                        originalParentNotes = "Notes",
                        childDescription = "Child Tx",
                        childAmount = 50.0,
                        childDate = 1000L,
                        childAccountId = 1,
                        childCategoryId = 1,
                        childNotes = null,
                    ),
                )

            val picFile = File(context.filesDir, "test_avatar.jpg")
            picFile.writeBytes("image_bytes_for_testing".toByteArray())

            context.financeSettingsDataStore.edit { prefs ->
                prefs[stringPreferencesKey("user_name")] = "Prajwal"
                prefs[stringPreferencesKey("home_currency_code")] = "INR"
                prefs[floatPreferencesKey("overall_budget_2026_09")] = 60000f
                prefs[stringPreferencesKey("selected_app_theme")] = "DARK"
                prefs[stringPreferencesKey("dashboard_card_order")] = "CARDS_ORDER"
                prefs[stringPreferencesKey("travel_mode_settings")] = "{\"enabled\":true}"
                prefs[longPreferencesKey("sms_scan_start_date")] = 123456789L
                prefs[stringSetPreferencesKey("dismissed_merge_suggestions")] = setOf("sugg_1")
                prefs[stringSetPreferencesKey("excluded_income_months")] = setOf("2026_01")
                prefs[stringSetPreferencesKey("excluded_expense_months")] = setOf("2026_02")
                prefs[booleanPreferencesKey("app_lock_enabled")] = true
                prefs[booleanPreferencesKey("privacy_mode_enabled")] = true
                prefs[booleanPreferencesKey("daily_report_enabled")] = true
                prefs[intPreferencesKey("daily_report_hour")] = 21
                prefs[intPreferencesKey("daily_report_minute")] = 45
                prefs[booleanPreferencesKey("weekly_summary_enabled")] = true
                prefs[intPreferencesKey("weekly_report_day")] = 1
                prefs[intPreferencesKey("weekly_report_hour")] = 10
                prefs[intPreferencesKey("weekly_report_minute")] = 30
                prefs[booleanPreferencesKey("monthly_summary_enabled")] = true
                prefs[intPreferencesKey("monthly_report_day")] = 28
                prefs[intPreferencesKey("monthly_report_hour")] = 18
                prefs[intPreferencesKey("monthly_report_minute")] = 0
                prefs[booleanPreferencesKey("autocapture_notification_enabled")] = true
                prefs[booleanPreferencesKey("unknown_transaction_popup_enabled")] = true
                prefs[booleanPreferencesKey("sms_ingestion_enabled")] = false
                prefs[stringPreferencesKey("profile_picture_uri")] = picFile.absolutePath
            }

            val jsonString = DataExportService.exportToJsonString(context)
            assertNotNull(jsonString)
            val backupData = Json.decodeFromString<AppDataBackup>(jsonString!!)
            assertEquals(1, backupData.deletedSmsHashes.size)
            assertEquals("deleted_hash_abc", backupData.deletedSmsHashes.first().smsHash)
            assertEquals(1, backupData.mergeRecords.size)
            assertEquals("group_abc", backupData.mergeRecords.first().mergeGroupId)
            assertEquals("Prajwal", backupData.userName)
            assertEquals("INR", backupData.homeCurrency)
            assertEquals(60000f, backupData.overallBudget)
            assertEquals("DARK", backupData.selectedAppTheme)
            assertEquals("CARDS_ORDER", backupData.dashboardCardOrder)
            assertEquals("{\"enabled\":true}", backupData.travelModeSettings)
            assertEquals(123456789L, backupData.smsScanStartDate)
            assertEquals(setOf("sugg_1"), backupData.dismissedMergeSuggestions)
            assertEquals(setOf("2026_01"), backupData.excludedIncomeMonths)
            assertEquals(setOf("2026_02"), backupData.excludedExpenseMonths)
            assertEquals(true, backupData.appLockEnabled)
            assertEquals(true, backupData.privacyModeEnabled)
            assertEquals(true, backupData.dailyReportEnabled)
            assertEquals(21, backupData.dailyReportHour)
            assertEquals(45, backupData.dailyReportMinute)
            assertEquals(true, backupData.weeklySummaryEnabled)
            assertEquals(1, backupData.weeklyReportDay)
            assertEquals(10, backupData.weeklyReportHour)
            assertEquals(30, backupData.weeklyReportMinute)
            assertEquals(true, backupData.monthlySummaryEnabled)
            assertEquals(28, backupData.monthlyReportDay)
            assertEquals(18, backupData.monthlyReportHour)
            assertEquals(0, backupData.monthlyReportMinute)
            assertEquals(true, backupData.autocaptureNotificationEnabled)
            assertEquals(true, backupData.unknownTransactionPopupEnabled)
            assertEquals(false, backupData.smsIngestionEnabled)
            assertNotNull(backupData.profilePictureBase64)
            assertEquals(Base64.encodeToString("image_bytes_for_testing".toByteArray(), Base64.NO_WRAP), backupData.profilePictureBase64)
        }

    @Test
    fun `exportToJsonString exports userName and historic overall budgets`() =
        runTest {
            setupMockData()
            context.financeSettingsDataStore.edit { prefs ->
                prefs[stringPreferencesKey("user_name")] = "Prajwal"
                prefs[stringPreferencesKey("home_currency_code")] = "INR"
                prefs[floatPreferencesKey("overall_budget_2026_08")] = 50000f
                prefs[floatPreferencesKey("overall_budget_2026_09")] = 60000f
            }

            val jsonString = DataExportService.exportToJsonString(context)
            assertNotNull(jsonString)
            val backupData = Json.decodeFromString<AppDataBackup>(jsonString!!)
            assertEquals("Prajwal", backupData.userName)
            assertEquals("INR", backupData.homeCurrency)
            assertEquals(2, backupData.overallBudgets.size)
            assertEquals(50000f, backupData.overallBudgets["2026_08"])
            assertEquals(60000f, backupData.overallBudgets["2026_09"])
        }

    @Test
    fun `createBackupSnapshot creates a compressed file`() =
        runTest {
            // Arrange
            setupMockData()
            val snapshotFile = DataExportService.getSnapshotFile(context)
            if (snapshotFile.exists()) snapshotFile.delete()

            // Act
            val success = DataExportService.createBackupSnapshot(context)

            // Assert
            assertTrue("Snapshot creation should be successful", success)
            assertTrue("Snapshot file should exist", snapshotFile.exists())
            assertTrue("Snapshot file should not be empty", snapshotFile.length() > 0)
            val tempFile = File(context.filesDir, "${DataExportService.SNAPSHOT_FILE_NAME}.tmp")
            assertFalse("Temporary snapshot file should not exist after successful creation", tempFile.exists())

            // Verify content by decompressing and checking multiple entities
            val jsonString = GZIPInputStream(snapshotFile.inputStream()).bufferedReader().use { it.readText() }
            val backupData = Json.decodeFromString<AppDataBackup>(jsonString)
            assertEquals(1, backupData.transactions.size)
            assertEquals("Test Tx", backupData.transactions.first().description)
            assertEquals(1, backupData.accounts.size)
            assertEquals("Test Acc", backupData.accounts.first().name)
            assertEquals(1, backupData.categories.size)
            assertEquals("Test Cat", backupData.categories.first().name)
            assertEquals(1, backupData.tags.size)
            assertEquals("Test Tag", backupData.tags.first().name)
            assertEquals(1, backupData.goals.size)
            assertEquals("Test Goal", backupData.goals.first().name)
            assertEquals(1, backupData.trips.size)
            assertEquals("Test Trip", backupData.trips.first().name)
        }

    @Test
    fun `restoreFromBackupSnapshot restores data and deletes file`() =
        runTest {
            // Arrange
            // 1. Create a dummy backup data and JSON string
            val backupData =
                AppDataBackup(
                    transactions =
                        listOf(
                            Transaction(
                                id = 5,
                                description = "Restored Tx",
                                amount = 555.0,
                                date = 1L,
                                accountId = 1,
                                categoryId = 1,
                                notes = null,
                            ),
                        ),
                    accounts = listOf(Account(id = 1, name = "Restored Acc", type = "Bank")),
                    categories = listOf(Category(id = 1, name = "Restored Cat", iconKey = "icon", colorKey = "color")),
                    tags = listOf(Tag(id = 1, name = "Restored Tag")),
                    transactionTagCrossRefs = listOf(TransactionTagCrossRef(5, 1)),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                    splitTransactions = emptyList(),
                    customSmsRules = emptyList(),
                    merchantRenameRules = emptyList(),
                    merchantCategoryMappings = emptyList(),
                    ignoreRules = emptyList(),
                    smsParseTemplates = emptyList(),
                    goals = emptyList(),
                    goalTransactionLinks = emptyList(),
                    trips = emptyList(),
                    accountAliases = emptyList(),
                )
            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)

            // 2. Create the compressed snapshot file for the test
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray())
                }
            }
            assertTrue("Test setup failed: Snapshot file should exist before restore", snapshotFile.exists())

            // 3. Mock the clear and insert calls (relaxed mocks will accept any args)
            coJustRun { splitTransactionDao.deleteAll() }
            coJustRun { transactionWriteDao.deleteAll() }
            coJustRun { tagDao.deleteAll() }
            coJustRun { accountDao.deleteAll() }
            coJustRun { categoryDao.deleteAll() }
            coJustRun { budgetDao.deleteAll() }
            coJustRun { merchantMappingDao.deleteAll() }
            coJustRun {
                goalDao.deleteAll()
                goalTransactionLinkDao.deleteAll()
            }
            coJustRun { goalTransactionLinkDao.deleteAll() }
            coJustRun { tripDao.deleteAll() }
            coJustRun { accountAliasDao.deleteAll() }
            coJustRun { customSmsRuleDao.deleteAll() }
            coJustRun { merchantRenameRuleDao.deleteAll() }
            coJustRun { merchantCategoryMappingDao.deleteAll() }
            coJustRun { ignoreRuleDao.deleteAll() }
            coJustRun { smsParseTemplateDao.deleteAll() }
            coJustRun { recurringPatternDao.deleteAll() }

            coJustRun { accountDao.insertAll(any()) }
            coJustRun { categoryDao.insertAll(any()) }
            coJustRun { tagDao.insertAll(any()) }
            coJustRun { transactionWriteDao.insertAll(any()) }
            coJustRun { transactionWriteDao.addTagsToTransaction(any()) }

            // Act
            val success = DataExportService.restoreFromBackupSnapshot(context)

            // Assert
            assertTrue("Restore should be successful", success)
            assertFalse("Snapshot file should be deleted after successful restore", snapshotFile.exists())

            coVerifyOrder {
                mergeRecordDao.deleteAll()
                goalTransactionLinkDao.deleteAll()
                splitTransactionDao.deleteAll()
                transactionWriteDao.deleteAll()
                tripDao.deleteAll()
                goalDao.deleteAll()
                accountAliasDao.deleteAll()
                tagDao.deleteAll()
                accountDao.deleteAll()
                categoryDao.deleteAll()
                budgetDao.deleteAll()
                merchantMappingDao.deleteAll()
                customSmsRuleDao.deleteAll()
                merchantRenameRuleDao.deleteAll()
                merchantCategoryMappingDao.deleteAll()
                ignoreRuleDao.deleteAll()
                smsParseTemplateDao.deleteAll()
                recurringPatternDao.deleteAll()
                deletedSmsHashDao.deleteAll()
            }

            coVerify { accountDao.insertAll(backupData.accounts) }
            coVerify { categoryDao.insertAll(backupData.categories) }
            coVerify { tagDao.insertAll(backupData.tags) }
            coVerify { transactionWriteDao.insertAll(backupData.transactions) }
            coVerify { transactionWriteDao.addTagsToTransaction(backupData.transactionTagCrossRefs) }
        }

    @Test
    fun `restoreFromBackupSnapshot restores all user preferences and profile picture`() =
        runTest {
            val fakeImageData = "avatar_test_bytes".toByteArray()
            val base64Image = Base64.encodeToString(fakeImageData, Base64.NO_WRAP)

            val backupData =
                AppDataBackup(
                    transactions =
                        listOf(
                            Transaction(id = 5, description = "Restored Tx", amount = 555.0, date = 1L, accountId = 1, categoryId = 1, notes = null)
                        ),
                    accounts = listOf(Account(id = 1, name = "Restored Acc", type = "Bank")),
                    categories = listOf(Category(id = 1, name = "Restored Cat", iconKey = "icon", colorKey = "color")),
                    tags = emptyList(),
                    transactionTagCrossRefs = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                    splitTransactions = emptyList(),
                    customSmsRules = emptyList(),
                    merchantRenameRules = emptyList(),
                    merchantCategoryMappings = emptyList(),
                    ignoreRules = emptyList(),
                    smsParseTemplates = emptyList(),
                    goals = emptyList(),
                    goalTransactionLinks = emptyList(),
                    trips = emptyList(),
                    accountAliases = emptyList(),
                    deletedSmsHashes = listOf(DeletedSmsHash(smsHash = "deleted_hash_xyz")),
                    mergeRecords =
                        listOf(
                            MergeRecord(
                                id = 1,
                                parentTxnId = 5,
                                mergedAt = 1000L,
                                mergeGroupId = "group_xyz",
                                mergeType = MergeType.MANUAL,
                                originalParentAmount = 100.0,
                                originalParentDate = 1000L,
                                originalParentNotes = "Notes",
                                childDescription = "Child Tx",
                                childAmount = 50.0,
                                childDate = 1000L,
                                childAccountId = 1,
                                childCategoryId = 1,
                                childNotes = null,
                            )
                        ),
                    userName = "Restored Name",
                    homeCurrency = "EUR",
                    overallBudgets = mapOf("2026_09" to 55000f),
                    selectedAppTheme = "LIGHT",
                    dashboardCardOrder = "CARDS_2",
                    travelModeSettings = "{\"enabled\":false}",
                    smsScanStartDate = 777L,
                    dismissedMergeSuggestions = setOf("sugg_restore"),
                    excludedIncomeMonths = setOf("2026_05"),
                    excludedExpenseMonths = setOf("2026_06"),
                    appLockEnabled = false,
                    privacyModeEnabled = false,
                    dailyReportEnabled = false,
                    dailyReportHour = 8,
                    dailyReportMinute = 0,
                    weeklySummaryEnabled = false,
                    weeklyReportDay = 2,
                    weeklyReportHour = 9,
                    weeklyReportMinute = 15,
                    monthlySummaryEnabled = false,
                    monthlyReportDay = 1,
                    monthlyReportHour = 12,
                    monthlyReportMinute = 45,
                    autocaptureNotificationEnabled = false,
                    unknownTransactionPopupEnabled = false,
                    smsIngestionEnabled = false,
                    profilePictureBase64 = base64Image,
                )

            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray())
                }
            }

            val success = DataExportService.restoreFromBackupSnapshot(context)
            assertTrue("Restore should succeed", success)

            coVerify { deletedSmsHashDao.insertAll(match { it.size == 1 && it.first().smsHash == "deleted_hash_xyz" }) }
            coVerify { mergeRecordDao.insertAll(match { it.size == 1 && it.first().mergeGroupId == "group_xyz" }) }

            val prefs = context.financeSettingsDataStore.data.first()
            assertEquals("Restored Name", prefs[stringPreferencesKey("user_name")])
            assertEquals("EUR", prefs[stringPreferencesKey("home_currency_code")])
            assertEquals(55000f, prefs[floatPreferencesKey("overall_budget_2026_09")])
            assertEquals("LIGHT", prefs[stringPreferencesKey("selected_app_theme")])
            assertEquals("CARDS_2", prefs[stringPreferencesKey("dashboard_card_order")])
            assertEquals("{\"enabled\":false}", prefs[stringPreferencesKey("travel_mode_settings")])
            assertEquals(777L, prefs[longPreferencesKey("sms_scan_start_date")])
            assertEquals(setOf("sugg_restore"), prefs[stringSetPreferencesKey("dismissed_merge_suggestions")])
            assertEquals(setOf("2026_05"), prefs[stringSetPreferencesKey("excluded_income_months")])
            assertEquals(setOf("2026_06"), prefs[stringSetPreferencesKey("excluded_expense_months")])
            assertEquals(false, prefs[booleanPreferencesKey("app_lock_enabled")])
            assertEquals(false, prefs[booleanPreferencesKey("privacy_mode_enabled")])
            assertEquals(false, prefs[booleanPreferencesKey("daily_report_enabled")])
            assertEquals(8, prefs[intPreferencesKey("daily_report_hour")])
            assertEquals(0, prefs[intPreferencesKey("daily_report_minute")])
            assertEquals(false, prefs[booleanPreferencesKey("weekly_summary_enabled")])
            assertEquals(2, prefs[intPreferencesKey("weekly_report_day")])
            assertEquals(9, prefs[intPreferencesKey("weekly_report_hour")])
            assertEquals(15, prefs[intPreferencesKey("weekly_report_minute")])
            assertEquals(false, prefs[booleanPreferencesKey("monthly_summary_enabled")])
            assertEquals(1, prefs[intPreferencesKey("monthly_report_day")])
            assertEquals(12, prefs[intPreferencesKey("monthly_report_hour")])
            assertEquals(45, prefs[intPreferencesKey("monthly_report_minute")])
            assertEquals(false, prefs[booleanPreferencesKey("autocapture_notification_enabled")])
            assertEquals(false, prefs[booleanPreferencesKey("unknown_transaction_popup_enabled")])
            assertEquals(false, prefs[booleanPreferencesKey("sms_ingestion_enabled")])

            val restoredPicUri = prefs[stringPreferencesKey("profile_picture_uri")]
            assertNotNull(restoredPicUri)
            val restoredPicFile = File(restoredPicUri!!)
            assertTrue(restoredPicFile.exists())
            assertEquals("avatar_test_bytes", restoredPicFile.readText())
        }

    @Test
    fun `restoreFromBackupSnapshot restores legacy overallBudget when overallBudgets is empty`() =
        runTest {
            val backupData =
                AppDataBackup(
                    transactions =
                        listOf(
                            Transaction(id = 6, description = "Legacy Tx", amount = 10.0, date = 1L, accountId = 1, categoryId = 1, notes = null)
                        ),
                    accounts = listOf(Account(id = 1, name = "Acc", type = "Bank")),
                    categories = listOf(Category(id = 1, name = "Cat", iconKey = "icon", colorKey = "color")),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                    overallBudget = 42000f,
                    overallBudgets = emptyMap(),
                )

            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray())
                }
            }

            val success = DataExportService.restoreFromBackupSnapshot(context)
            assertTrue("Restore should succeed", success)

            val prefs = context.financeSettingsDataStore.data.first()
            val cal = Calendar.getInstance()
            val currentKey = String.format(java.util.Locale.ROOT, "overall_budget_%d_%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
            assertEquals(42000f, prefs[floatPreferencesKey(currentKey)])
        }

    @Test
    fun `exportToJsonString ignores non-existent or oversized profile picture`() =
        runTest {
            setupMockData()
            context.financeSettingsDataStore.edit { prefs ->
                prefs[stringPreferencesKey("profile_picture_uri")] = "/path/to/nonexistent/pic.jpg"
            }

            val jsonString = DataExportService.exportToJsonString(context)
            assertNotNull(jsonString)
            val backupData = Json.decodeFromString<AppDataBackup>(jsonString!!)
            assertNull(backupData.profilePictureBase64)
        }

    @Test
    fun `restoreFromBackupSnapshot handles invalid profile picture base64 gracefully`() =
        runTest {
            val backupData =
                AppDataBackup(
                    transactions = listOf(Transaction(id = 7, description = "Tx", amount = 1.0, date = 1L, accountId = 1, categoryId = 1, notes = null)),
                    accounts = listOf(Account(id = 1, name = "Acc", type = "Bank")),
                    categories = listOf(Category(id = 1, name = "Cat", iconKey = "icon", colorKey = "color")),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                    profilePictureBase64 = "not_valid_base64_???",
                )

            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray())
                }
            }

            val success = DataExportService.restoreFromBackupSnapshot(context)
            assertTrue("Restore should succeed even if profile picture is corrupt", success)
        }

    @Test
    fun `restoreFromBackupSnapshot restores appLockEnabled when biometric authentication is supported`() =
        runTest {
            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                    appLockEnabled = true,
                )

            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray())
                }
            }

            val success = DataExportService.restoreFromBackupSnapshot(context)
            assertTrue("Restore should succeed", success)

            val prefs = context.financeSettingsDataStore.data.first()
            assertNotNull(prefs[booleanPreferencesKey("app_lock_enabled")])
        }

    @Test
    fun `restoreFromBackupSnapshot handles exception in canAuthenticateOnDevice gracefully`() =
        runTest {
            mockkStatic(androidx.biometric.BiometricManager::class)
            every { androidx.biometric.BiometricManager.from(any()) } throws RuntimeException("Biometric hardware fault")

            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                    appLockEnabled = true,
                )

            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray())
                }
            }

            val success = DataExportService.restoreFromBackupSnapshot(context)
            assertTrue("Restore should succeed", success)

            val prefs = context.financeSettingsDataStore.data.first()
            assertEquals(false, prefs[booleanPreferencesKey("app_lock_enabled")])

            unmockkStatic(androidx.biometric.BiometricManager::class)
        }

    @Test
    fun `restoreFromBackupSnapshot handles exception when restoring preferences fails`() =
        runTest {
            mockkStatic("io.pm.finlight.data.DataStoreExtensionsKt")
            every { any<android.content.Context>().financeSettingsDataStore } throws RuntimeException("DataStore unavailable")

            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                    userName = "Test Name",
                )

            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray())
                }
            }

            val success = DataExportService.restoreFromBackupSnapshot(context)
            assertTrue("Restore should succeed even if preferences fail", success)

            unmockkStatic("io.pm.finlight.data.DataStoreExtensionsKt")
        }

    @Test
    fun `restoreFromBackupSnapshot handles profile picture write failure gracefully`() =
        runTest {
            val profileDir = File(context.filesDir, "profile")
            profileDir.deleteRecursively()
            profileDir.createNewFile()

            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                    profilePictureBase64 = "YWJj",
                )

            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray())
                }
            }

            val success = DataExportService.restoreFromBackupSnapshot(context)
            assertTrue("Restore should succeed even if profile picture writing fails", success)
            profileDir.delete()
        }

    @Test
    fun `restoreFromBackupSnapshot inserts recurring patterns when present`() =
        runTest {
            // Arrange
            val pattern =
                RecurringPattern(
                    smsSignature = "sig_abc",
                    description = "Netflix",
                    amount = 199.0,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = null,
                    occurrences = 3,
                    firstSeen = 1000L,
                    lastSeen = 2000L,
                )
            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                    recurringPatterns = listOf(pattern),
                )
            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)

            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray())
                }
            }

            coJustRun { splitTransactionDao.deleteAll() }
            coJustRun { transactionWriteDao.deleteAll() }
            coJustRun { tagDao.deleteAll() }
            coJustRun { accountDao.deleteAll() }
            coJustRun { categoryDao.deleteAll() }
            coJustRun { budgetDao.deleteAll() }
            coJustRun { merchantMappingDao.deleteAll() }
            coJustRun {
                goalDao.deleteAll()
                goalTransactionLinkDao.deleteAll()
            }
            coJustRun { goalTransactionLinkDao.deleteAll() }
            coJustRun { tripDao.deleteAll() }
            coJustRun { accountAliasDao.deleteAll() }
            coJustRun { customSmsRuleDao.deleteAll() }
            coJustRun { merchantRenameRuleDao.deleteAll() }
            coJustRun { merchantCategoryMappingDao.deleteAll() }
            coJustRun { ignoreRuleDao.deleteAll() }
            coJustRun { smsParseTemplateDao.deleteAll() }
            coJustRun { recurringPatternDao.deleteAll() }
            coJustRun { recurringPatternDao.insert(any()) }

            // Act
            val success = DataExportService.restoreFromBackupSnapshot(context)

            // Assert
            assertTrue("Restore should succeed", success)
            coVerify(exactly = 1) { recurringPatternDao.insert(pattern) }
        }

    @Test
    fun `restoreFromBackupSnapshot returns false if no file exists`() =
        runTest {
            // Arrange
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            if (snapshotFile.exists()) snapshotFile.delete()

            // Act
            val success = DataExportService.restoreFromBackupSnapshot(context)

            // Assert
            assertFalse("Restore should fail if no snapshot file exists", success)
        }

    @Test
    fun `createBackupSnapshot overwrites existing snapshot file atomically`() =
        runTest {
            setupMockData()
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            val tempFile = File(context.filesDir, "backup_snapshot.gz.tmp")
            snapshotFile.writeText("pre-existing old snapshot content")

            val success = DataExportService.createBackupSnapshot(context)

            assertTrue("Snapshot creation should be successful", success)
            assertTrue("Snapshot file should exist", snapshotFile.exists())
            assertFalse("Temporary snapshot file should not exist", tempFile.exists())

            // Verify content is fresh gzipped JSON
            val jsonString = GZIPInputStream(snapshotFile.inputStream()).bufferedReader().use { it.readText() }
            val backupData = Json.decodeFromString<AppDataBackup>(jsonString)
            assertEquals("Test Tx", backupData.transactions.first().description)
        }

    @Test
    fun `createBackupSnapshot cleans up temp file when exception occurs`() =
        runTest {
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            val tempFile = File(context.filesDir, "backup_snapshot.gz.tmp")
            if (snapshotFile.exists()) snapshotFile.delete()
            tempFile.writeText("unfinalized garbage bytes in temp file")
            assertTrue("Pre-condition: temp file exists before error", tempFile.exists())

            coEvery { transactionQueryDao.getAllTransactionsSimple() } throws RuntimeException("DB error during snapshot")

            val success = DataExportService.createBackupSnapshot(context)

            assertFalse("Snapshot creation should return false on error", success)
            assertFalse("Snapshot file should not be created on error", snapshotFile.exists())
            assertFalse("Temporary file should be cleaned up on error", tempFile.exists())
        }

    @Test
    fun `createBackupSnapshot cleans up temp file when serialization exception occurs during streaming`() =
        runTest {
            setupMockData()
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            val tempFile = File(context.filesDir, "backup_snapshot.gz.tmp")
            if (snapshotFile.exists()) snapshotFile.delete()
            if (tempFile.exists()) tempFile.delete()

            // Return a transaction with NaN amount to cause SerializationException during json.encodeToStream
            coEvery {
                transactionQueryDao.getAllTransactionsSimple()
            } returns flowOf(listOf(Transaction(id = 1, description = "NaN Tx", amount = Double.NaN, date = 1L, accountId = 1, categoryId = 1, notes = null)))

            val success = DataExportService.createBackupSnapshot(context)

            assertFalse("Snapshot creation should fail on serialization error", success)
            assertFalse("Snapshot file should not exist on serialization error", snapshotFile.exists())
            assertFalse("Temporary file should be cleaned up on serialization error", tempFile.exists())
        }

    @Test
    fun `createBackupSnapshot propagates CancellationException and cleans up temp file`() =
        runTest {
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            val tempFile = File(context.filesDir, "backup_snapshot.gz.tmp")
            if (snapshotFile.exists()) snapshotFile.delete()
            tempFile.writeText("partial snapshot content before cancellation")
            assertTrue("Pre-condition: temp file exists before cancellation", tempFile.exists())

            coEvery { transactionQueryDao.getAllTransactionsSimple() } throws CancellationException("Snapshot cancelled")

            assertFailsWith<CancellationException> {
                DataExportService.createBackupSnapshot(context)
            }

            assertFalse("Snapshot file should not be created on cancellation", snapshotFile.exists())
            assertFalse("Temporary file should be cleaned up on cancellation", tempFile.exists())
        }

    @Test
    fun `concurrent createBackupSnapshot invocations execute safely without corrupting files`() =
        runTest {
            setupMockData()
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            val tempFile = File(context.filesDir, "backup_snapshot.gz.tmp")

            val results =
                (1..5).map {
                    async {
                        DataExportService.createBackupSnapshot(context)
                    }
                }.awaitAll()

            assertTrue("All concurrent snapshot creations should succeed", results.all { it })
            assertTrue("Snapshot file should exist after concurrent writes", snapshotFile.exists())
            assertFalse("Temporary file should not exist after concurrent writes", tempFile.exists())

            val jsonString = GZIPInputStream(snapshotFile.inputStream()).bufferedReader().use { it.readText() }
            val restoredData = Json.decodeFromString<AppDataBackup>(jsonString)
            assertEquals("Test Tx", restoredData.transactions.first().description)
            snapshotFile.delete()
        }

    @Test
    fun `createBackupSnapshot returns false when destination is an undeletable directory`() =
        runTest {
            setupMockData()
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            val tempFile = File(context.filesDir, "backup_snapshot.gz.tmp")
            if (snapshotFile.exists()) snapshotFile.delete()
            if (tempFile.exists()) tempFile.delete()

            // Create non-empty directory at snapshot destination so delete() fails on POSIX
            snapshotFile.mkdir()
            val childFile = File(snapshotFile, "child_file")
            childFile.createNewFile()

            try {
                val success = DataExportService.createBackupSnapshot(context)
                assertFalse("createBackupSnapshot should return false when destination is an undeletable directory", success)
                assertFalse("temp file should be deleted on failure", tempFile.exists())
            } finally {
                childFile.delete()
                snapshotFile.delete()
            }
        }

    @Test
    fun `createBackupSnapshot recovers when snapshot destination is initially an empty directory`() =
        runTest {
            setupMockData()
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            val tempFile = File(context.filesDir, "backup_snapshot.gz.tmp")
            if (snapshotFile.exists()) snapshotFile.delete()
            if (tempFile.exists()) tempFile.delete()

            // Create empty directory at snapshot destination
            snapshotFile.mkdir()
            assertTrue("Pre-condition: snapshot destination is an empty directory", snapshotFile.isDirectory)

            try {
                val success = DataExportService.createBackupSnapshot(context)
                assertTrue("createBackupSnapshot should recover and succeed after deleting empty directory", success)
                assertTrue("Snapshot file should exist as a regular file", snapshotFile.isFile)
                assertFalse("temp file should be cleaned up", tempFile.exists())
            } finally {
                snapshotFile.delete()
            }
        }

    @Test
    fun `createBackupSnapshot and restoreFromBackupSnapshot maintain 100 percent data fidelity across all entities`() =
        runTest {
            setupMockData()
            val recurringPattern =
                RecurringPattern(
                    smsSignature = "sig_abc",
                    description = "Netflix",
                    amount = 15.99,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = null,
                    occurrences = 3,
                    firstSeen = 1000L,
                    lastSeen = 2000L,
                )
            val deletedHash = DeletedSmsHash(smsHash = "deleted_hash_123")
            val mergeRecord =
                MergeRecord(
                    id = 1,
                    parentTxnId = 1,
                    originalParentAmount = 100.0,
                    originalParentDate = 1000L,
                    originalParentNotes = null,
                    childDescription = "Child Tx",
                    childAmount = 50.0,
                    childDate = 1000L,
                    childAccountId = 1,
                    childCategoryId = 1,
                )
            coEvery { recurringPatternDao.getAllPatterns() } returns listOf(recurringPattern)
            coEvery { deletedSmsHashDao.getAll() } returns listOf(deletedHash)
            coEvery { mergeRecordDao.getAll() } returns listOf(mergeRecord)

            // Setup mocks for restore
            coJustRun { splitTransactionDao.deleteAll() }
            coJustRun { transactionWriteDao.deleteAll() }
            coJustRun { tagDao.deleteAll() }
            coJustRun { accountDao.deleteAll() }
            coJustRun { categoryDao.deleteAll() }
            coJustRun { budgetDao.deleteAll() }
            coJustRun { merchantMappingDao.deleteAll() }
            coJustRun { goalDao.deleteAll() }
            coJustRun { goalTransactionLinkDao.deleteAll() }
            coJustRun { tripDao.deleteAll() }
            coJustRun { accountAliasDao.deleteAll() }
            coJustRun { customSmsRuleDao.deleteAll() }
            coJustRun { merchantRenameRuleDao.deleteAll() }
            coJustRun { merchantCategoryMappingDao.deleteAll() }
            coJustRun { ignoreRuleDao.deleteAll() }
            coJustRun { smsParseTemplateDao.deleteAll() }
            coJustRun { recurringPatternDao.deleteAll() }
            coJustRun { deletedSmsHashDao.deleteAll() }
            coJustRun { mergeRecordDao.deleteAll() }

            coJustRun { accountDao.insertAll(any()) }
            coJustRun { categoryDao.insertAll(any()) }
            coJustRun { budgetDao.insertAll(any()) }
            coJustRun { merchantMappingDao.insertAll(any()) }
            coJustRun { tagDao.insertAll(any()) }
            coJustRun { goalDao.insertAll(any()) }
            coJustRun { goalTransactionLinkDao.insertAll(any()) }
            coJustRun { tripDao.insertAll(any()) }
            coJustRun { accountAliasDao.insertAll(any()) }
            coJustRun { transactionWriteDao.insertAll(any()) }
            coJustRun { splitTransactionDao.insertAll(any()) }
            coJustRun { transactionWriteDao.addTagsToTransaction(any()) }
            coJustRun { customSmsRuleDao.insertAll(any()) }
            coJustRun { merchantRenameRuleDao.insertAll(any()) }
            coJustRun { merchantCategoryMappingDao.insertAll(any()) }
            coJustRun { ignoreRuleDao.insertAll(any()) }
            coJustRun { smsParseTemplateDao.insertAll(any()) }
            coJustRun { recurringPatternDao.insert(any()) }
            coJustRun { deletedSmsHashDao.insertAll(any()) }
            coJustRun { mergeRecordDao.insertAll(any()) }

            // 1. Create snapshot using streaming
            val createSuccess = DataExportService.createBackupSnapshot(context)
            assertTrue("Snapshot creation should succeed", createSuccess)

            // 2. Restore snapshot using streaming
            val restoreSuccess = DataExportService.restoreFromBackupSnapshot(context)
            assertTrue("Restore should succeed", restoreSuccess)

            // 3. Verify all entities restored
            coVerify { transactionWriteDao.insertAll(match { it.size == 1 && it[0].description == "Test Tx" }) }
            coVerify { accountDao.insertAll(match { it.size == 1 && it[0].name == "Test Acc" }) }
            coVerify { categoryDao.insertAll(match { it.size == 1 && it[0].name == "Test Cat" }) }
            coVerify { budgetDao.insertAll(match { it.size == 1 && it[0].amount == 500.0 }) }
            coVerify { merchantMappingDao.insertAll(match { it.size == 1 && it[0].merchantName == "Test Merchant" }) }
            coVerify { splitTransactionDao.insertAll(match { it.size == 1 && it[0].amount == 50.0 }) }
            coVerify { customSmsRuleDao.insertAll(match { it.size == 1 && it[0].triggerPhrase == "test" }) }
            coVerify { merchantRenameRuleDao.insertAll(match { it.size == 1 && it[0].newName == "New" }) }
            coVerify { merchantCategoryMappingDao.insertAll(match { it.size == 1 && it[0].parsedName == "Old" }) }
            coVerify { ignoreRuleDao.insertAll(match { it.size == 1 && it[0].pattern == "ignore" }) }
            coVerify { smsParseTemplateDao.insertAll(match { it.size == 1 && it[0].correctedMerchantName == "merchant" }) }
            coVerify { tagDao.insertAll(match { it.size == 1 && it[0].name == "Test Tag" }) }
            coVerify { transactionWriteDao.addTagsToTransaction(match { it.size == 1 && it[0].transactionId == 1 }) }
            coVerify { goalDao.insertAll(match { it.size == 1 && it[0].name == "Test Goal" }) }
            coVerify { tripDao.insertAll(any()) }
            coVerify { accountAliasDao.insertAll(any()) }
            coVerify { recurringPatternDao.insert(recurringPattern) }
            coVerify { deletedSmsHashDao.insertAll(listOf(deletedHash)) }
            coVerify { mergeRecordDao.insertAll(listOf(mergeRecord)) }
        }

    @Test
    fun `restoreFromBackupSnapshot successfully restores legacy gzip snapshot file`() =
        runTest {
            // Legacy snapshot created with byte array in-memory serialization
            val backupData =
                AppDataBackup(
                    transactions =
                        listOf(
                            Transaction(id = 99, description = "Legacy Tx", amount = 99.0, date = 1L, accountId = 1, categoryId = 1, notes = null),
                        ),
                    accounts = listOf(Account(id = 1, name = "Legacy Acc", type = "Bank")),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                )
            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(jsonString.toByteArray(Charsets.UTF_8))
                }
            }

            coJustRun { splitTransactionDao.deleteAll() }
            coJustRun { transactionWriteDao.deleteAll() }
            coJustRun { tagDao.deleteAll() }
            coJustRun { accountDao.deleteAll() }
            coJustRun { categoryDao.deleteAll() }
            coJustRun { budgetDao.deleteAll() }
            coJustRun { merchantMappingDao.deleteAll() }
            coJustRun { goalDao.deleteAll() }
            coJustRun { goalTransactionLinkDao.deleteAll() }
            coJustRun { tripDao.deleteAll() }
            coJustRun { accountAliasDao.deleteAll() }
            coJustRun { customSmsRuleDao.deleteAll() }
            coJustRun { merchantRenameRuleDao.deleteAll() }
            coJustRun { merchantCategoryMappingDao.deleteAll() }
            coJustRun { ignoreRuleDao.deleteAll() }
            coJustRun { smsParseTemplateDao.deleteAll() }
            coJustRun { recurringPatternDao.deleteAll() }
            coJustRun { deletedSmsHashDao.deleteAll() }
            coJustRun { mergeRecordDao.deleteAll() }

            coJustRun { accountDao.insertAll(any()) }
            coJustRun { transactionWriteDao.insertAll(any()) }

            val success = DataExportService.restoreFromBackupSnapshot(context)

            assertTrue("Restore of legacy snapshot should succeed", success)
            assertFalse("Snapshot file should be deleted upon success", snapshotFile.exists())
            coVerify { transactionWriteDao.insertAll(match { it[0].description == "Legacy Tx" }) }
        }

    @Test
    fun `restoreFromBackupSnapshot handles corrupted gzip file gracefully and deletes it`() =
        runTest {
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            snapshotFile.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06))

            val success = DataExportService.restoreFromBackupSnapshot(context)

            assertFalse("Restore should fail on corrupted snapshot file", success)
            assertFalse("Corrupted snapshot file should be deleted", snapshotFile.exists())
        }

    @Test
    fun `restoreFromBackupSnapshot handles database insertion failure gracefully`() =
        runTest {
            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                )
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(Json.encodeToString(AppDataBackup.serializer(), backupData).toByteArray())
                }
            }

            coEvery { splitTransactionDao.deleteAll() } throws RuntimeException("DB disk full")

            val success = DataExportService.restoreFromBackupSnapshot(context)

            assertFalse("Restore should fail when DB operations fail", success)
        }

    @Test
    fun `restoreFromBackupSnapshot succeeds even if snapshot file deletion fails`() =
        runTest {
            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                )
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(Json.encodeToString(AppDataBackup.serializer(), backupData).toByteArray())
                }
            }

            coJustRun { splitTransactionDao.deleteAll() }
            coJustRun { transactionWriteDao.deleteAll() }
            coJustRun { tagDao.deleteAll() }
            coJustRun { accountDao.deleteAll() }
            coJustRun { categoryDao.deleteAll() }
            coJustRun { budgetDao.deleteAll() }
            coJustRun { merchantMappingDao.deleteAll() }
            coJustRun { goalDao.deleteAll() }
            coJustRun { goalTransactionLinkDao.deleteAll() }
            coJustRun { tripDao.deleteAll() }
            coJustRun { accountAliasDao.deleteAll() }
            coJustRun { customSmsRuleDao.deleteAll() }
            coJustRun { merchantRenameRuleDao.deleteAll() }
            coJustRun { merchantCategoryMappingDao.deleteAll() }
            coJustRun { ignoreRuleDao.deleteAll() }
            coJustRun { smsParseTemplateDao.deleteAll() }
            coJustRun { recurringPatternDao.deleteAll() }
            coJustRun { deletedSmsHashDao.deleteAll() }
            coJustRun { mergeRecordDao.deleteAll() }

            try {
                context.filesDir.setWritable(false)
                val success = DataExportService.restoreFromBackupSnapshot(context)
                assertTrue("Restore should still report success even if file deletion fails", success)
            } finally {
                context.filesDir.setWritable(true)
                snapshotFile.delete()
            }
        }

    @Test
    fun `restoreFromBackupSnapshot logs warning when corrupted snapshot file deletion fails`() =
        runTest {
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            snapshotFile.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06))

            try {
                context.filesDir.setWritable(false)
                val success = DataExportService.restoreFromBackupSnapshot(context)
                assertFalse("Restore should fail on corrupted snapshot file", success)
                assertTrue("Snapshot file should still exist when deletion fails", snapshotFile.exists())
            } finally {
                context.filesDir.setWritable(true)
                snapshotFile.delete()
            }
        }

    @Test
    fun `restoreFromBackupSnapshot propagates CancellationException and does not delete snapshot file`() =
        runTest {
            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                )
            val snapshotFile = File(context.filesDir, "backup_snapshot.gz")
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzip ->
                    gzip.write(Json.encodeToString(AppDataBackup.serializer(), backupData).toByteArray())
                }
            }
            assertTrue("Pre-condition: snapshot file exists", snapshotFile.exists())

            coEvery { splitTransactionDao.deleteAll() } throws CancellationException("Restore cancelled")

            assertFailsWith<CancellationException> {
                DataExportService.restoreFromBackupSnapshot(context)
            }

            assertTrue("Snapshot file must not be deleted on coroutine cancellation", snapshotFile.exists())
            snapshotFile.delete()
        }

    // --- NEW: Test for regular transactions ---
    @Test
    fun `exportToCsvString handles regular transactions correctly`() =
        runTest {
            // Arrange
            val txId = 1
            val tagId = 1
            val transactionTime = 1672531200000L // 2023-01-01 00:00:00 GMT
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            val formattedDate = sdf.format(Date(transactionTime))

            val transaction =
                Transaction(
                    id = txId,
                    description = "Regular Coffee",
                    amount = 150.0,
                    date = transactionTime,
                    accountId = 1,
                    categoryId = 1,
                    notes = "Work expense",
                    // This is a regular transaction
                    isSplit = false,
                    transactionType = TransactionType.EXPENSE,
                    isExcluded = false,
                )
            val details =
                TransactionDetails(
                    transaction = transaction,
                    images = emptyList(),
                    accountName = "Savings",
                    categoryName = "Food",
                    categoryIconKey = "restaurant",
                    categoryColorKey = "red",
                    // This field isn't used by the exporter
                    tagNames = null,
                )
            val tags = listOf(Tag(id = tagId, name = "Work"))

            coEvery { transactionQueryDao.getAllTransactions() } returns flowOf(listOf(details))
            coEvery { transactionQueryDao.getTagsForTransactionSimple(txId) } returns tags
            // No need to mock splitTransactionDao as isSplit is false

            // Act
            val csvString = DataExportService.exportToCsvString(context)

            // Assert
            assertNotNull("CSV string should not be null", csvString)
            val lines = csvString!!.lines().filter { it.isNotBlank() }

            assertEquals("Should be 2 lines (header + 1 transaction)", 2, lines.size)
            assertEquals("Id,ParentId,Date,Description,Amount,Type,Category,Account,Notes,IsExcluded,Tags", lines[0])

            val dataRow = lines[1].split(',')
            assertEquals(11, dataRow.size)
            assertEquals(txId.toString(), dataRow[0])
            assertEquals("", dataRow[1]) // ParentId
            assertEquals(formattedDate, dataRow[2])
            assertEquals("Regular Coffee", dataRow[3])
            assertEquals("150.0", dataRow[4])
            assertEquals("expense", dataRow[5])
            assertEquals("Food", dataRow[6])
            assertEquals("Savings", dataRow[7])
            // --- FIX: Remove quotes. escapeCsvField only quotes for comma, newline, or double-quote ---
            assertEquals("Work expense", dataRow[8]) // Notes will NOT be quoted
            assertEquals("false", dataRow[9])
            assertEquals("Work", dataRow[10])
        }

    @Test
    fun `exportToCsvString handles split transactions correctly`() =
        runTest {
            // Arrange
            val parentTxId = 1
            val tagId1 = 10
            val tagId2 = 11
            val transactionTime = 1672531200000L // 2023-01-01 00:00:00 GMT
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            val formattedDate = sdf.format(Date(transactionTime))

            // 1. Parent Transaction Details
            val parentTransaction =
                Transaction(id = parentTxId, description = "Market Visit", amount = 150.0, date = transactionTime, accountId = 1, categoryId = null, notes = "Parent Note", isSplit = true, transactionType = TransactionType.EXPENSE, isExcluded = false)
            val parentDetails =
                TransactionDetails(
                    transaction = parentTransaction,
                    images = emptyList(),
                    accountName = "Savings",
                    // Is split
                    categoryName = null,
                    categoryIconKey = null,
                    categoryColorKey = null,
                    // This is what the GROUP_CONCAT in the DAO query would produce
                    tagNames = "Groceries|Weekend",
                )

            // 2. Split Transaction Details
            val splits =
                listOf(
                    SplitTransaction(id = 1, parentTransactionId = parentTxId, amount = 100.0, categoryId = 1, notes = "Vegetables"),
                    SplitTransaction(id = 2, parentTransactionId = parentTxId, amount = 50.0, categoryId = 2, notes = "Snacks"),
                )
            val splitDetails =
                listOf(
                    SplitTransactionDetails(splits[0], "Food", "restaurant", "red"),
                    SplitTransactionDetails(splits[1], "Shopping", "shopping_bag", "blue"),
                )

            // 3. Tags
            val tags =
                listOf(
                    Tag(id = tagId1, name = "Groceries"),
                    Tag(id = tagId2, name = "Weekend"),
                )

            // 4. Mock DAO calls
            coEvery { transactionQueryDao.getAllTransactions() } returns flowOf(listOf(parentDetails))
            coEvery { transactionQueryDao.getTagsForTransactionSimple(parentTxId) } returns tags
            coEvery { splitTransactionDao.getSplitsForParentSimple(parentTxId) } returns splitDetails

            // Act
            val csvString = DataExportService.exportToCsvString(context)

            // Assert
            assertNotNull("CSV string should not be null", csvString)
            val lines = csvString!!.lines().filter { it.isNotBlank() }

            assertEquals("Should be 4 lines (header + parent + 2 children)", 4, lines.size)

            // Header validation
            val header = lines[0].split(',')
            assertEquals(11, header.size)
            assertEquals("Tags", header[10])

            // Parent row validation
            val parentRow = lines[1].split(',')
            assertEquals(11, parentRow.size)
            // --- FIX: Use the formattedDate string for a stable comparison ---
            assertEquals(formattedDate, parentRow[2])
            // --- FIX: Remove quotes. escapeCsvField only quotes for comma, newline, or double-quote ---
            assertEquals("Groceries|Weekend", parentRow[10]) // Tags column will NOT be quoted

            // Child row 1 validation
            val childRow1 = lines[2].split(',')
            assertEquals(11, childRow1.size)
            assertEquals("", childRow1[10]) // Tags column should be present but empty

            // Child row 2 validation
            val childRow2 = lines[3].split(',')
            assertEquals(11, childRow2.size)
            assertEquals("", childRow2[10]) // Tags column should be present but empty
        }

    @Test
    fun `importDataFromJson successfully parses and imports backup from URI`() =
        runTest {
            val backupData =
                AppDataBackup(
                    transactions =
                        listOf(
                            Transaction(id = 1, description = "Test", amount = 100.0, date = 1000L, accountId = 1, categoryId = 1, notes = null)
                        ),
                    accounts = listOf(Account(id = 1, name = "Bank", type = "Savings")),
                    categories = listOf(Category(id = 1, name = "Food", iconKey = "food", colorKey = "red")),
                    tags = emptyList(),
                    transactionTagCrossRefs = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                )
            val jsonString = Json.encodeToString(AppDataBackup.serializer(), backupData)

            val tempFile = File(context.cacheDir, "test_import.json")
            tempFile.writeText(jsonString)
            val uri = android.net.Uri.fromFile(tempFile)

            coJustRun { splitTransactionDao.deleteAll() }
            coJustRun { transactionWriteDao.deleteAll() }
            coJustRun { tagDao.deleteAll() }
            coJustRun { accountDao.deleteAll() }
            coJustRun { categoryDao.deleteAll() }
            coJustRun { budgetDao.deleteAll() }
            coJustRun { merchantMappingDao.deleteAll() }
            coJustRun { goalDao.deleteAll() }
            coJustRun { goalTransactionLinkDao.deleteAll() }
            coJustRun { tripDao.deleteAll() }
            coJustRun { accountAliasDao.deleteAll() }
            coJustRun { customSmsRuleDao.deleteAll() }
            coJustRun { merchantRenameRuleDao.deleteAll() }
            coJustRun { merchantCategoryMappingDao.deleteAll() }
            coJustRun { ignoreRuleDao.deleteAll() }
            coJustRun { smsParseTemplateDao.deleteAll() }
            coJustRun { recurringPatternDao.deleteAll() }

            coJustRun { accountDao.insertAll(any()) }
            coJustRun { categoryDao.insertAll(any()) }
            coJustRun { budgetDao.insertAll(any()) }
            coJustRun { merchantMappingDao.insertAll(any()) }
            coJustRun { tagDao.insertAll(any()) }
            coJustRun { goalDao.insertAll(any()) }
            coJustRun { goalTransactionLinkDao.insertAll(any()) }
            coJustRun { tripDao.insertAll(any()) }
            coJustRun { accountAliasDao.insertAll(any()) }
            coJustRun { transactionWriteDao.insertAll(any()) }
            coJustRun { splitTransactionDao.insertAll(any()) }
            coJustRun { transactionWriteDao.addTagsToTransaction(any()) }
            coJustRun { customSmsRuleDao.insertAll(any()) }
            coJustRun { merchantRenameRuleDao.insertAll(any()) }
            coJustRun { merchantCategoryMappingDao.insertAll(any()) }
            coJustRun { ignoreRuleDao.insertAll(any()) }
            coJustRun { smsParseTemplateDao.insertAll(any()) }

            val result = DataExportService.importDataFromJson(context, uri)
            assertTrue("importDataFromJson should succeed with valid JSON file", result)
            tempFile.delete()
        }

    @Test
    fun `importDataFromJson returns false when file is empty or blank`() =
        runTest {
            val tempFile = File(context.cacheDir, "empty_import.json")
            tempFile.writeText("   ")
            val uri = android.net.Uri.fromFile(tempFile)

            val result = DataExportService.importDataFromJson(context, uri)
            assertFalse("importDataFromJson should return false for blank JSON", result)
            tempFile.delete()
        }

    @Test
    fun `importDataFromJson returns false when URI cannot be opened`() =
        runTest {
            val uri = android.net.Uri.parse("content://invalid/path/does_not_exist.json")
            val result = DataExportService.importDataFromJson(context, uri)
            assertFalse("importDataFromJson should return false for invalid content URI", result)
        }

    @Test
    fun `exportToCsvString handles transactions with null account notes and tags`() =
        runTest {
            val transaction =
                Transaction(
                    id = 10,
                    description = "Simple",
                    amount = 20.0,
                    date = 1000L,
                    transactionType = TransactionType.INCOME,
                    accountId = 1,
                    categoryId = null,
                    notes = null,
                    isExcluded = true
                )
            val details =
                TransactionDetails(
                    transaction = transaction,
                    images = emptyList(),
                    accountName = null,
                    categoryName = null,
                    categoryColorKey = null,
                    categoryIconKey = null,
                    tagNames = null
                )

            coEvery { transactionQueryDao.getAllTransactions() } returns flowOf(listOf(details))
            coEvery { transactionQueryDao.getTagsForTransactionSimple(10) } returns emptyList()

            val csv = DataExportService.exportToCsvString(context)
            assertNotNull(csv)
            assertTrue(csv!!.contains("N/A"))
            assertTrue(csv.contains("income"))
            assertTrue(csv.contains("true"))
        }

    private fun mockAllDaoImportOperations() {
        coJustRun { splitTransactionDao.deleteAll() }
        coJustRun { transactionWriteDao.deleteAll() }
        coJustRun { tagDao.deleteAll() }
        coJustRun { accountDao.deleteAll() }
        coJustRun { categoryDao.deleteAll() }
        coJustRun { budgetDao.deleteAll() }
        coJustRun { merchantMappingDao.deleteAll() }
        coJustRun { goalDao.deleteAll() }
        coJustRun { goalTransactionLinkDao.deleteAll() }
        coJustRun { tripDao.deleteAll() }
        coJustRun { accountAliasDao.deleteAll() }
        coJustRun { customSmsRuleDao.deleteAll() }
        coJustRun { merchantRenameRuleDao.deleteAll() }
        coJustRun { merchantCategoryMappingDao.deleteAll() }
        coJustRun { ignoreRuleDao.deleteAll() }
        coJustRun { smsParseTemplateDao.deleteAll() }
        coJustRun { recurringPatternDao.deleteAll() }

        coJustRun { accountDao.insertAll(any()) }
        coJustRun { categoryDao.insertAll(any()) }
        coJustRun { budgetDao.insertAll(any()) }
        coJustRun { merchantMappingDao.insertAll(any()) }
        coJustRun { tagDao.insertAll(any()) }
        coJustRun { goalDao.insertAll(any()) }
        coJustRun { goalTransactionLinkDao.insertAll(any()) }
        coJustRun { tripDao.insertAll(any()) }
        coJustRun { accountAliasDao.insertAll(any()) }
        coJustRun { transactionWriteDao.insertAll(any()) }
        coJustRun { splitTransactionDao.insertAll(any()) }
        coJustRun { transactionWriteDao.addTagsToTransaction(any()) }
        coJustRun { customSmsRuleDao.insertAll(any()) }
        coJustRun { merchantRenameRuleDao.insertAll(any()) }
        coJustRun { merchantCategoryMappingDao.insertAll(any()) }
        coJustRun { ignoreRuleDao.insertAll(any()) }
        coJustRun { smsParseTemplateDao.insertAll(any()) }
        coJustRun { recurringPatternDao.insert(any()) }
    }

    @Test
    fun `importDataFromJson successfully decodes legacy backup JSON with lowercase enum values`() =
        runTest {
            mockAllDaoImportOperations()
            val legacyJson =
                """
                {
                    "transactions": [
                        {
                            "id": 101,
                            "description": "Legacy Expense",
                            "amount": 150.0,
                            "date": 1700000000000,
                            "accountId": 1,
                            "categoryId": 1,
                            "notes": null,
                            "transactionType": "expense",
                            "status": "confirmed"
                        },
                        {
                            "id": 102,
                            "description": "Legacy Income",
                            "amount": 5000.0,
                            "date": 1700000001000,
                            "accountId": 1,
                            "categoryId": 2,
                            "notes": null,
                            "transactionType": "income",
                            "status": "pending"
                        },
                        {
                            "id": 103,
                            "description": "Legacy Transfer",
                            "amount": 200.0,
                            "date": 1700000002000,
                            "accountId": 1,
                            "categoryId": null,
                            "notes": null,
                            "transactionType": "transfer",
                            "status": "skipped"
                        }
                    ],
                    "accounts": [{"id": 1, "name": "Main Bank", "type": "Bank"}],
                    "categories": [{"id": 1, "name": "Food", "iconKey": "food", "colorKey": "green"}],
                    "budgets": [],
                    "merchantMappings": [],
                    "recurringPatterns": [
                        {
                            "smsSignature": "legacy_pattern_sig",
                            "description": "Legacy Subscription",
                            "amount": 99.0,
                            "transactionType": "expense",
                            "accountId": 1,
                            "categoryId": 1,
                            "occurrences": 3,
                            "firstSeen": 1700000000000,
                            "lastSeen": 1700000000000,
                            "isDismissed": false
                        }
                    ]
                }
                """.trimIndent()

            val tempFile = File(context.cacheDir, "legacy_backup.json")
            tempFile.writeText(legacyJson)
            val uri = android.net.Uri.fromFile(tempFile)

            val capturedTransactions = slot<List<Transaction>>()
            val capturedPatterns = slot<RecurringPattern>()
            coEvery { transactionWriteDao.insertAll(capture(capturedTransactions)) } just runs
            coEvery { recurringPatternDao.insert(capture(capturedPatterns)) } just runs

            val success = DataExportService.importDataFromJson(context, uri)
            assertTrue("Import of legacy JSON with lowercase enums should succeed", success)

            val txns = capturedTransactions.captured
            assertEquals(3, txns.size)

            assertEquals(TransactionType.EXPENSE, txns[0].transactionType)
            assertEquals(TransactionStatus.CONFIRMED, txns[0].status)

            assertEquals(TransactionType.INCOME, txns[1].transactionType)
            assertEquals(TransactionStatus.PENDING, txns[1].status)

            assertEquals(TransactionType.TRANSFER, txns[2].transactionType)
            assertEquals(TransactionStatus.SKIPPED, txns[2].status)

            assertEquals(TransactionType.EXPENSE, capturedPatterns.captured.transactionType)

            tempFile.delete()
        }

    @Test
    fun `importDataFromJson successfully decodes modern backup JSON with uppercase enum values`() =
        runTest {
            mockAllDaoImportOperations()
            val modernJson =
                """
                {
                    "transactions": [
                        {
                            "id": 201,
                            "description": "Modern Expense",
                            "amount": 250.0,
                            "date": 1700000000000,
                            "accountId": 1,
                            "categoryId": 1,
                            "notes": null,
                            "transactionType": "EXPENSE",
                            "status": "CONFIRMED"
                        }
                    ],
                    "accounts": [{"id": 1, "name": "Main Bank", "type": "Bank"}],
                    "categories": [{"id": 1, "name": "Food", "iconKey": "food", "colorKey": "green"}],
                    "budgets": [],
                    "merchantMappings": []
                }
                """.trimIndent()

            val tempFile = File(context.cacheDir, "modern_backup.json")
            tempFile.writeText(modernJson)
            val uri = android.net.Uri.fromFile(tempFile)

            val capturedTransactions = slot<List<Transaction>>()
            coEvery { transactionWriteDao.insertAll(capture(capturedTransactions)) } just runs

            val success = DataExportService.importDataFromJson(context, uri)
            assertTrue("Import of modern JSON with uppercase enums should succeed", success)

            val txns = capturedTransactions.captured
            assertEquals(1, txns.size)
            assertEquals(TransactionType.EXPENSE, txns[0].transactionType)
            assertEquals(TransactionStatus.CONFIRMED, txns[0].status)

            tempFile.delete()
        }

    @Test
    fun `exportToJson streams all data correctly to output stream`() =
        runTest {
            setupMockData()
            val outputStream = ByteArrayOutputStream()

            val success = DataExportService.exportToJson(context, outputStream)

            assertTrue("exportToJson should succeed", success)
            val jsonString = outputStream.toString("UTF-8")
            val backupData = Json.decodeFromString<AppDataBackup>(jsonString)
            assertEquals("Test Tx", backupData.transactions.first().description)
            assertEquals("Test Acc", backupData.accounts.first().name)
            assertEquals("Test Cat", backupData.categories.first().name)
        }

    @Test
    fun `exportToJson returns false and handles stream error gracefully`() =
        runTest {
            setupMockData()
            val failingStream =
                object : OutputStream() {
                    override fun write(b: Int) {
                        throw IOException("Disk full")
                    }
                }

            val success = DataExportService.exportToJson(context, failingStream)

            assertFalse("exportToJson should return false on stream error", success)
        }

    @Test
    fun `exportToJson propagates CancellationException`() =
        runTest {
            coEvery { transactionQueryDao.getAllTransactionsSimple() } throws CancellationException("Export cancelled")

            assertFailsWith<CancellationException> {
                DataExportService.exportToJson(context, ByteArrayOutputStream())
            }
        }

    @Test
    fun `exportToJsonString propagates CancellationException`() =
        runTest {
            coEvery { transactionQueryDao.getAllTransactionsSimple() } throws CancellationException("Export cancelled")

            assertFailsWith<CancellationException> {
                DataExportService.exportToJsonString(context)
            }
        }

    @Test
    fun `importDataFromJson propagates CancellationException`() =
        runTest {
            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                )
            val tempFile = File(context.cacheDir, "test_cancel_import.json")
            tempFile.writeText(Json.encodeToString(AppDataBackup.serializer(), backupData))
            val uri = android.net.Uri.fromFile(tempFile)

            coEvery { splitTransactionDao.deleteAll() } throws CancellationException("Import cancelled")

            try {
                assertFailsWith<CancellationException> {
                    DataExportService.importDataFromJson(context, uri)
                }
            } finally {
                tempFile.delete()
            }
        }

    @Test
    fun `SNAPSHOT_FILE_NAME and getSnapshotFile return expected path`() {
        assertEquals("backup_snapshot.gz", DataExportService.SNAPSHOT_FILE_NAME)
        assertEquals(File(context.filesDir, "backup_snapshot.gz"), DataExportService.getSnapshotFile(context))
    }

    @Test
    fun `importDataFromJson returns false when ContentResolver returns null InputStream`() =
        runTest {
            val mockContext = mockk<Application>()
            val mockContentResolver = mockk<android.content.ContentResolver>()
            val uri = android.net.Uri.parse("content://mock/test.json")
            val dispatcherProvider = ServiceLocator.provideDispatcherProvider(context)
            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(uri) } returns null
            mockkObject(ServiceLocator)
            every { ServiceLocator.provideDispatcherProvider(mockContext) } returns dispatcherProvider

            val result = DataExportService.importDataFromJson(mockContext, uri)
            assertFalse("importDataFromJson should return false when openInputStream returns null", result)
        }

    @Test
    fun `exportToJson does not close caller-owned stream when buildBackupData fails`() =
        runTest {
            coEvery { transactionQueryDao.getAllTransactionsSimple() } throws RuntimeException("DB crash")
            var isStreamClosed = false
            val stream =
                object : ByteArrayOutputStream() {
                    override fun close() {
                        isStreamClosed = true
                        super.close()
                    }
                }

            val success = DataExportService.exportToJson(context, stream)
            assertFalse(success)
            assertFalse("Caller owns stream lifecycle; exportToJson should not close it on failure", isStreamClosed)
        }

    @Test
    fun `exportToJson does not close caller-owned stream when cancelled`() =
        runTest {
            coEvery { transactionQueryDao.getAllTransactionsSimple() } throws CancellationException("Cancelled")
            var isStreamClosed = false
            val stream =
                object : ByteArrayOutputStream() {
                    override fun close() {
                        isStreamClosed = true
                        super.close()
                    }
                }

            assertFailsWith<CancellationException> {
                DataExportService.exportToJson(context, stream)
            }
            assertFalse("Caller owns stream lifecycle; exportToJson should not close it on cancellation", isStreamClosed)
        }

    @Test
    fun `restoreBackupData enforces foreign key ordering for table deletions and insertions`() =
        runTest {
            setupMockData()
            coEvery { recurringPatternDao.getAllPatterns() } returns emptyList()
            coEvery { deletedSmsHashDao.getAll() } returns emptyList()
            coEvery { mergeRecordDao.getAll() } returns emptyList()

            // Setup mocks for restore
            coJustRun { splitTransactionDao.deleteAll() }
            coJustRun { transactionWriteDao.deleteAll() }
            coJustRun { tagDao.deleteAll() }
            coJustRun { accountDao.deleteAll() }
            coJustRun { categoryDao.deleteAll() }
            coJustRun { budgetDao.deleteAll() }
            coJustRun { merchantMappingDao.deleteAll() }
            coJustRun { goalDao.deleteAll() }
            coJustRun { goalTransactionLinkDao.deleteAll() }
            coJustRun { tripDao.deleteAll() }
            coJustRun { accountAliasDao.deleteAll() }
            coJustRun { customSmsRuleDao.deleteAll() }
            coJustRun { merchantRenameRuleDao.deleteAll() }
            coJustRun { merchantCategoryMappingDao.deleteAll() }
            coJustRun { ignoreRuleDao.deleteAll() }
            coJustRun { smsParseTemplateDao.deleteAll() }
            coJustRun { recurringPatternDao.deleteAll() }
            coJustRun { deletedSmsHashDao.deleteAll() }
            coJustRun { mergeRecordDao.deleteAll() }

            coJustRun { accountDao.insertAll(any()) }
            coJustRun { categoryDao.insertAll(any()) }
            coJustRun { budgetDao.insertAll(any()) }
            coJustRun { merchantMappingDao.insertAll(any()) }
            coJustRun { tagDao.insertAll(any()) }
            coJustRun { goalDao.insertAll(any()) }
            coJustRun { goalTransactionLinkDao.insertAll(any()) }
            coJustRun { tripDao.insertAll(any()) }
            coJustRun { accountAliasDao.insertAll(any()) }
            coJustRun { transactionWriteDao.insertAll(any()) }
            coJustRun { splitTransactionDao.insertAll(any()) }
            coJustRun { transactionWriteDao.addTagsToTransaction(any()) }
            coJustRun { customSmsRuleDao.insertAll(any()) }
            coJustRun { merchantRenameRuleDao.insertAll(any()) }
            coJustRun { merchantCategoryMappingDao.insertAll(any()) }
            coJustRun { ignoreRuleDao.insertAll(any()) }
            coJustRun { smsParseTemplateDao.insertAll(any()) }
            coJustRun { recurringPatternDao.insert(any()) }
            coJustRun { deletedSmsHashDao.insertAll(any()) }
            coJustRun { mergeRecordDao.insertAll(any()) }

            val snapshotFile = DataExportService.getSnapshotFile(context)
            if (snapshotFile.exists()) snapshotFile.delete()

            val createSuccess = DataExportService.createBackupSnapshot(context)
            assertTrue(createSuccess)

            val restoreSuccess = DataExportService.restoreFromBackupSnapshot(context)
            assertTrue(restoreSuccess)

            // Verify strict deletion order: junction and child tables before referenced parent tables
            coVerifyOrder {
                mergeRecordDao.deleteAll()
                goalTransactionLinkDao.deleteAll()
                splitTransactionDao.deleteAll()
                transactionWriteDao.deleteAll()
                tripDao.deleteAll()
                goalDao.deleteAll()
                accountAliasDao.deleteAll()
                tagDao.deleteAll()
                accountDao.deleteAll()
                categoryDao.deleteAll()
                budgetDao.deleteAll()
                merchantMappingDao.deleteAll()
            }

            // Verify strict insertion order: parent entities before junction/child entities
            // In particular: account & category before transactions, transactions before goal links & merge records
            coVerifyOrder {
                accountDao.insertAll(any())
                categoryDao.insertAll(any())
                tagDao.insertAll(any())
                budgetDao.insertAll(any())
                merchantMappingDao.insertAll(any())
                accountAliasDao.insertAll(any())
                goalDao.insertAll(any())
                tripDao.insertAll(any())
                transactionWriteDao.insertAll(any())
                splitTransactionDao.insertAll(any())
                transactionWriteDao.addTagsToTransaction(any())
                goalTransactionLinkDao.insertAll(any())
                mergeRecordDao.insertAll(any())
            }
        }

    @Test
    fun `restoreBackupData returns false and fails transaction when entity insertion throws`() =
        runTest {
            setupMockData()
            failTransactionInsert(Int.MAX_VALUE)

            val snapshotFile = DataExportService.getSnapshotFile(context)
            if (snapshotFile.exists()) snapshotFile.delete()

            assertTrue(DataExportService.createBackupSnapshot(context))

            val restoreSuccess = DataExportService.restoreFromBackupSnapshot(context)
            assertFalse("Restore should fail when insert throws SQLiteConstraintException", restoreSuccess)
        }

    @Test
    fun `importDataFromJson acquires snapshotMutex and executes safely`() =
        runTest {
            setupMockData()
            val backupData =
                AppDataBackup(
                    transactions = emptyList(),
                    accounts = emptyList(),
                    categories = emptyList(),
                    budgets = emptyList(),
                    merchantMappings = emptyList(),
                )
            val tempFile = File(context.cacheDir, "test_mutex_import.json")
            tempFile.writeText(Json.encodeToString(AppDataBackup.serializer(), backupData))
            val uri = android.net.Uri.fromFile(tempFile)

            coJustRun { splitTransactionDao.deleteAll() }
            coJustRun { transactionWriteDao.deleteAll() }
            coJustRun { tagDao.deleteAll() }
            coJustRun { accountDao.deleteAll() }
            coJustRun { categoryDao.deleteAll() }
            coJustRun { budgetDao.deleteAll() }
            coJustRun { merchantMappingDao.deleteAll() }
            coJustRun { goalDao.deleteAll() }
            coJustRun { goalTransactionLinkDao.deleteAll() }
            coJustRun { tripDao.deleteAll() }
            coJustRun { accountAliasDao.deleteAll() }
            coJustRun { customSmsRuleDao.deleteAll() }
            coJustRun { merchantRenameRuleDao.deleteAll() }
            coJustRun { merchantCategoryMappingDao.deleteAll() }
            coJustRun { ignoreRuleDao.deleteAll() }
            coJustRun { smsParseTemplateDao.deleteAll() }
            coJustRun { recurringPatternDao.deleteAll() }
            coJustRun { deletedSmsHashDao.deleteAll() }
            coJustRun { mergeRecordDao.deleteAll() }

            coJustRun { accountDao.insertAll(any()) }
            coJustRun { categoryDao.insertAll(any()) }
            coJustRun { tagDao.insertAll(any()) }
            coJustRun { budgetDao.insertAll(any()) }
            coJustRun { merchantMappingDao.insertAll(any()) }
            coJustRun { accountAliasDao.insertAll(any()) }
            coJustRun { goalDao.insertAll(any()) }
            coJustRun { tripDao.insertAll(any()) }
            coJustRun { transactionWriteDao.insertAll(any()) }
            coJustRun { splitTransactionDao.insertAll(any()) }
            coJustRun { transactionWriteDao.addTagsToTransaction(any()) }
            coJustRun { goalTransactionLinkDao.insertAll(any()) }
            coJustRun { mergeRecordDao.insertAll(any()) }
            coJustRun { customSmsRuleDao.insertAll(any()) }
            coJustRun { merchantRenameRuleDao.insertAll(any()) }
            coJustRun { merchantCategoryMappingDao.insertAll(any()) }
            coJustRun { ignoreRuleDao.insertAll(any()) }
            coJustRun { smsParseTemplateDao.insertAll(any()) }
            coJustRun { deletedSmsHashDao.insertAll(any()) }

            try {
                val success = DataExportService.importDataFromJson(context, uri)
                assertTrue("importDataFromJson should succeed with valid JSON", success)
            } finally {
                tempFile.delete()
            }
        }

    private fun writeSnapshotAndRestore(backupData: AppDataBackup): Boolean {
        val snapshotFile = DataExportService.getSnapshotFile(context)
        GZIPOutputStream(FileOutputStream(snapshotFile)).use { gzip ->
            gzip.write(Json.encodeToString(AppDataBackup.serializer(), backupData).toByteArray())
        }
        return kotlinx.coroutines.runBlocking {
            DataExportService.restoreFromBackupSnapshot(context)
        }
    }

    private fun buildMinimalBackup(
        transactionImages: List<TransactionImage> = emptyList(),
        recurringTransactions: List<RecurringTransaction> = emptyList(),
        goalContributions: List<GoalContribution> = emptyList(),
    ): AppDataBackup =
        AppDataBackup(
            transactions = emptyList(),
            accounts = emptyList(),
            categories = emptyList(),
            budgets = emptyList(),
            merchantMappings = emptyList(),
            transactionImages = transactionImages,
            recurringTransactions = recurringTransactions,
            goalContributions = goalContributions,
        )

    private fun stubNewEntityDaosForExport(
        recurringTransactions: List<RecurringTransaction>,
        goalContributions: List<GoalContribution>,
        transactionImages: List<TransactionImage>,
    ) {
        coEvery { recurringTransactionDao.getAllRulesList() } returns recurringTransactions
        coEvery { goalContributionDao.getAll() } returns goalContributions
        coEvery { transactionQueryDao.getAllImages() } returns transactionImages
    }

    @Test
    fun `exportToJsonString and restoreFromBackupSnapshot round trip missing entities and 8 DataStore keys`() =
        runTest {
            setupMockData()
            val attachmentsDir = File(context.filesDir, "attachments").apply { mkdirs() }
            val receiptFile = File(attachmentsDir, "receipt_1.jpg").apply { writeText("img-bytes") }

            val recurringRule =
                RecurringTransaction(
                    id = 7,
                    description = "Rent",
                    amount = 1500.0,
                    transactionType = TransactionType.EXPENSE,
                    recurrenceInterval = "Monthly",
                    startDate = 1000L,
                    lastRunDate = null,
                    accountId = 1,
                    categoryId = 1,
                )
            val contribution =
                GoalContribution(
                    id = 9,
                    goalId = 1,
                    amount = 250.0,
                    date = 2000L,
                    description = "Monthly top-up",
                )
            val imageRow = TransactionImage(id = 11, transactionId = 1, imageUri = receiptFile.absolutePath)

            stubNewEntityDaosForExport(
                recurringTransactions = listOf(recurringRule),
                goalContributions = listOf(contribution),
                transactionImages = listOf(imageRow),
            )

            context.financeSettingsDataStore.edit { prefs ->
                prefs[stringPreferencesKey("dashboard_visible_cards")] = "BUDGET,ACCOUNTS"
                prefs[booleanPreferencesKey("recurring_transactions_enabled")] = true
                prefs[intPreferencesKey("goal_income_threshold")] = 50000
                prefs[booleanPreferencesKey("goal_nudges_enabled")] = false
                prefs[booleanPreferencesKey("simulator_privacy_mode_enabled")] = true
                prefs[booleanPreferencesKey("google_drive_backup_enabled")] = false
                prefs[booleanPreferencesKey("auto_backup_enabled")] = true
                prefs[booleanPreferencesKey("auto_backup_notification_enabled")] = false
            }

            try {
                val jsonString = DataExportService.exportToJsonString(context)
                assertNotNull(jsonString)
                val decoded = Json.decodeFromString(AppDataBackup.serializer(), jsonString!!)

                assertEquals(listOf(recurringRule), decoded.recurringTransactions)
                assertEquals(listOf(contribution), decoded.goalContributions)
                assertEquals(listOf(imageRow), decoded.transactionImages)
                assertEquals("BUDGET,ACCOUNTS", decoded.dashboardVisibleCards)
                assertEquals(true, decoded.recurringTransactionsEnabled)
                assertEquals(50000, decoded.goalIncomeThreshold)
                assertEquals(false, decoded.goalNudgesEnabled)
                assertEquals(true, decoded.simulatorPrivacyModeEnabled)
                assertEquals(false, decoded.googleDriveBackupEnabled)
                assertEquals(true, decoded.autoBackupEnabled)
                assertEquals(false, decoded.autoBackupNotificationEnabled)

                // Clear DataStore and restore from snapshot
                context.financeSettingsDataStore.edit { it.clear() }
                assertTrue(writeSnapshotAndRestore(decoded))

                coVerify { recurringTransactionDao.insertAll(listOf(recurringRule)) }
                coVerify { goalContributionDao.insertAll(listOf(contribution)) }
                coVerify { transactionWriteDao.insertAllImages(listOf(imageRow)) }
                coVerify { goalContributionDao.deleteAll() }
                coVerify { recurringTransactionDao.deleteAll() }

                val restoredPrefs = context.financeSettingsDataStore.data.first()
                assertEquals("BUDGET,ACCOUNTS", restoredPrefs[stringPreferencesKey("dashboard_visible_cards")])
                assertEquals(true, restoredPrefs[booleanPreferencesKey("recurring_transactions_enabled")])
                assertEquals(50000, restoredPrefs[intPreferencesKey("goal_income_threshold")])
                assertEquals(false, restoredPrefs[booleanPreferencesKey("goal_nudges_enabled")])
                assertEquals(true, restoredPrefs[booleanPreferencesKey("simulator_privacy_mode_enabled")])
                assertEquals(false, restoredPrefs[booleanPreferencesKey("google_drive_backup_enabled")])
                assertEquals(true, restoredPrefs[booleanPreferencesKey("auto_backup_enabled")])
                assertEquals(false, restoredPrefs[booleanPreferencesKey("auto_backup_notification_enabled")])
            } finally {
                receiptFile.delete()
                attachmentsDir.deleteRecursively()
            }
        }

    @Test
    fun `restoreFromBackupSnapshot rebases D2D images and drops missing blank dot or directory rows`() =
        runTest {
            val attachmentsDir = File(context.filesDir, "attachments").apply { mkdirs() }
            val rebasedFile = File(attachmentsDir, "d2d_receipt.jpg").apply { writeText("photo") }
            val subDir = File(attachmentsDir, "nested_dir").apply { mkdirs() }

            val images =
                listOf(
                    TransactionImage(id = 1, transactionId = 10, imageUri = rebasedFile.absolutePath),
                    TransactionImage(id = 2, transactionId = 10, imageUri = "/data/user/99/io.pm.finlight/files/attachments/d2d_receipt.jpg"),
                    TransactionImage(id = 3, transactionId = 10, imageUri = "/data/user/99/io.pm.finlight/files/attachments/missing.jpg"),
                    TransactionImage(id = 4, transactionId = 10, imageUri = ""),
                    TransactionImage(id = 5, transactionId = 10, imageUri = "/"),
                    TransactionImage(id = 6, transactionId = 10, imageUri = "."),
                    TransactionImage(id = 7, transactionId = 10, imageUri = ".."),
                    TransactionImage(id = 8, transactionId = 10, imageUri = subDir.absolutePath),
                )

            val insertedImagesSlot = slot<List<TransactionImage>>()
            coEvery { transactionWriteDao.insertAllImages(capture(insertedImagesSlot)) } just runs

            try {
                assertTrue(writeSnapshotAndRestore(buildMinimalBackup(transactionImages = images)))

                val restored = insertedImagesSlot.captured
                assertEquals(2, restored.size)
                assertEquals(rebasedFile.absolutePath, restored[0].imageUri)
                assertEquals(rebasedFile.absolutePath, restored[1].imageUri)
            } finally {
                attachmentsDir.deleteRecursively()
            }
        }

    @Test
    fun `restoreFromBackupSnapshot decodes legacy payload omitting new fields without overwriting preferences`() =
        runTest {
            context.financeSettingsDataStore.edit { prefs ->
                prefs[stringPreferencesKey("dashboard_visible_cards")] = "EXISTING_CARDS"
                prefs[booleanPreferencesKey("auto_backup_enabled")] = false
            }

            val legacyJson =
                """
                {
                    "transactions": [],
                    "accounts": [],
                    "categories": [],
                    "budgets": [],
                    "merchantMappings": []
                }
                """.trimIndent()
            val snapshotFile = DataExportService.getSnapshotFile(context)
            GZIPOutputStream(FileOutputStream(snapshotFile)).use { gzip ->
                gzip.write(legacyJson.toByteArray())
            }

            assertTrue(DataExportService.restoreFromBackupSnapshot(context))

            val prefs = context.financeSettingsDataStore.data.first()
            assertEquals("EXISTING_CARDS", prefs[stringPreferencesKey("dashboard_visible_cards")])
            assertEquals(false, prefs[booleanPreferencesKey("auto_backup_enabled")])
            coVerify { transactionWriteDao.insertAllImages(emptyList()) }
            coVerify { goalContributionDao.insertAll(emptyList()) }
            coVerify { recurringTransactionDao.insertAll(emptyList()) }
        }

    private inline fun withReleaseLogging(block: () -> Unit) {
        SecureLog.isDebugProvider = { false }
        ShadowLog.clear()
        try {
            block()
        } finally {
            SecureLog.isDebugProvider = { BuildConfig.DEBUG }
            ShadowLog.clear()
        }
    }

    private fun assertSerializationErrorLoggedWithoutMarker(marker: String) {
        val tagLogs = ShadowLog.getLogsForTag("DataExportService")
        assertTrue("Expected error log from DataExportService", tagLogs.isNotEmpty())
        assertTrue(
            "Expected ERROR log mentioning SerializationException or JsonDecodingException, got: $tagLogs",
            tagLogs.any {
                it.type == Log.ERROR &&
                    (it.msg?.contains("JsonDecodingException") == true || it.msg?.contains("SerializationException") == true)
            },
        )
        assertTrue(
            "Expected no DEBUG logs when isDebugProvider is false, got: $tagLogs",
            tagLogs.none { it.type == Log.DEBUG },
        )
        val allLogs = ShadowLog.getLogs()
        assertTrue(
            "Log message must not contain backup payload marker",
            allLogs.none { it.msg?.contains(marker) == true },
        )
        assertTrue(
            "Log throwable must not contain backup payload marker",
            allLogs.none { it.throwable?.stackTraceToString()?.contains(marker) == true },
        )
    }

    @Test
    fun `importDataFromJson does not log backup payload excerpt on malformed JSON in release mode`() =
        runTest {
            val marker = "SECRET_MARKER_504_IMPORT"
            val malformedJson = """{"transactions":[{"description":"$marker","amount":42.5,"date":"not-a-timestamp"}]}"""
            val tempFile = File.createTempFile("malformed_504_", ".json", context.cacheDir).apply { writeText(malformedJson) }
            try {
                withReleaseLogging {
                    val result = DataExportService.importDataFromJson(context, Uri.fromFile(tempFile))
                    assertFalse(result)
                    assertSerializationErrorLoggedWithoutMarker(marker)
                }
            } finally {
                tempFile.delete()
            }
        }

    @Test
    fun `restoreFromBackupSnapshot does not log backup payload excerpt on malformed gzip JSON in release mode`() =
        runTest {
            val marker = "SECRET_MARKER_504_SNAPSHOT"
            val malformedJson = """{"transactions":[{"description":"$marker","amount":42.5,"date":"not-a-timestamp"}]}"""
            val snapshotFile = DataExportService.getSnapshotFile(context)
            GZIPOutputStream(FileOutputStream(snapshotFile)).use { gzip ->
                gzip.write(malformedJson.toByteArray())
            }
            try {
                withReleaseLogging {
                    val result = DataExportService.restoreFromBackupSnapshot(context)
                    assertFalse(result)
                    assertFalse("Corrupted snapshot file must be deleted", snapshotFile.exists())
                    assertSerializationErrorLoggedWithoutMarker(marker)
                }
            } finally {
                snapshotFile.delete()
            }
        }

    // --- Issue #515: a restored snapshot awaiting its first-launch import is never overwritten ---

    private val userTransaction =
        Transaction(id = 9, description = "Entered after restore", amount = 1.0, date = 2L, accountId = 1, categoryId = 1, notes = null)

    private fun returnTransactions(vararg transactions: Transaction) {
        coEvery { transactionQueryDao.getAllTransactionsSimple() } returns flowOf(transactions.toList())
    }

    /**
     * With first launch complete and [setupMockData], creates a populated snapshot, makes the database read as having no
     * transactions, then enters the pending-restore state. Returns the fake and the snapshot bytes.
     */
    private suspend fun createPopulatedSnapshotThenEnterPendingRestore(
        importAttempted: Boolean = false,
    ): Pair<FakeFirstLaunchSettingsRepository, ByteArray> {
        setupMockData()
        assertTrue(DataExportService.createBackupSnapshot(context))
        returnTransactions()
        val fake = stubFirstLaunchState(complete = false, importAttempted = importAttempted)
        return fake to DataExportService.getSnapshotFile(context).readBytes()
    }

    /** Pending restore after an earlier attempt, with a transaction entered since: the policy sets the file aside. */
    private fun arrangeSetAsideCase(): FakeFirstLaunchSettingsRepository {
        val fake = arrangePendingRestore(context, importAttempted = true)
        returnTransactions(userTransaction)
        return fake
    }

    /** transactionWriteDao.insertAll throws for the first [times] calls, then succeeds. Int.MAX_VALUE = always. */
    private fun failTransactionInsert(times: Int = 1) {
        var calls = 0
        coEvery { transactionWriteDao.insertAll(any()) } answers {
            if (calls++ < times) throw android.database.sqlite.SQLiteConstraintException("FOREIGN KEY constraint failed")
        }
    }

    private class ImportGate {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
    }

    /** Makes transactionWriteDao.insertAll complete `started`, suspend until `release` completes, then throw [failure]. */
    private fun suspendTransactionInsert(failure: Exception? = null): ImportGate {
        val gate = ImportGate()
        coEvery { transactionWriteDao.insertAll(any()) } coAnswers {
            gate.started.complete(Unit)
            gate.release.await()
            failure?.let { throw it }
        }
        return gate
    }

    private class HeldImport(
        val first: Job,
        val gate: ImportGate,
        val fake: FakeFirstLaunchSettingsRepository,
        val bytes: ByteArray,
    )

    /** Starts a first-launch import of a populated pending snapshot and holds it inside its transaction insert. */
    private suspend fun TestScope.startHeldFirstLaunchImport(failure: Exception? = null): HeldImport {
        val (fake, bytes) = createPopulatedSnapshotThenEnterPendingRestore()
        val gate = suspendTransactionInsert(failure)
        val first = launch { DataExportService.importSnapshotOnFirstLaunch(context) }
        gate.started.await()
        return HeldImport(first, gate, fake, bytes)
    }

    private fun TestScope.queueFirstLaunchImport() =
        async(start = CoroutineStart.UNDISPATCHED) { DataExportService.importSnapshotOnFirstLaunch(context) }

    private suspend fun firstLaunchImport(nowMillis: Long = SET_ASIDE_MILLIS) = DataExportService.importSnapshotOnFirstLaunch(context, nowMillis)

    private fun assertNoSnapshot() = assertFalse("backup_snapshot.gz must not exist", DataExportService.getSnapshotFile(context).exists())

    private fun assertSetAside(
        expected: ByteArray,
        name: String = "${DataExportService.UNIMPORTED_SNAPSHOT_PREFIX}$SET_ASIDE_MILLIS.gz",
    ) = assertArrayEquals(expected, File(context.filesDir, name).readBytes())

    private fun assertPendingState(
        fake: FakeFirstLaunchSettingsRepository,
        firstLaunchComplete: Boolean,
        importAttempted: Boolean,
    ) {
        assertEquals(firstLaunchComplete, fake.firstLaunchComplete.value)
        assertEquals(importAttempted, fake.snapshotImportAttempted.value)
    }

    private companion object {
        const val SET_ASIDE_MILLIS = 1234L
    }

    @Test
    fun `createBackupSnapshot leaves a restored snapshot byte-identical while first launch is incomplete`() =
        runTest {
            arrangePendingRestore(context)

            val result = DataExportService.createBackupSnapshot(context)

            assertFalse("A pending restored snapshot must not be reported as refreshed", result)
            assertSnapshotBytes(context)
            assertFalse(File(context.filesDir, "${DataExportService.SNAPSHOT_FILE_NAME}.tmp").exists())
            coVerify(exactly = 0) { transactionQueryDao.getAllTransactionsSimple() }
        }

    @Test
    fun `createBackupSnapshot returns false instead of throwing when the pending-restore check fails`() =
        runTest {
            arrangePendingRestore(context)
            val failingRepository = mockk<IFirstLaunchSettingsRepository>()
            every { failingRepository.getIsFirstLaunchComplete() } returns kotlinx.coroutines.flow.flow { throw IllegalStateException("boom") }
            ServiceLocator.setFirstLaunchSettingsRepository(failingRepository)

            assertFalse(DataExportService.createBackupSnapshot(context))
            assertSnapshotBytes(context)
        }

    @Test
    fun `populated restored snapshot survives a pre-import snapshot attempt and is fully restored`() =
        runTest {
            val (fake, bytes) = createPopulatedSnapshotThenEnterPendingRestore()

            assertFalse(DataExportService.createBackupSnapshot(context))
            assertSnapshotBytes(context, bytes)

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RESTORED, firstLaunchImport())
            coVerify { transactionWriteDao.insertAll(listOf(Transaction(id = 1, description = "Test Tx", amount = 100.0, date = 1L, accountId = 1, categoryId = 1, notes = null))) }
            assertNoSnapshot()
            assertPendingState(fake, firstLaunchComplete = true, importAttempted = false)

            assertTrue(DataExportService.createBackupSnapshot(context))
        }

    @Test
    fun `failed first import keeps snapshot protected and the single retry in a new process imports it`() =
        runTest {
            val (fake, bytes) = createPopulatedSnapshotThenEnterPendingRestore()
            failTransactionInsert(1)

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RETRY_LATER, firstLaunchImport())
            assertSnapshotBytes(context, bytes)
            assertPendingState(fake, firstLaunchComplete = false, importAttempted = true)
            assertFalse(DataExportService.createBackupSnapshot(context))
            assertSnapshotBytes(context, bytes)

            // Same process (relock remount): no second import, no marker read.
            val readsBefore = fake.importAttemptedReads
            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RETRY_LATER, firstLaunchImport())
            coVerify(exactly = 1) { transactionWriteDao.insertAll(any()) }
            assertEquals(readsBefore, fake.importAttemptedReads)
            assertSnapshotBytes(context, bytes)
            assertPendingState(fake, firstLaunchComplete = false, importAttempted = true)

            DataExportService.resetProcessStateForTest()
            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RESTORED, firstLaunchImport())
            assertNoSnapshot()
            assertPendingState(fake, firstLaunchComplete = true, importAttempted = false)
        }

    @Test
    fun `deterministic import failure reaches a bounded terminal state with nothing deleted`() =
        runTest {
            val (fake, bytes) = createPopulatedSnapshotThenEnterPendingRestore()
            failTransactionInsert(Int.MAX_VALUE)

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RETRY_LATER, firstLaunchImport())

            assertFalse(DataExportService.restoreFromBackupSnapshot(context))
            assertSnapshotBytes(context, bytes)
            assertPendingState(fake, firstLaunchComplete = false, importAttempted = true)

            DataExportService.resetProcessStateForTest()
            val outcome = firstLaunchImport()
            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE, outcome)
            assertTrue(outcome.completesFirstLaunch)
            assertNoSnapshot()
            assertSetAside(bytes)
            assertPendingState(fake, firstLaunchComplete = true, importAttempted = false)

            assertTrue(DataExportService.createBackupSnapshot(context))
            assertSetAside(bytes)
        }

    @Test
    fun `failed import followed by user transactions sets the snapshot aside without clearing the database`() =
        runTest {
            val fake = arrangeSetAsideCase()

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE, firstLaunchImport())

            coVerify(exactly = 0) { transactionWriteDao.deleteAll() }
            assertSetAside(RESTORED_SNAPSHOT_BYTES)
            assertNoSnapshot()
            assertPendingState(fake, firstLaunchComplete = true, importAttempted = false)
        }

    @Test
    fun `first import ignores existing transactions`() =
        runTest {
            val (fake, _) = createPopulatedSnapshotThenEnterPendingRestore()
            returnTransactions(userTransaction)

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RESTORED, firstLaunchImport())
            assertEquals(1, fake.importAttemptedReads)
            assertPendingState(fake, firstLaunchComplete = true, importAttempted = false)
        }

    @Test
    fun `importSnapshotOnFirstLaunch without a snapshot completes first launch`() =
        runTest {
            val fake = stubFirstLaunchState(complete = false)

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.NO_SNAPSHOT, firstLaunchImport())
            assertEquals(0, fake.importAttemptedReads)
            assertTrue(fake.firstLaunchComplete.value)
        }

    @Test
    fun `importSnapshotOnFirstLaunch without a snapshot survives a failing completion write`() =
        runTest {
            val fake = stubFirstLaunchState(complete = false)
            fake.failFirstLaunchWritesWith = IOException("disk full")

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.NO_SNAPSHOT, firstLaunchImport())
            assertFalse(fake.firstLaunchComplete.value)
        }

    @Test
    fun `importSnapshotOnFirstLaunch leaves a snapshot alone once first launch is complete`() =
        runTest {
            val fake = arrangePendingRestore(context)
            fake.firstLaunchComplete.value = true

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.NO_SNAPSHOT, firstLaunchImport())
            coVerify(exactly = 0) { transactionWriteDao.deleteAll() }
            assertSnapshotBytes(context)
        }

    @Test
    fun `importSnapshotOnFirstLaunch reports NO_SNAPSHOT when the import deletes an undecodable snapshot`() =
        runTest {
            val fake = arrangePendingRestore(context, bytes = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06))

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.NO_SNAPSHOT, firstLaunchImport())
            assertNoSnapshot()
            assertPendingState(fake, firstLaunchComplete = true, importAttempted = false)
        }

    @Test
    fun `importSnapshotOnFirstLaunch retries later when the transactions pre-check throws`() =
        runTest {
            arrangePendingRestore(context, importAttempted = true)
            coEvery { transactionQueryDao.getAllTransactionsSimple() } throws IllegalStateException("cannot open database")

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RETRY_LATER, firstLaunchImport())
            assertSnapshotBytes(context)

            // A failed check is not a failed import: the same process may decide again.
            returnTransactions(userTransaction)
            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE, firstLaunchImport())
        }

    @Test
    fun `importSnapshotOnFirstLaunch keeps the snapshot when the set-aside rename fails`() =
        runTest {
            val fake = arrangeSetAsideCase()
            DataExportService.snapshotRenamer = { _, _ -> false }

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE_FAILED, firstLaunchImport())
            assertSnapshotBytes(context)
            assertTrue(unimportedSnapshotFiles(context).isEmpty())
            assertPendingState(fake, firstLaunchComplete = false, importAttempted = true)
        }

    @Test
    fun `failed set-aside after a failed retry does not import again in the same process`() =
        runTest {
            val (_, bytes) = createPopulatedSnapshotThenEnterPendingRestore(importAttempted = true)
            failTransactionInsert(Int.MAX_VALUE)
            DataExportService.snapshotRenamer = { _, _ -> false }

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE_FAILED, firstLaunchImport())
            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RETRY_LATER, firstLaunchImport())
            coVerify(exactly = 1) { transactionWriteDao.insertAll(any()) }
            assertSnapshotBytes(context, bytes)
        }

    @Test
    fun `importSnapshotOnFirstLaunch keeps the snapshot when the set-aside rename throws`() =
        runTest {
            val fake = arrangeSetAsideCase()
            DataExportService.snapshotRenamer = { _, _ -> throw SecurityException("denied") }

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE_FAILED, firstLaunchImport())
            assertSnapshotBytes(context)
            assertPendingState(fake, firstLaunchComplete = false, importAttempted = true)
        }

    @Test
    fun `set-aside never replaces an earlier preserved snapshot`() =
        runTest {
            arrangeSetAsideCase()
            val earlierName = "${DataExportService.UNIMPORTED_SNAPSHOT_PREFIX}$SET_ASIDE_MILLIS.gz"
            val earlierBytes = byteArrayOf(0x45, 0x41, 0x52, 0x4C, 0x59)
            File(context.filesDir, earlierName).writeBytes(earlierBytes)

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE, firstLaunchImport())
            assertSetAside(earlierBytes, earlierName)
            assertSetAside(RESTORED_SNAPSHOT_BYTES, "${DataExportService.UNIMPORTED_SNAPSHOT_PREFIX}${SET_ASIDE_MILLIS}_1.gz")
            assertNoSnapshot()
        }

    @Test
    fun `set-aside completes even when the marker clear throws`() =
        runTest {
            val fake = arrangeSetAsideCase()
            fake.failMarkerWritesWith = IOException("disk full")

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE, firstLaunchImport())
            assertSetAside(RESTORED_SNAPSHOT_BYTES)
            assertNoSnapshot()
            assertPendingState(fake, firstLaunchComplete = true, importAttempted = true)
        }

    @Test
    fun `set-aside keeps the marker when the completion write throws`() =
        runTest {
            val fake = arrangeSetAsideCase()
            fake.failFirstLaunchWritesWith = IOException("disk full")

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE, firstLaunchImport())
            assertSetAside(RESTORED_SNAPSHOT_BYTES)
            assertPendingState(fake, firstLaunchComplete = false, importAttempted = true)
        }

    @Test
    fun `attempt record failure skips the import`() =
        runTest {
            val (fake, bytes) = createPopulatedSnapshotThenEnterPendingRestore()
            returnTransactions(userTransaction)
            fake.failMarkerWritesWith = IOException("disk full")

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RETRY_LATER, firstLaunchImport())
            coVerify(exactly = 0) { transactionWriteDao.deleteAll() }
            coVerify(exactly = 0) { transactionWriteDao.insertAll(any()) }
            assertSnapshotBytes(context, bytes)

            // No attempt was made, so the same process records it and imports (the recorded first attempt).
            fake.failMarkerWritesWith = null
            failTransactionInsert(1)
            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RETRY_LATER, firstLaunchImport())
            assertTrue(fake.snapshotImportAttempted.value)

            // The retry sees the recorded attempt and the transaction: no import over it.
            DataExportService.resetProcessStateForTest()
            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE, firstLaunchImport())
            coVerify(exactly = 1) { transactionWriteDao.deleteAll() }
        }

    @Test
    fun `manual restore during the retry window ends the pending state`() =
        runTest {
            val (fake, _) = createPopulatedSnapshotThenEnterPendingRestore()
            failTransactionInsert(1)

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RETRY_LATER, firstLaunchImport())
            assertTrue(DataExportService.restoreFromBackupSnapshot(context))
            assertPendingState(fake, firstLaunchComplete = true, importAttempted = false)
            assertNoSnapshot()

            assertTrue(DataExportService.createBackupSnapshot(context))
            assertTrue(DataExportService.createBackupSnapshot(context))
        }

    @Test
    fun `successful import survives a failing completion write`() =
        runTest {
            val (fake, _) = createPopulatedSnapshotThenEnterPendingRestore()
            fake.failFirstLaunchWritesWith = IOException("disk full")

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RESTORED, firstLaunchImport())
            assertNoSnapshot()
            assertPendingState(fake, firstLaunchComplete = false, importAttempted = true)

            // A writer's own snapshot is later set aside rather than imported over transactions.
            assertTrue(DataExportService.createBackupSnapshot(context))
            returnTransactions(userTransaction)
            fake.failFirstLaunchWritesWith = null
            DataExportService.resetProcessStateForTest()
            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.SET_ASIDE, firstLaunchImport())
            coVerify(exactly = 1) { transactionWriteDao.deleteAll() }
        }

    @Test
    fun `successful import with a failing marker clear still completes first launch`() =
        runTest {
            val (fake, _) = createPopulatedSnapshotThenEnterPendingRestore()
            fake.failMarkerWritesWith = IOException("disk full")
            fake.failMarkerWriteValue = false

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RESTORED, firstLaunchImport())
            assertPendingState(fake, firstLaunchComplete = true, importAttempted = true)
        }

    @Test
    fun `second first-launch import waits for a cancelled one to finish`() =
        runTest {
            val held = startHeldFirstLaunchImport()
            held.first.cancel()
            val second = queueFirstLaunchImport()
            assertFalse(held.first.isCompleted)
            assertFalse(second.isCompleted)

            held.gate.release.complete(Unit)

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.NO_SNAPSHOT, second.await())
            held.first.join()
            assertTrue(held.first.isCancelled)
            coVerify(exactly = 1) { transactionWriteDao.insertAll(any()) }
            assertNoSnapshot()
            assertPendingState(held.fake, firstLaunchComplete = true, importAttempted = false)
        }

    @Test
    fun `second first-launch import does not retry when the one it waited for fails`() =
        runTest {
            val held = startHeldFirstLaunchImport(android.database.sqlite.SQLiteConstraintException("FOREIGN KEY constraint failed"))
            held.first.cancel()
            val second = queueFirstLaunchImport()

            held.gate.release.complete(Unit)

            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.RETRY_LATER, second.await())
            coVerify(exactly = 1) { transactionWriteDao.insertAll(any()) }
            assertSnapshotBytes(context, held.bytes)
            assertPendingState(held.fake, firstLaunchComplete = false, importAttempted = true)
            assertFalse(DataExportService.createBackupSnapshot(context))
        }

    @Test
    fun `waiting import leaves a snapshot written after the first import alone`() =
        runTest {
            val held = startHeldFirstLaunchImport()
            val writer = async(start = CoroutineStart.UNDISPATCHED) { DataExportService.createBackupSnapshot(context) }
            val second = queueFirstLaunchImport()

            held.gate.release.complete(Unit)

            assertTrue(writer.await())
            assertEquals(DataExportService.FirstLaunchSnapshotOutcome.NO_SNAPSHOT, second.await())
            coVerify(exactly = 1) { transactionWriteDao.deleteAll() }
            assertTrue(DataExportService.getSnapshotFile(context).exists())
        }

    @Test
    fun `cancelling a waiting import does not disturb the running one`() =
        runTest {
            val held = startHeldFirstLaunchImport()
            val second = queueFirstLaunchImport()
            second.cancel()
            second.join()
            assertFalse(held.first.isCompleted)

            held.gate.release.complete(Unit)
            held.first.join()

            coVerify(exactly = 1) { transactionWriteDao.insertAll(any()) }
            assertTrue(held.fake.firstLaunchComplete.value)
        }

    @Test
    fun `createBackupSnapshot refreshes an existing snapshot once first launch is complete`() =
        runTest {
            setupMockData()
            val fake = stubFirstLaunchState(complete = true)
            DataExportService.getSnapshotFile(context).writeBytes(RESTORED_SNAPSHOT_BYTES)

            assertTrue(DataExportService.createBackupSnapshot(context))
            assertFalse(RESTORED_SNAPSHOT_BYTES.contentEquals(DataExportService.getSnapshotFile(context).readBytes()))
            assertEquals(1, fake.firstLaunchReads)
        }

    @Test
    fun `createBackupSnapshot skips the first-launch read when no snapshot exists`() =
        runTest {
            setupMockData()
            val fake = stubFirstLaunchState(complete = false)

            assertTrue(DataExportService.createBackupSnapshot(context))
            assertEquals(0, fake.firstLaunchReads)
        }

    // --- Issue #519 F1: every Room read of a backup comes from one consistent snapshot ---

    /**
     * Stubs every DAO read used by [DataExportService.buildBackupData] with empty results and records the
     * name of each read that happens while [isInTransaction] is false. Flow reads are recorded when the flow
     * is collected, not when the DAO method is called.
     */
    private fun stubBackupReadsRecordingOutsideTransaction(isInTransaction: () -> Boolean): List<String> {
        val outside = mutableListOf<String>()

        fun <T> read(
            name: String,
            value: T,
        ): T {
            if (!isInTransaction()) outside += name
            return value
        }

        fun <T> readFlow(
            name: String,
            value: T,
        ) = flow { emit(read(name, value)) }

        coEvery { transactionQueryDao.getAllTransactionsSimple() } returns readFlow("transactions", emptyList())
        coEvery { accountDao.getAllAccountsSnapshot() } answers { read("accounts", emptyList()) }
        coEvery { categoryDao.getAllCategoriesSnapshot() } answers { read("categories", emptyList()) }
        coEvery { budgetDao.getAllBudgets() } returns readFlow("budgets", emptyList())
        coEvery { merchantMappingDao.getAllMappings() } returns readFlow("merchantMappings", emptyList())
        coEvery { splitTransactionDao.getAllSplits() } returns readFlow("splits", emptyList())
        coEvery { customSmsRuleDao.getAllRulesList() } answers { read("customSmsRules", emptyList()) }
        coEvery { merchantRenameRuleDao.getAllRulesList() } answers { read("merchantRenameRules", emptyList()) }
        coEvery { merchantCategoryMappingDao.getAll() } answers { read("merchantCategoryMappings", emptyList()) }
        coEvery { ignoreRuleDao.getAllList() } answers { read("ignoreRules", emptyList()) }
        coEvery { smsParseTemplateDao.getAllTemplates() } answers { read("smsParseTemplates", emptyList()) }
        coEvery { tagDao.getAllTagsList() } answers { read("tags", emptyList()) }
        coEvery { transactionQueryDao.getAllCrossRefs() } answers { read("crossRefs", emptyList()) }
        coEvery { goalDao.getAll() } answers { read("goals", emptyList()) }
        coEvery { goalContributionDao.getAll() } answers { read("goalContributions", emptyList()) }
        coEvery { goalTransactionLinkDao.getAll() } answers { read("goalTransactionLinks", emptyList()) }
        coEvery { tripDao.getAll() } answers { read("trips", emptyList()) }
        coEvery { accountAliasDao.getAll() } answers { read("accountAliases", emptyList()) }
        coEvery { transactionQueryDao.getAllImages() } answers { read("images", emptyList()) }
        coEvery { recurringPatternDao.getAllPatterns() } answers { read("recurringPatterns", emptyList()) }
        coEvery { recurringTransactionDao.getAllRulesList() } answers { read("recurringTransactions", emptyList()) }
        coEvery { deletedSmsHashDao.getAll() } answers { read("deletedSmsHashes", emptyList()) }
        coEvery { mergeRecordDao.getAll() } answers { read("mergeRecords", emptyList()) }
        return outside
    }

    @Test
    fun `buildBackupData reads every Room table inside a single transaction`() =
        runTest {
            var inTransaction = false
            var transactionCount = 0
            coEvery { any<AppDatabase>().withTransaction<Any?>(any()) } coAnswers {
                transactionCount++
                inTransaction = true
                try {
                    secondArg<suspend () -> Any?>()()
                } finally {
                    inTransaction = false
                }
            }
            val readsOutside = stubBackupReadsRecordingOutsideTransaction { inTransaction }

            DataExportService.buildBackupData(context)

            assertEquals(emptyList<String>(), readsOutside)
            assertEquals(1, transactionCount)
        }

    // --- Issue #519 F2: text cells that start with a formula trigger are exported as literal text ---

    private fun csvDetails(
        id: Int,
        description: String,
        account: String? = "Savings",
        category: String? = "Food",
        notes: String? = null,
        isSplit: Boolean = false,
    ) = TransactionDetails(
        transaction =
            Transaction(
                id = id,
                description = description,
                amount = 150.0,
                date = 1672531200000L,
                accountId = 1,
                categoryId = 1,
                notes = notes,
                isSplit = isSplit,
                transactionType = TransactionType.EXPENSE,
                isExcluded = false,
            ),
        images = emptyList(),
        accountName = account,
        categoryName = category,
        categoryIconKey = null,
        categoryColorKey = null,
        tagNames = null,
    )

    /** Exports [rows] as CSV and returns every data row split into cells (no field in these tests contains a comma). */
    private suspend fun exportCsvCells(
        vararg rows: TransactionDetails,
        tags: Map<Int, List<String>> = emptyMap(),
        splits: Map<Int, List<SplitTransactionDetails>> = emptyMap(),
    ): List<List<String>> {
        coEvery { transactionQueryDao.getAllTransactions() } returns flowOf(rows.toList())
        rows.forEach { row ->
            val id = row.transaction.id
            coEvery { transactionQueryDao.getTagsForTransactionSimple(id) } returns
                tags[id].orEmpty().mapIndexed { index, name -> Tag(id = index + 1, name = name) }
            coEvery { splitTransactionDao.getSplitsForParentSimple(id) } returns splits[id].orEmpty()
        }
        val csv = DataExportService.exportToCsvString(context)!!
        return csv.split("\n").drop(1).filter { it.isNotEmpty() }.map { it.split(',') }
    }

    @Test
    fun `exportToCsvString neutralises formula triggers in text columns on parent split child and regular rows`() =
        runTest {
            val regular = csvDetails(id = 1, description = "=1+1", account = "@acct", category = "+cat", notes = "-paid in cash")
            val parent = csvDetails(id = 2, description = "\tTab", isSplit = true)
            val child =
                SplitTransactionDetails(
                    SplitTransaction(id = 1, parentTransactionId = 2, amount = 150.0, categoryId = 2, notes = "=SUM(A1)"),
                    "-Split Cat",
                    null,
                    null,
                )

            val rows = exportCsvCells(regular, parent, tags = mapOf(1 to listOf("=tag")), splits = mapOf(2 to listOf(child)))

            val formattedDate = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(1672531200000L))
            assertEquals(
                listOf("1", "", formattedDate, "'=1+1", "150.0", "expense", "'+cat", "'@acct", "'-paid in cash", "false", "'=tag"),
                rows[0],
            )
            assertEquals(
                listOf("2", "", formattedDate, "'\tTab", "150.0", "expense", "Split Transaction", "Savings", "", "false", ""),
                rows[1],
            )
            assertEquals(
                listOf("", "2", formattedDate, "'=SUM(A1)", "150.0", "expense", "'-Split Cat", "Savings", "'=SUM(A1)", "false", ""),
                rows[2],
            )
        }

    @Test
    fun `exportToCsvString keeps safe apostrophes and empty values and quotes carriage returns`() =
        runTest {
            val csv =
                exportCsvCells(
                    csvDetails(id = 1, description = "'Tis", notes = ""),
                    csvDetails(id = 2, description = "'", notes = "'=x"),
                    csvDetails(id = 3, description = "''=y", notes = "a\rb"),
                )

            assertEquals(listOf("'Tis", ""), listOf(csv[0][3], csv[0][8]))
            assertEquals(listOf("'", "''=x"), listOf(csv[1][3], csv[1][8]))
            assertEquals(listOf("'''=y", "\"a\rb\""), listOf(csv[2][3], csv[2][8]))
        }

    @Test
    fun `restoreCsvFormulaField removes only the apostrophe added before a formula trigger`() {
        val cases =
            mapOf(
                "'=x" to "=x",
                "'-x" to "-x",
                "'@x" to "@x",
                "'+x" to "+x",
                "'\tx" to "\tx",
                "'\rx" to "\rx",
                "''=x" to "'=x",
                "'''=x" to "''=x",
                "''Tis" to "''Tis",
                "''" to "''",
                "'Tis" to "'Tis",
                "'" to "'",
                "plain" to "plain",
                "=x" to "=x",
                "" to "",
            )

        cases.forEach { (input, expected) ->
            assertEquals(expected, DataExportService.restoreCsvFormulaField(input), "input=$input")
        }
    }
}
