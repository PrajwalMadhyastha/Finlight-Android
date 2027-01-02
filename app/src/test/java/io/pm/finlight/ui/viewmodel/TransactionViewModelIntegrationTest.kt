package io.pm.finlight.ui.viewmodel

import android.app.Application
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.*
import io.pm.finlight.core.*
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.data.db.entity.MergeType
import io.pm.finlight.data.repository.TripRepository
import io.pm.finlight.domain.usecase.LinkedReimbursementAnchorMergeException
import io.pm.finlight.domain.usecase.LinkedReimbursementChildMergeException
import io.pm.finlight.domain.usecase.ManageReimbursementUseCase
import io.pm.finlight.domain.usecase.ReimbursedChildMergeException
import io.pm.finlight.domain.usecase.ResolveCatchupTravelSettingsUseCase
import io.pm.finlight.domain.usecase.ReimbursedNetIncomeMergeException
import io.pm.finlight.domain.usecase.SplitOrPendingMergeException
import io.pm.finlight.utils.TestDispatcherProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TransactionViewModelIntegrationTest : BaseViewModelTest() {
    private lateinit var db: AppDatabase
    private lateinit var viewModel: TransactionViewModel

    // Real Repositories
    private lateinit var transactionRepository: TransactionRepository
    private lateinit var accountRepository: AccountRepository
    private lateinit var categoryRepository: CategoryRepository
    private lateinit var tagRepository: TagRepository
    private lateinit var merchantRenameRuleRepository: MerchantRenameRuleRepository
    private lateinit var merchantCategoryMappingRepository: MerchantCategoryMappingRepository
    private lateinit var merchantMappingRepository: MerchantMappingRepository
    private lateinit var splitTransactionRepository: SplitTransactionRepository
    private lateinit var mergeTransactionsUseCase: io.pm.finlight.domain.usecase.MergeTransactionsUseCase

    // Mocked Repositories (Non-DB / External)
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var smsRepository: SmsRepository

    @Before
    override fun setup() {
        super.setup()

        val context = ApplicationProvider.getApplicationContext<Application>()

        // 1. Initialize real in-memory Room Database
        db =
            Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries() // Allowed for testing
                .build()
        // TransactionViewModel's default ManageReimbursementUseCase resolves AppDatabase.getInstance through
        // ServiceLocator; point it at this in-memory database instead of relying on another test's instance.
        AppDatabase.setTestInstance(db)

        // 2. Initialize Mock Repositories
        settingsRepository = mockk(relaxed = true)
        smsRepository = mockk(relaxed = true)

        // Setup default mocks for SettingsRepository so flows don't hang
        every { settingsRepository.getTravelModeSettings() } returns flowOf(null)
        every { settingsRepository.getPrivacyModeEnabled() } returns flowOf(false)
        every { settingsRepository.getOverallBudgetForMonth(any(), any()) } returns flowOf(0f)

        // 3. Initialize Real Repositories with DB DAOs
        tagRepository = TagRepository(db.tagDao(), db.transactionQueryDao())
        transactionRepository =
            TransactionRepository(
                transactionWriteDao = db.transactionWriteDao(),
                transactionQueryDao = db.transactionQueryDao(),
                transactionAnalyticsDao = db.transactionAnalyticsDao(),
                transactionReimbursementDao = db.transactionReimbursementDao(),
                db = db,
            )
        accountRepository = AccountRepository(db)
        categoryRepository = CategoryRepository(db.categoryDao())
        merchantRenameRuleRepository = MerchantRenameRuleRepository(db.merchantRenameRuleDao())
        merchantCategoryMappingRepository = MerchantCategoryMappingRepository(db.merchantCategoryMappingDao())
        merchantMappingRepository = MerchantMappingRepository(db.merchantMappingDao())
        splitTransactionRepository = SplitTransactionRepository(db.splitTransactionDao(), db.transactionWriteDao())
        mergeTransactionsUseCase =
            io.pm.finlight.domain.usecase.MergeTransactionsUseCase(
                transactionQueryDao = db.transactionQueryDao(),
                transactionWriteDao = db.transactionWriteDao(),
                transactionReimbursementDao = db.transactionReimbursementDao(),
                mergeRecordDao = db.mergeRecordDao(),
                deletedSmsHashDao = db.deletedSmsHashDao(),
                db = db,
            )

        // 4. Initialize ViewModel
        val resolveTravelModeTagUseCase = io.pm.finlight.domain.usecase.ResolveTravelModeTagUseCase(tagRepository)
        viewModel =
            TransactionViewModel(
                application = context,
                transactionRepository = transactionRepository,
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                tagRepository = tagRepository,
                settingsRepository = settingsRepository,
                smsRepository = smsRepository,
                merchantRenameRuleRepository = merchantRenameRuleRepository,
                merchantCategoryMappingRepository = merchantCategoryMappingRepository,
                merchantMappingRepository = merchantMappingRepository,
                splitTransactionRepository = splitTransactionRepository,
                resolveTravelModeTagUseCase = resolveTravelModeTagUseCase,
                mergeTransactionsUseCase = mergeTransactionsUseCase,
                resolveCatchupTravelSettingsUseCase = ResolveCatchupTravelSettingsUseCase(TripRepository(db.tripDao())),
            )
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `add transaction successfully updates transactionsForSelectedMonth flow`() =
        runTest {
            // Arrange: Pre-seed required entities (Account and Category)
            db.accountDao().insert(Account(id = 1, name = "Test Wallet", type = "Wallet"))
            db.categoryDao().insert(Category(id = 1, name = "Food", iconKey = "food", colorKey = "red"))

            // Wait for initial flows to settle
            advanceUntilIdle()

            // Act: Save a new transaction using the ViewModel's method
            var onSaveCalled = false
            viewModel.onSaveTapped(
                description = "Test Integration Meal",
                amountStr = "120.50",
                accountId = 1,
                categoryId = 1,
                notes = "Delicious",
                date = System.currentTimeMillis(),
                transactionType = "expense",
                imageUris = emptyList(),
            ) {
                onSaveCalled = true
            }

            advanceUntilIdle()
            assertTrue("Callback should be invoked upon successful save", onSaveCalled)

            // Assert: The transactionsForSelectedMonth Flow should emit the new data from the DB
            viewModel.transactionsForSelectedMonth.test(timeout = 5.seconds) {
                // Turbine will emit the current state.
                // Depending on when it collects, it might emit an empty list first, then the populated list.
                var latestEmissions = awaitItem()

                // If the first emission is empty (initial state), wait for the next one containing the data
                if (latestEmissions.isEmpty()) {
                    latestEmissions = awaitItem()
                }

                assertEquals("Should have exactly 1 transaction", 1, latestEmissions.size)

                val savedTxnDetails = latestEmissions.first()
                assertEquals("Test Integration Meal", savedTxnDetails.transaction.description)
                assertEquals(120.50, savedTxnDetails.transaction.amount, 0.0)
                assertEquals("Delicious", savedTxnDetails.transaction.notes)
                assertEquals("Test Wallet", savedTxnDetails.accountName)
                assertEquals("Food", savedTxnDetails.categoryName)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `feature transaction merge correctly deletes child and records smsHash`() =
        runTest {
            // Arrange
            db.accountDao().insert(Account(id = 1, name = "Test Wallet", type = "Wallet"))
            db.categoryDao().insert(Category(id = 1, name = "Food", iconKey = "food", colorKey = "red"))

            val parentTxnId =
                transactionRepository.insertTransactionWithTagsAndImages(
                    Transaction(
                        description = "Parent",
                        amount = 100.0,
                        date = System.currentTimeMillis(),
                        accountId = 1,
                        categoryId = 1,
                        notes = "Parent note",
                        transactionType = TransactionType.EXPENSE
                    ),
                    emptySet(),
                    emptyList()
                ).toLong()

            val childTxnId =
                transactionRepository.insertTransactionWithTagsAndImages(
                    Transaction(
                        description = "Child",
                        amount = 50.0,
                        date = System.currentTimeMillis(),
                        accountId = 1,
                        categoryId = 1,
                        notes = "Child note",
                        transactionType = TransactionType.EXPENSE,
                        sourceSmsHash = "xyz_hash_123"
                    ),
                    emptySet(),
                    emptyList()
                ).toLong()

            // Act
            mergeTransactionsUseCase(parentTxnId.toInt(), childTxnId.toInt())

            // Assert
            val deletedHashes = db.deletedSmsHashDao().getAllHashes()
            assertTrue("Deleted hash should be recorded", deletedHashes.contains("xyz_hash_123"))

            val parentTxn = transactionRepository.getTransactionSync(parentTxnId.toInt())
            assertNotNull(parentTxn)
            assertEquals(150.0, parentTxn?.amount ?: 0.0, 0.0)

            val childTxn = transactionRepository.getTransactionSync(childTxnId.toInt())
            assertNull("Child should be deleted", childTxn)
        }

    // ── Manual Merge Integration Tests ───────────────────────────────────────
    //
    // These tests exercise manualMergeTransactions / unmergeTransactions against
    // the real in-memory Room database, covering FK constraints, the mergeGroupId
    // index, and the cascade delete on the merge_records table.

    @Test
    fun `integration manualMergeTransactions merges N children into anchor in real DB`() =
        runTest {
            // Arrange
            db.accountDao().insert(Account(id = 1, name = "Test Wallet", type = "Wallet"))
            db.categoryDao().insert(Category(id = 1, name = "Food", iconKey = "food", colorKey = "red"))

            val anchorId =
                transactionRepository.insertTransactionWithTagsAndImages(
                    Transaction(
                        description = "Anchor",
                        amount = 100.0,
                        date = System.currentTimeMillis() - 3000L,
                        accountId = 1,
                        categoryId = 1,
                        notes = "anchor-note",
                        transactionType = TransactionType.EXPENSE,
                    ),
                    emptySet(),
                    emptyList(),
                ).toInt()

            val child1Id =
                transactionRepository.insertTransactionWithTagsAndImages(
                    Transaction(
                        description = "Child One",
                        amount = 60.0,
                        date = System.currentTimeMillis() - 2000L,
                        accountId = 1,
                        categoryId = 1,
                        notes = "child-note-1",
                        transactionType = TransactionType.EXPENSE,
                        sourceSmsHash = "sms_hash_child1",
                    ),
                    emptySet(),
                    emptyList(),
                ).toInt()

            val child2Id =
                transactionRepository.insertTransactionWithTagsAndImages(
                    Transaction(
                        description = "Child Two",
                        amount = 40.0,
                        date = System.currentTimeMillis() - 1000L,
                        accountId = 1,
                        categoryId = 1,
                        notes = null,
                        transactionType = TransactionType.EXPENSE,
                    ),
                    emptySet(),
                    emptyList(),
                ).toInt()

            // Act
            mergeTransactionsUseCase.manualMerge(anchorId, listOf(child1Id, child2Id))

            advanceUntilIdle()

            // Assert: anchor amount = 100 + 60 + 40 = 200 (all expense)
            val anchor = transactionRepository.getTransactionSync(anchorId)
            assertNotNull("Anchor must still exist", anchor)
            assertEquals("Net amount must be summed", 200.0, anchor!!.amount, 0.001)

            // Assert: both children are deleted
            assertNull("Child 1 must be deleted", transactionRepository.getTransactionSync(child1Id))
            assertNull("Child 2 must be deleted", transactionRepository.getTransactionSync(child2Id))

            // Assert: two MergeRecords written, sharing a non-blank groupId
            val records = db.mergeRecordDao().getAll()
            assertEquals("Two MergeRecords should exist", 2, records.size)
            val groupIds = records.map { it.mergeGroupId }.toSet()
            assertEquals("All records share one non-blank groupId", 1, groupIds.size)
            assertTrue("groupId must not be blank", groupIds.first().isNotBlank())
            assertTrue("All records have mergeType=MANUAL", records.all { it.mergeType == MergeType.MANUAL })

            // Assert: child SMS hash recorded in deny-list
            val deletedHashes = db.deletedSmsHashDao().getAllHashes()
            assertTrue("SMS hash of child1 should be in deny-list", deletedHashes.contains("sms_hash_child1"))

            // Assert: anchor notes contain the structured [Merged] prefix for each child
            val anchorNotes = anchor.notes ?: ""
            assertTrue("Notes should contain [Merged] tag for Child One", anchorNotes.contains("[Merged] Child One"))
            assertTrue("Notes should contain [Merged] tag for Child Two", anchorNotes.contains("[Merged] Child Two"))
        }

    @Test
    fun `integration unmergeTransactions fully reverses a manual merge in real DB`() =
        runTest {
            // Arrange: seed and merge first
            db.accountDao().insert(Account(id = 1, name = "Test Wallet", type = "Wallet"))
            db.categoryDao().insert(Category(id = 1, name = "Food", iconKey = "food", colorKey = "red"))

            val anchorId =
                transactionRepository.insertTransactionWithTagsAndImages(
                    Transaction(
                        description = "Anchor",
                        amount = 200.0,
                        date = System.currentTimeMillis() - 2000L,
                        accountId = 1,
                        categoryId = 1,
                        notes = "original-note",
                        transactionType = TransactionType.EXPENSE,
                    ),
                    emptySet(),
                    emptyList(),
                ).toInt()

            val child1Id =
                transactionRepository.insertTransactionWithTagsAndImages(
                    Transaction(
                        description = "Child A",
                        amount = 75.0,
                        date = System.currentTimeMillis() - 1000L,
                        accountId = 1,
                        categoryId = 1,
                        notes = null,
                        transactionType = TransactionType.EXPENSE,
                        sourceSmsHash = "undo_hash_A",
                    ),
                    emptySet(),
                    emptyList(),
                ).toInt()

            val child2Id =
                transactionRepository.insertTransactionWithTagsAndImages(
                    Transaction(
                        description = "Child B",
                        amount = 25.0,
                        date = System.currentTimeMillis(),
                        accountId = 1,
                        categoryId = 1,
                        notes = "child-b-note",
                        transactionType = TransactionType.EXPENSE,
                    ),
                    emptySet(),
                    emptyList(),
                ).toInt()

            mergeTransactionsUseCase.manualMerge(anchorId, listOf(child1Id, child2Id))
            advanceUntilIdle()

            // Verify pre-condition: anchor exists, children deleted
            assertEquals(300.0, transactionRepository.getTransactionSync(anchorId)!!.amount, 0.001)
            assertNull(transactionRepository.getTransactionSync(child1Id))
            assertNull(transactionRepository.getTransactionSync(child2Id))

            // Act: unmerge
            mergeTransactionsUseCase.unmerge(anchorId)
            advanceUntilIdle()

            // Assert: anchor restored to original values
            val restoredAnchor = transactionRepository.getTransactionSync(anchorId)
            assertNotNull("Anchor must still exist after unmerge", restoredAnchor)
            assertEquals("Anchor amount must be restored", 200.0, restoredAnchor!!.amount, 0.001)
            assertEquals("Anchor notes must be restored", "original-note", restoredAnchor.notes)

            // Assert: both children re-inserted with correct descriptions
            val allTxns = db.transactionQueryDao().getAllTransactionsSimple().first()
            val childDescs = allTxns.map { it.description }
            assertTrue("Child A must be re-inserted", childDescs.contains("Child A"))
            assertTrue("Child B must be re-inserted", childDescs.contains("Child B"))

            // Assert: all MergeRecords cleaned up
            assertEquals("No MergeRecords should remain", 0, db.mergeRecordDao().getAll().size)

            // Assert: SMS deny-list entry for child A removed
            assertFalse(
                "SMS hash should be removed from deny-list after unmerge",
                db.deletedSmsHashDao().getAllHashes().contains("undo_hash_A"),
            )
        }

    // ── Issue #519 F4: reimbursed anchors keep the signed reimbursement convention ──

    private suspend fun insertTransaction(
        description: String,
        amount: Double,
        type: TransactionType,
        sourceSmsHash: String? = null,
        isSplit: Boolean = false,
        status: TransactionStatus = TransactionStatus.CONFIRMED,
        date: Long = System.currentTimeMillis(),
    ): Int =
        transactionRepository.insertTransactionWithTagsAndImages(
            Transaction(
                description = description,
                amount = amount,
                date = date,
                accountId = 1,
                categoryId = 1,
                notes = null,
                transactionType = type,
                sourceSmsHash = sourceSmsHash,
                isSplit = isSplit,
                status = status,
            ),
            emptySet(),
            emptyList(),
        ).toInt()

    /** Seeds an EXPENSE of [expenseAmount] with a linked INCOME reimbursement of [reimbursedAmount]; returns (expenseId, reimbursementId). */
    private suspend fun seedLinkedReimbursement(
        expenseAmount: Double,
        reimbursedAmount: Double,
        reimbursementSmsHash: String? = null,
    ): Pair<Int, Int> {
        db.accountDao().insert(Account(id = 1, name = "Test Wallet", type = "Wallet"))
        db.categoryDao().insert(Category(id = 1, name = "Food", iconKey = "food", colorKey = "red"))
        val anchorId = insertTransaction("Reimbursed Anchor", expenseAmount, TransactionType.EXPENSE)
        val reimbursementId =
            insertTransaction(
                "Reimbursement",
                reimbursedAmount,
                TransactionType.INCOME,
                sourceSmsHash = reimbursementSmsHash,
            )
        ManageReimbursementUseCase(
            transactionQueryDao = db.transactionQueryDao(),
            transactionWriteDao = db.transactionWriteDao(),
            transactionReimbursementDao = db.transactionReimbursementDao(),
            db = db,
            dispatcherProvider = TestDispatcherProvider(testDispatcher),
        ).linkReimbursement(incomeId = reimbursementId, expenseId = anchorId)
        return anchorId to reimbursementId
    }

    /** Seeds an EXPENSE of [expenseAmount] with a linked INCOME reimbursement of [reimbursedAmount]; returns the expense id. */
    private suspend fun seedReimbursedAnchor(
        expenseAmount: Double,
        reimbursedAmount: Double,
    ): Int = seedLinkedReimbursement(expenseAmount, reimbursedAmount).first

    private suspend fun assertAnchor(
        anchorId: Int,
        amount: Double,
    ) {
        val anchor = transactionRepository.getTransactionSync(anchorId)!!
        assertEquals(amount, anchor.amount, 0.001)
        assertEquals(TransactionType.EXPENSE, anchor.transactionType)
    }

    @Test
    fun `integration manualMerge rejects reimbursed anchor whose merged result is net income and leaves data intact`() =
        runTest {
            val anchorId = seedReimbursedAnchor(expenseAmount = 30.0, reimbursedAmount = 20.0)
            assertAnchor(anchorId, 10.0)
            val childId = insertTransaction("Big Income", 100.0, TransactionType.INCOME)

            assertFailsWith<ReimbursedNetIncomeMergeException> {
                mergeTransactionsUseCase.manualMerge(anchorId, listOf(childId))
            }

            assertAnchor(anchorId, 10.0)
            assertNotNull("Child must survive a rejected merge", transactionRepository.getTransactionSync(childId))
            assertTrue("No merge record may be written", db.mergeRecordDao().getAll().isEmpty())

            mergeTransactionsUseCase.unmerge(anchorId)
            assertAnchor(anchorId, 10.0)
        }

    @Test
    fun `integration manualMerge then unmerge with reimbursed anchor and net expense restores exact original amount`() =
        runTest {
            val anchorId = seedReimbursedAnchor(expenseAmount = 100.0, reimbursedAmount = 30.0)
            assertAnchor(anchorId, 70.0)
            val childId = insertTransaction("Extra Expense", 40.0, TransactionType.EXPENSE)

            mergeTransactionsUseCase.manualMerge(anchorId, listOf(childId))
            assertAnchor(anchorId, 110.0)

            mergeTransactionsUseCase.unmerge(anchorId)
            assertAnchor(anchorId, 70.0)
            assertNotNull(
                "Child must be re-inserted",
                db.transactionQueryDao().getAllTransactionsSimple().first().find { it.description == "Extra Expense" },
            )
        }

    // ── Issue #539: a child with linked reimbursements is never merged away ──

    /** Seeds a reimbursed expense (100 - 30 = 70) as the child and a plain 50.0 expense as the anchor. */
    private suspend fun seedReimbursedChildAndAnchor(): Pair<Int, Int> {
        val childId = seedReimbursedAnchor(expenseAmount = 100.0, reimbursedAmount = 30.0)
        val anchorId = insertTransaction("Anchor", 50.0, TransactionType.EXPENSE)
        return anchorId to childId
    }

    private suspend fun assertAnchorUnchangedAndNoMergeRecord(
        anchorId: Int,
        expectedAmount: Double,
        expectedType: TransactionType? = null,
    ) {
        val anchor = transactionRepository.getTransactionSync(anchorId)!!
        assertEquals(expectedAmount, anchor.amount, 0.001)
        expectedType?.let { assertEquals(it, anchor.transactionType) }
        assertNull("Anchor notes must be unchanged", anchor.notes)
        assertTrue("No merge record may be written", db.mergeRecordDao().getAll().isEmpty())
    }

    private suspend fun assertReimbursedChildMergeRefused(
        anchorId: Int,
        childId: Int,
    ) {
        val child = transactionRepository.getTransactionSync(childId)
        assertNotNull("Reimbursed child must survive a refused merge", child)
        assertEquals(70.0, child!!.amount, 0.001)
        assertFalse("Refused merge must not flag the child as merged", child.mergeDismissed)
        assertEquals(
            "Reimbursement must stay linked to the child",
            1,
            db.transactionReimbursementDao().getReimbursementsCountSync(childId),
        )
        val all = db.transactionQueryDao().getAllTransactionsSimple().first()
        val existingIds = all.map { it.id }.toSet()
        all.mapNotNull { it.parentReimbursementId }.forEach { parentId ->
            assertTrue("parentReimbursementId=$parentId points at a deleted transaction", parentId in existingIds)
        }
        assertAnchorUnchangedAndNoMergeRecord(anchorId, 50.0)
    }

    @Test
    fun `integration manualMerge refuses a child with linked reimbursements and writes nothing`() =
        runTest {
            val (anchorId, childId) = seedReimbursedChildAndAnchor()

            assertFailsWith<ReimbursedChildMergeException> {
                mergeTransactionsUseCase.manualMerge(anchorId, listOf(childId))
            }

            assertReimbursedChildMergeRefused(anchorId, childId)
        }

    @Test
    fun `integration autoMerge refuses a child with linked reimbursements and writes nothing`() =
        runTest {
            val (anchorId, childId) = seedReimbursedChildAndAnchor()

            assertFailsWith<ReimbursedChildMergeException> {
                mergeTransactionsUseCase(anchorId, childId)
            }

            assertReimbursedChildMergeRefused(anchorId, childId)
        }

    // ── Issue #548: a linked reimbursement is never merged away ──

    private suspend fun assertLinkedReimbursementMergeRefused(
        expenseId: Int,
        incomeId: Int,
        anchorId: Int,
        anchorAmount: Double,
        anchorType: TransactionType,
    ) {
        val expense = transactionRepository.getTransactionSync(expenseId)!!
        assertEquals(700.0, expense.amount, 0.001)
        assertEquals(TransactionType.EXPENSE, expense.transactionType)
        val income = transactionRepository.getTransactionSync(incomeId)
        assertNotNull("Linked reimbursement must survive a refused merge", income)
        assertEquals(300.0, income!!.amount, 0.001)
        assertEquals(expenseId, income.parentReimbursementId)
        assertTrue("Linked reimbursement must stay excluded", income.isExcluded)
        assertFalse("Refused merge must not flag the reimbursement as merged", income.mergeDismissed)
        assertAnchorUnchangedAndNoMergeRecord(anchorId, anchorAmount, anchorType)
        val hashes = db.deletedSmsHashDao().getAllHashes()
        assertFalse("Refused merge must not insert deleted SMS hash", hashes.contains(REIMBURSEMENT_SMS_HASH))
        assertTrue("No deleted SMS hashes may be written", hashes.isEmpty())
    }

    @Test
    fun `integration manualMerge refuses merging a linked reimbursement into its own expense and writes nothing`() =
        runTest {
            val (expenseId, incomeId) =
                seedLinkedReimbursement(1000.0, 300.0, reimbursementSmsHash = REIMBURSEMENT_SMS_HASH)

            assertFailsWith<LinkedReimbursementChildMergeException> {
                mergeTransactionsUseCase.manualMerge(expenseId, listOf(incomeId))
            }

            assertLinkedReimbursementMergeRefused(expenseId, incomeId, expenseId, 700.0, TransactionType.EXPENSE)
        }

    @Test
    fun `integration manualMerge refuses merging a linked reimbursement into an unrelated income and writes nothing`() =
        runTest {
            val (expenseId, incomeId) =
                seedLinkedReimbursement(1000.0, 300.0, reimbursementSmsHash = REIMBURSEMENT_SMS_HASH)
            val salaryId = insertTransaction("Salary", 500.0, TransactionType.INCOME)

            assertFailsWith<LinkedReimbursementChildMergeException> {
                mergeTransactionsUseCase.manualMerge(salaryId, listOf(incomeId))
            }

            assertLinkedReimbursementMergeRefused(expenseId, incomeId, salaryId, 500.0, TransactionType.INCOME)
        }

    @Test
    fun `integration autoMerge refuses a linked reimbursement child and writes nothing`() =
        runTest {
            val (expenseId, incomeId) =
                seedLinkedReimbursement(1000.0, 300.0, reimbursementSmsHash = REIMBURSEMENT_SMS_HASH)
            val salaryId = insertTransaction("Salary", 500.0, TransactionType.INCOME)

            assertFailsWith<LinkedReimbursementChildMergeException> {
                mergeTransactionsUseCase(parentTxnId = salaryId, childTxnId = incomeId)
            }

            assertLinkedReimbursementMergeRefused(expenseId, incomeId, salaryId, 500.0, TransactionType.INCOME)
        }

    // ── Issue #572: linked reimbursement anchor/parent and split/pending/skipped merges are refused ──

    private fun reimbursementUseCase() =
        ManageReimbursementUseCase(
            transactionQueryDao = db.transactionQueryDao(),
            transactionWriteDao = db.transactionWriteDao(),
            transactionReimbursementDao = db.transactionReimbursementDao(),
            db = db,
            dispatcherProvider = TestDispatcherProvider(testDispatcher),
        )

    private suspend fun assertLinkedReimbursementAnchorRefused(
        expenseId: Int,
        expectedExpenseAmount: Double,
        reimbursementId: Int,
        expectedReimbursementAmount: Double,
        childId: Int,
        expectedChildAmount: Double,
        expectedChildType: TransactionType,
    ) {
        val expense = transactionRepository.getTransactionSync(expenseId)!!
        assertEquals(expectedExpenseAmount, expense.amount, 0.001)
        val reimbursement = transactionRepository.getTransactionSync(reimbursementId)!!
        assertEquals(expectedReimbursementAmount, reimbursement.amount, 0.001)
        assertEquals(TransactionType.INCOME, reimbursement.transactionType)
        assertEquals(expenseId, reimbursement.parentReimbursementId)
        assertTrue("Linked reimbursement anchor must stay excluded", reimbursement.isExcluded)
        val child = transactionRepository.getTransactionSync(childId)
        assertNotNull("Child must survive a refused anchor merge", child)
        assertEquals(expectedChildAmount, child!!.amount, 0.001)
        assertEquals(expectedChildType, child.transactionType)
        assertFalse("Refused merge must not flag child as merged", child.mergeDismissed)
        assertTrue("No merge record may be written", db.mergeRecordDao().getAllForParentAnyType(reimbursementId).isEmpty())
        assertTrue("No deleted SMS hashes may be written", db.deletedSmsHashDao().getAllHashes().isEmpty())
    }

    @Test
    fun `integration manualMerge refuses a linked reimbursement anchor and unlink still restores the expense`() =
        runTest {
            val (expenseId, reimbursementId) = seedLinkedReimbursement(1000.0, 500.0)
            val otherIncomeId = insertTransaction("Other Income", 300.0, TransactionType.INCOME, sourceSmsHash = CHILD_SMS_HASH)

            assertFailsWith<LinkedReimbursementAnchorMergeException> {
                mergeTransactionsUseCase.manualMerge(reimbursementId, listOf(otherIncomeId))
            }

            assertLinkedReimbursementAnchorRefused(expenseId, 500.0, reimbursementId, 500.0, otherIncomeId, 300.0, TransactionType.INCOME)

            reimbursementUseCase().unlinkReimbursement(reimbursementId)
            assertAnchor(expenseId, 1000.0)
        }

    @Test
    fun `integration manualMerge refuses merging an income into a linked reimbursement anchor`() =
        runTest {
            val (expenseId, reimbursementId) = seedLinkedReimbursement(1000.0, 300.0)
            val otherIncomeId = insertTransaction("Other Income", 100.0, TransactionType.INCOME, sourceSmsHash = CHILD_SMS_HASH)

            assertFailsWith<LinkedReimbursementAnchorMergeException> {
                mergeTransactionsUseCase.manualMerge(reimbursementId, listOf(otherIncomeId))
            }

            assertLinkedReimbursementAnchorRefused(expenseId, 700.0, reimbursementId, 300.0, otherIncomeId, 100.0, TransactionType.INCOME)
        }

    @Test
    fun `integration manualMerge refuses a larger expense child into a linked reimbursement anchor`() =
        runTest {
            val (expenseId, reimbursementId) = seedLinkedReimbursement(1000.0, 300.0)
            val largerExpenseId = insertTransaction("Larger Expense", 400.0, TransactionType.EXPENSE, sourceSmsHash = CHILD_SMS_HASH)

            assertFailsWith<LinkedReimbursementAnchorMergeException> {
                mergeTransactionsUseCase.manualMerge(reimbursementId, listOf(largerExpenseId))
            }

            assertLinkedReimbursementAnchorRefused(expenseId, 700.0, reimbursementId, 300.0, largerExpenseId, 400.0, TransactionType.EXPENSE)
        }

    @Test
    fun `integration autoMerge refuses a passed-in parent that is a linked reimbursement`() =
        runTest {
            val (expenseId, reimbursementId) = seedLinkedReimbursement(1000.0, 300.0)
            val otherIncomeId = insertTransaction("Other Income", 100.0, TransactionType.INCOME, sourceSmsHash = CHILD_SMS_HASH)

            assertFailsWith<LinkedReimbursementAnchorMergeException> {
                mergeTransactionsUseCase.autoMerge(parentTxnId = reimbursementId, childTxnId = otherIncomeId)
            }

            assertLinkedReimbursementAnchorRefused(expenseId, 700.0, reimbursementId, 300.0, otherIncomeId, 100.0, TransactionType.INCOME)
        }

    private suspend fun seedBasicAccountAndCategory() {
        db.accountDao().insert(Account(id = 1, name = "Test Wallet", type = "Wallet"))
        db.categoryDao().insert(Category(id = 1, name = "Food", iconKey = "food", colorKey = "red"))
    }

    /** Inserts a split EXPENSE row with one [SPLIT_ROW_AMOUNT] split and returns its id. */
    private suspend fun insertSplitTransaction(
        description: String,
        amount: Double,
        sourceSmsHash: String? = null,
        date: Long = System.currentTimeMillis(),
    ): Int {
        val id = insertTransaction(description, amount, TransactionType.EXPENSE, sourceSmsHash, isSplit = true, date = date)
        db.splitTransactionDao().insertAll(
            listOf(SplitTransaction(parentTransactionId = id, amount = SPLIT_ROW_AMOUNT, categoryId = 1, notes = null)),
        )
        return id
    }

    private suspend fun assertSplitRowsUntouched(splitParentId: Int) {
        val splits = db.splitTransactionDao().getSplitsForParentSimple(splitParentId)
        assertEquals("Split rows must remain untouched", 1, splits.size)
        assertEquals(SPLIT_ROW_AMOUNT, splits.first().splitTransaction.amount, 0.001)
    }

    private suspend fun assertChildSurvivedAndNoHashRecorded(childId: Int) {
        val child = transactionRepository.getTransactionSync(childId)
        assertNotNull("Child must survive a refused merge", child)
        assertFalse("Refused merge must not flag the child as merged", child!!.mergeDismissed)
        assertTrue("No SMS hash may be deny-listed", db.deletedSmsHashDao().getAllHashes().isEmpty())
    }

    /** Runs [merge], expects [SplitOrPendingMergeException], and checks that nothing was written. */
    private suspend fun assertMergeRefusedAsSplitOrPending(
        anchorId: Int,
        anchorAmount: Double,
        childId: Int,
        splitParentId: Int? = null,
        merge: suspend () -> Unit,
    ) {
        assertFailsWith<SplitOrPendingMergeException> { merge() }
        assertAnchorUnchangedAndNoMergeRecord(anchorId, anchorAmount)
        assertChildSurvivedAndNoHashRecorded(childId)
        splitParentId?.let { assertSplitRowsUntouched(it) }
    }

    private suspend fun assertSplitAnchorMergeRefused(merge: suspend (anchorId: Int, childId: Int) -> Unit) {
        seedBasicAccountAndCategory()
        val splitAnchorId = insertSplitTransaction("Cafe", 100.0)
        val childId = insertTransaction("Cafe", 50.0, TransactionType.EXPENSE, sourceSmsHash = CHILD_SMS_HASH)
        assertMergeRefusedAsSplitOrPending(splitAnchorId, 100.0, childId, splitParentId = splitAnchorId) {
            merge(splitAnchorId, childId)
        }
    }

    private suspend fun assertSplitChildMergeRefused(merge: suspend (anchorId: Int, childId: Int) -> Unit) {
        seedBasicAccountAndCategory()
        val anchorId = insertTransaction("Cafe", 100.0, TransactionType.EXPENSE)
        val splitChildId = insertSplitTransaction("Cafe", 50.0, sourceSmsHash = CHILD_SMS_HASH)
        assertMergeRefusedAsSplitOrPending(anchorId, 100.0, splitChildId, splitParentId = splitChildId) {
            merge(anchorId, splitChildId)
        }
    }

    /** Runs the (PENDING, SKIPPED) x (anchor blocked, child blocked) matrix through [merge]. */
    private suspend fun assertStatusBlockedMergesRefused(merge: suspend (anchorId: Int, childId: Int) -> Unit) {
        seedBasicAccountAndCategory()
        listOf(TransactionStatus.PENDING, TransactionStatus.SKIPPED).forEach { blockedStatus ->
            val blockedAnchorId = insertTransaction("Blocked $blockedStatus", 100.0, TransactionType.EXPENSE, status = blockedStatus)
            val confirmedChildId =
                insertTransaction("Confirmed Child $blockedStatus", 50.0, TransactionType.EXPENSE, sourceSmsHash = "hash_confirmed_$blockedStatus")
            assertMergeRefusedAsSplitOrPending(blockedAnchorId, 100.0, confirmedChildId) { merge(blockedAnchorId, confirmedChildId) }

            val confirmedAnchorId = insertTransaction("Confirmed Anchor $blockedStatus", 100.0, TransactionType.EXPENSE)
            val blockedChildId =
                insertTransaction(
                    "Blocked Child $blockedStatus",
                    50.0,
                    TransactionType.EXPENSE,
                    sourceSmsHash = "hash_blocked_$blockedStatus",
                    status = blockedStatus,
                )
            assertMergeRefusedAsSplitOrPending(confirmedAnchorId, 100.0, blockedChildId) { merge(confirmedAnchorId, blockedChildId) }
        }
    }

    private suspend fun manualMergeOne(
        anchorId: Int,
        childId: Int,
    ) = mergeTransactionsUseCase.manualMerge(anchorId, listOf(childId))

    private suspend fun autoMergeOne(
        parentId: Int,
        childId: Int,
    ) = mergeTransactionsUseCase.autoMerge(parentTxnId = parentId, childTxnId = childId)

    @Test
    fun `integration manualMerge refuses a split anchor and leaves splits and db untouched`() =
        runTest { assertSplitAnchorMergeRefused(::manualMergeOne) }

    @Test
    fun `integration manualMerge refuses a split child and leaves splits and db untouched`() =
        runTest { assertSplitChildMergeRefused(::manualMergeOne) }

    @Test
    fun `integration manualMerge refuses PENDING and SKIPPED anchor or child and writes nothing`() =
        runTest { assertStatusBlockedMergesRefused(::manualMergeOne) }

    // ── Issue #582: notification merge (autoMerge) refuses split, pending and skipped rows ──

    @Test
    fun `integration autoMerge refuses a split child and leaves splits and db untouched`() =
        runTest { assertSplitChildMergeRefused(::autoMergeOne) }

    @Test
    fun `integration autoMerge refuses a split parent and leaves splits and db untouched`() =
        runTest { assertSplitAnchorMergeRefused(::autoMergeOne) }

    @Test
    fun `integration autoMerge refuses PENDING and SKIPPED parent or child and writes nothing`() =
        runTest { assertStatusBlockedMergesRefused(::autoMergeOne) }

    /** Seeds newer split, PENDING and SKIPPED "Cafe" rows an hour ago plus a "Cafe" child now; returns (blockedIds, childId). */
    private suspend fun seedBlockedAutoHealMatches(now: Long): Pair<List<Int>, Int> {
        val blockedDate = now - ONE_HOUR_MS
        val blockedIds =
            listOf(
                insertSplitTransaction("Cafe", 100.0, date = blockedDate),
                insertTransaction("Cafe", 100.0, TransactionType.EXPENSE, status = TransactionStatus.PENDING, date = blockedDate),
                insertTransaction("Cafe", 100.0, TransactionType.EXPENSE, status = TransactionStatus.SKIPPED, date = blockedDate),
            )
        val childId = insertTransaction("Cafe", 50.0, TransactionType.EXPENSE, sourceSmsHash = CHILD_SMS_HASH, date = now)
        return blockedIds to childId
    }

    private suspend fun assertBlockedRowsUnchanged(blockedIds: List<Int>) {
        blockedIds.forEach { id ->
            val row = transactionRepository.getTransactionSync(id)
            assertNotNull("Blocked row must survive", row)
            assertEquals(100.0, row!!.amount, 0.001)
            assertNull("Blocked row notes must be unchanged", row.notes)
        }
        assertSplitRowsUntouched(blockedIds.first())
    }

    @Test
    fun `integration autoMerge auto-heal skips split pending and skipped rows and merges into the older eligible match`() =
        runTest {
            seedBasicAccountAndCategory()
            val now = System.currentTimeMillis()
            val olderEligibleId = insertTransaction("Cafe", 100.0, TransactionType.EXPENSE, date = now - 2 * ONE_HOUR_MS)
            val (blockedIds, childId) = seedBlockedAutoHealMatches(now)

            mergeTransactionsUseCase.autoMerge(parentTxnId = MISSING_PARENT_ID, childTxnId = childId)

            assertEquals(150.0, transactionRepository.getTransactionSync(olderEligibleId)!!.amount, 0.001)
            assertNull("Merged child must be deleted", transactionRepository.getTransactionSync(childId))
            assertEquals(listOf(olderEligibleId), db.mergeRecordDao().getAll().map { it.parentTxnId })
            assertBlockedRowsUnchanged(blockedIds)
        }

    @Test
    fun `integration autoMerge auto-heal writes nothing when the only matches are split pending or skipped`() =
        runTest {
            seedBasicAccountAndCategory()
            val (blockedIds, childId) = seedBlockedAutoHealMatches(System.currentTimeMillis())

            mergeTransactionsUseCase.autoMerge(parentTxnId = MISSING_PARENT_ID, childTxnId = childId)

            assertTrue("No merge record may be written", db.mergeRecordDao().getAll().isEmpty())
            assertChildSurvivedAndNoHashRecorded(childId)
            assertBlockedRowsUnchanged(blockedIds)
        }

    private companion object {
        const val REIMBURSEMENT_SMS_HASH = "hash_548_reimbursement"
        const val CHILD_SMS_HASH = "hash_572_child"
        const val SPLIT_ROW_AMOUNT = 50.0
        const val ONE_HOUR_MS = 60 * 60 * 1000L
        const val MISSING_PARENT_ID = 999_999
    }
}
