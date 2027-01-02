package io.pm.finlight.domain.usecase

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Build
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.unmockkStatic
import io.pm.finlight.Account
import io.pm.finlight.BaseViewModelTest
import io.pm.finlight.Category
import io.pm.finlight.Tag
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionStatus
import io.pm.finlight.TransactionType
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.data.db.dao.AccountDao
import io.pm.finlight.data.db.dao.DeletedSmsHashDao
import io.pm.finlight.data.db.dao.MergeRecordDao
import io.pm.finlight.data.db.dao.TransactionQueryDao
import io.pm.finlight.data.db.dao.TransactionReimbursementDao
import io.pm.finlight.data.db.dao.TransactionWriteDao
import io.pm.finlight.data.db.entity.DeletedSmsHash
import io.pm.finlight.data.db.entity.MergeRecord
import io.pm.finlight.data.db.entity.MergeType
import io.pm.finlight.utils.TestDispatcherProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Mock
import org.mockito.Mockito.`when`
import org.mockito.Mockito.verify
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.robolectric.annotation.Config
import kotlin.reflect.KClass
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class MergeTransactionsUseCaseTest : BaseViewModelTest() {
    @Mock
    private lateinit var transactionQueryDao: TransactionQueryDao

    @Mock
    private lateinit var transactionWriteDao: TransactionWriteDao

    @Mock
    private lateinit var transactionReimbursementDao: TransactionReimbursementDao

    @Mock
    private lateinit var mergeRecordDao: MergeRecordDao

    @Mock
    private lateinit var deletedSmsHashDao: DeletedSmsHashDao

    @Mock
    private lateinit var accountDao: AccountDao

    @Mock
    private lateinit var db: AppDatabase

    private lateinit var useCase: MergeTransactionsUseCase

    @Before
    override fun setup() {
        super.setup()

        `when`(db.accountDao()).thenReturn(accountDao)
        `when`(transactionReimbursementDao.getReimbursementsCountSync(org.mockito.ArgumentMatchers.anyInt())).thenReturn(0)
        kotlinx.coroutines.test.runTest {
            org.mockito.kotlin.whenever(transactionQueryDao.getTagsForTransactionSimple(org.mockito.ArgumentMatchers.anyInt())).thenReturn(emptyList())
        }

        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { any<AppDatabase>().withTransaction<Any?>(any()) } coAnswers {
            val block = secondArg<suspend () -> Any?>()
            block()
        }

        useCase =
            MergeTransactionsUseCase(
                transactionQueryDao = transactionQueryDao,
                transactionWriteDao = transactionWriteDao,
                transactionReimbursementDao = transactionReimbursementDao,
                mergeRecordDao = mergeRecordDao,
                deletedSmsHashDao = deletedSmsHashDao,
                db = db,
            )
    }

    @After
    override fun tearDown() {
        unmockkAll()
        super.tearDown()
    }

    // ── Tests: AutoMerge ──────────────────────────────────────────────────────

    @Test
    fun `autoMerge with null parent auto-heals by finding recent transaction`() =
        runTest {
            val childTxn =
                Transaction(
                    id = 2,
                    description = "Amazon",
                    amount = 50.0,
                    date = 2000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = "Child note",
                    transactionType = TransactionType.EXPENSE,
                    sourceSmsHash = "hash123",
                )
            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(null)
            `when`(transactionQueryDao.getTransactionByIdSync(2)).thenReturn(childTxn)

            val newParent =
                Transaction(
                    id = 3,
                    description = "Amazon",
                    amount = 100.0,
                    date = 1000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = "Parent note",
                    transactionType = TransactionType.EXPENSE,
                )
            `when`(
                transactionQueryDao.findRecentTransactionForMerge(
                    merchant = "Amazon",
                    accountId = 1,
                    transactionType = TransactionType.EXPENSE,
                    timeWindowStart = 2000L - (3 * 60 * 60 * 1000L),
                    newTxnId = 2,
                ),
            ).thenReturn(newParent)

            useCase(parentTxnId = 1, childTxnId = 2, childSmsBody = "SMS body", childSmsDate = 3000L)

            verify(transactionWriteDao).updateAmount(3, 150.0)

            @Suppress("UNCHECKED_CAST")
            val notesCaptor = ArgumentCaptor.forClass(String::class.java) as ArgumentCaptor<String>
            verify(transactionWriteDao).updateNotes(eq(3), notesCaptor.capture())
            val capturedNotes = notesCaptor.value

            assertTrue(capturedNotes.contains("Parent note"))
            assertTrue(capturedNotes.contains("Merged on"))
            assertTrue(capturedNotes.contains("SMS body"))
            assertTrue(capturedNotes.contains("Child note"))

            verify(mergeRecordDao).insert(any())
            verify(deletedSmsHashDao).insert(eq(DeletedSmsHash(smsHash = "hash123")))
            verify(transactionWriteDao).delete(childTxn)
        }

    @Test
    fun `autoMerge with valid parent preserves child notes`() =
        runTest {
            val parentTxn =
                Transaction(
                    id = 1,
                    description = "Amazon",
                    amount = 100.0,
                    date = 1000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = "Parent note",
                    transactionType = TransactionType.EXPENSE,
                )
            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(parentTxn)

            val childTxn =
                Transaction(
                    id = 2,
                    description = "Amazon",
                    amount = 50.0,
                    date = 2000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = "Child note",
                    transactionType = TransactionType.EXPENSE,
                )
            `when`(transactionQueryDao.getTransactionByIdSync(2)).thenReturn(childTxn)

            useCase.autoMerge(parentTxnId = 1, childTxnId = 2, childSmsBody = null, childSmsDate = null)

            @Suppress("UNCHECKED_CAST")
            val notesCaptor = ArgumentCaptor.forClass(String::class.java) as ArgumentCaptor<String>
            verify(transactionWriteDao).updateNotes(eq(1), notesCaptor.capture())
            val capturedNotes = notesCaptor.value

            assertTrue(capturedNotes.contains("Parent note"))
            assertTrue(capturedNotes.contains("Merged Transaction:"))
            assertTrue(capturedNotes.contains("Child note"))
        }

    @Test
    fun `autoMerge with blank parent notes uses child note directly`() =
        runTest {
            val parentTxn =
                Transaction(
                    id = 1,
                    description = "Amazon",
                    amount = 100.0,
                    date = 1000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    transactionType = TransactionType.EXPENSE,
                )
            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(parentTxn)

            val childTxn =
                Transaction(
                    id = 2,
                    description = "Amazon",
                    amount = 50.0,
                    date = 2000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = "Child only note",
                    transactionType = TransactionType.EXPENSE,
                    sourceSmsHash = null,
                )
            `when`(transactionQueryDao.getTransactionByIdSync(2)).thenReturn(childTxn)

            useCase.autoMerge(parentTxnId = 1, childTxnId = 2, childSmsBody = "SMS info", childSmsDate = 1500L)

            @Suppress("UNCHECKED_CAST")
            val notesCaptor = ArgumentCaptor.forClass(String::class.java) as ArgumentCaptor<String>
            verify(transactionWriteDao).updateNotes(eq(1), notesCaptor.capture())
            val capturedNotes = notesCaptor.value

            assertTrue(capturedNotes.contains("Merged on"))
            assertTrue(capturedNotes.contains("SMS info"))
            assertTrue(capturedNotes.contains("Child only note"))
            // Verify deletedSmsHashDao.insert is not called when sourceSmsHash is null
            verify(deletedSmsHashDao, never()).insert(any())
        }

    @Test
    fun `autoMerge when neither parent nor recent transaction found returns early`() =
        runTest {
            val childTxn = Transaction(id = 2, description = "Amazon", amount = 50.0, date = 2000L, accountId = 1, categoryId = 1, notes = null, transactionType = TransactionType.EXPENSE)
            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(null)
            `when`(transactionQueryDao.getTransactionByIdSync(2)).thenReturn(childTxn)
            `when`(transactionQueryDao.findRecentTransactionForMerge(any(), any(), any(), any(), any())).thenReturn(null)

            useCase(parentTxnId = 1, childTxnId = 2)

            verify(transactionWriteDao, never()).updateAmount(any(), any())
        }

    private fun sampleTransaction(
        id: Int,
        amount: Double,
        date: Long,
        notes: String,
        sourceSmsHash: String? = null,
    ) = Transaction(
        id = id,
        description = "Amazon",
        amount = amount,
        date = date,
        accountId = 1,
        categoryId = 1,
        notes = notes,
        transactionType = TransactionType.EXPENSE,
        sourceSmsHash = sourceSmsHash,
    )

    @Test
    fun `autoMerge executes inside db withTransaction`() =
        runTest {
            val parentTxn = sampleTransaction(id = 1, amount = 100.0, date = 1000L, notes = "Parent note")
            val childTxn = sampleTransaction(id = 2, amount = 50.0, date = 2000L, notes = "Child note")
            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(parentTxn)
            `when`(transactionQueryDao.getTransactionByIdSync(2)).thenReturn(childTxn)

            useCase.autoMerge(parentTxnId = 1, childTxnId = 2)

            coVerify(exactly = 1) { db.withTransaction<Any?>(this.any()) }
        }

    private suspend fun withInMemoryDb(block: suspend (AppDatabase) -> Unit) {
        unmockkStatic("androidx.room.RoomDatabaseKt")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inMemoryDb =
            Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        try {
            inMemoryDb.accountDao().insert(Account(id = 1, name = "Test Wallet", type = "Wallet"))
            inMemoryDb.categoryDao().insert(Category(id = 1, name = "Food", iconKey = "food", colorKey = "red"))
            block(inMemoryDb)
        } finally {
            inMemoryDb.close()
        }
    }

    private fun realUseCase(
        inMemoryDb: AppDatabase,
        writeDao: TransactionWriteDao = inMemoryDb.transactionWriteDao(),
    ) = MergeTransactionsUseCase(
        transactionQueryDao = inMemoryDb.transactionQueryDao(),
        transactionWriteDao = writeDao,
        transactionReimbursementDao = inMemoryDb.transactionReimbursementDao(),
        mergeRecordDao = inMemoryDb.mergeRecordDao(),
        deletedSmsHashDao = inMemoryDb.deletedSmsHashDao(),
        db = inMemoryDb,
    )

    @Test
    fun `autoMerge rolls back all writes when child delete fails`() =
        runTest {
            withInMemoryDb { inMemoryDb ->
                val parentTxn = sampleTransaction(id = 1, amount = 100.0, date = 1000L, notes = "Parent note")
                val childTxn =
                    sampleTransaction(
                        id = 2,
                        amount = 50.0,
                        date = 2000L,
                        notes = "Child note",
                        sourceSmsHash = "hash-rollback",
                    )
                inMemoryDb.transactionWriteDao().insert(parentTxn)
                inMemoryDb.transactionWriteDao().insert(childTxn)

                val spyWriteDao = spyk(inMemoryDb.transactionWriteDao())
                coEvery { spyWriteDao.delete(this.any()) } throws SQLiteException("simulated failure")

                val realUseCase = realUseCase(inMemoryDb, writeDao = spyWriteDao)

                assertFailsWith<SQLiteException> {
                    realUseCase.autoMerge(parentTxnId = 1, childTxnId = 2)
                }

                val afterParent = inMemoryDb.transactionQueryDao().getTransactionByIdSync(1)
                assertNotNull(afterParent)
                assertEquals(100.0, afterParent.amount)
                assertEquals(1000L, afterParent.date)
                assertEquals("Parent note", afterParent.notes)

                val afterChild = inMemoryDb.transactionQueryDao().getTransactionByIdSync(2)
                assertNotNull(afterChild)
                assertFalse(afterChild.mergeDismissed)

                assertTrue(inMemoryDb.mergeRecordDao().getAllForParentAnyType(1).isEmpty())
                assertFalse(inMemoryDb.deletedSmsHashDao().existsByHash("hash-rollback"))
            }
        }

    // ── Tests: Manual Merge ───────────────────────────────────────────────────

    @Test
    fun `manualMerge successfully merges multiple children into anchor`() =
        runTest {
            val anchor =
                Transaction(
                    id = 1,
                    description = "Anchor",
                    amount = 100.0,
                    date = 1000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = "Anchor note",
                    transactionType = TransactionType.EXPENSE,
                )
            val child1 =
                Transaction(
                    id = 2,
                    description = "Child 1",
                    amount = 50.0,
                    date = 2000L,
                    accountId = 1,
                    categoryId = 2,
                    notes = "Child note",
                    transactionType = TransactionType.EXPENSE,
                    sourceSmsHash = "childHash1",
                )
            val child2 =
                Transaction(
                    id = 3,
                    description = "Child 2",
                    amount = 20.0,
                    date = 3000L,
                    accountId = 1,
                    categoryId = 3,
                    notes = null,
                    transactionType = TransactionType.INCOME,
                )

            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(anchor)
            `when`(transactionQueryDao.getTransactionByIdSync(2)).thenReturn(child1)
            `when`(transactionQueryDao.getTransactionByIdSync(3)).thenReturn(child2)

            `when`(transactionQueryDao.getTagsForTransactionSimple(1)).thenReturn(listOf(Tag(id = 1, name = "A")))
            `when`(transactionQueryDao.getTagsForTransactionSimple(2)).thenReturn(listOf(Tag(id = 2, name = "B")))
            `when`(transactionQueryDao.getTagsForTransactionSimple(3)).thenReturn(emptyList())

            useCase.manualMerge(anchor.id, listOf(child1.id, child2.id))

            // Net signed: anchor(-100) + child1(-50) + child2(+20) = -130 (EXPENSE)
            verify(transactionWriteDao).updateAmount(1, 130.0)
            verify(transactionWriteDao).updateDate(1, 3000L) // max date

            @Suppress("UNCHECKED_CAST")
            val notesCaptor = ArgumentCaptor.forClass(String::class.java) as ArgumentCaptor<String>
            verify(transactionWriteDao).updateNotes(eq(1), notesCaptor.capture())
            val capturedNotes = notesCaptor.value
            assertTrue(capturedNotes.contains("Anchor note"))
            assertTrue(capturedNotes.contains("[Merged] Child 1"))
            assertTrue(capturedNotes.contains("[Merged] Child 2"))

            verify(deletedSmsHashDao).insert(DeletedSmsHash(smsHash = "childHash1"))
            verify(transactionWriteDao).delete(child1)
            verify(transactionWriteDao).delete(child2)
        }

    // ── Issue #519 F4: reimbursed anchors keep the signed reimbursement convention ──

    private fun typedTransaction(
        id: Int,
        amount: Double,
        type: TransactionType,
    ) = Transaction(
        id = id,
        description = "Txn $id",
        amount = amount,
        date = 1000L * id,
        accountId = 1,
        categoryId = 1,
        notes = null,
        transactionType = type,
    )

    /** Stubs [anchor] (with one linked reimbursement) and [child] for a manual merge of child into anchor. */
    private suspend fun stubReimbursedMerge(
        anchor: Transaction,
        child: Transaction,
    ) {
        `when`(transactionQueryDao.getTransactionByIdSync(anchor.id)).thenReturn(anchor)
        `when`(transactionQueryDao.getTransactionByIdSync(child.id)).thenReturn(child)
        `when`(transactionReimbursementDao.getReimbursementsCountSync(anchor.id)).thenReturn(1)
    }

    private suspend fun assertReimbursedMergeRejected(
        anchor: Transaction,
        child: Transaction,
    ) {
        stubReimbursedMerge(anchor, child)

        assertFailsWith<ReimbursedNetIncomeMergeException> { useCase.manualMerge(anchor.id, listOf(child.id)) }

        verifyNothingWritten()
    }

    /** Asserts a rejected merge made no write at all (shared by the #519 and #539 rejection tests). */
    private suspend fun verifyNothingWritten() {
        verify(mergeRecordDao, never()).insert(any())
        verify(transactionWriteDao, never()).updateMergeDismissed(any(), any())
        verify(transactionWriteDao, never()).clearTagsForTransaction(any())
        verify(transactionWriteDao, never()).updateAmount(any(), any())
        verify(transactionWriteDao, never()).delete(any())
        verify(deletedSmsHashDao, never()).insert(any())
    }

    @Test
    fun `manualMerge rejects reimbursed anchor when merged result is net income`() =
        runTest {
            // anchor(-10) + child(+100) = +90, previewed as Income: a reimbursed anchor can't become income.
            assertReimbursedMergeRejected(
                typedTransaction(1, 10.0, TransactionType.EXPENSE),
                typedTransaction(2, 100.0, TransactionType.INCOME),
            )
        }

    @Test
    fun `manualMerge rejects reimbursed anchor when merged result nets to zero`() =
        runTest {
            assertReimbursedMergeRejected(
                typedTransaction(1, 10.0, TransactionType.EXPENSE),
                typedTransaction(2, 10.0, TransactionType.INCOME),
            )
        }

    @Test
    fun `manualMerge with reimbursed anchor and net expense stores negated net amount as EXPENSE`() =
        runTest {
            stubReimbursedMerge(typedTransaction(1, 50.0, TransactionType.EXPENSE), typedTransaction(2, 20.0, TransactionType.INCOME))

            useCase.manualMerge(1, listOf(2))

            verify(transactionWriteDao).updateAmount(1, 30.0)
            verify(transactionWriteDao, never()).updateTransactionType(any(), any())
        }

    // ── Issue #539: a child with linked reimbursements is never merged away ──

    /** Stubs [transactions] as existing rows and gives [reimbursedChild] one linked reimbursement. */
    private suspend fun stubReimbursedChild(
        reimbursedChild: Transaction,
        vararg transactions: Transaction,
    ) {
        (transactions.toList() + reimbursedChild).forEach {
            `when`(transactionQueryDao.getTransactionByIdSync(it.id)).thenReturn(it)
        }
        `when`(transactionReimbursementDao.getReimbursementsCountSync(reimbursedChild.id)).thenReturn(1)
    }

    @Test
    fun `manualMerge rejects when any child has linked reimbursements before any write`() =
        runTest {
            stubReimbursedChild(
                typedTransaction(3, 20.0, TransactionType.EXPENSE),
                typedTransaction(1, 100.0, TransactionType.EXPENSE),
                typedTransaction(2, 10.0, TransactionType.EXPENSE),
            )

            assertFailsWith<ReimbursedChildMergeException> { useCase.manualMerge(1, listOf(2, 3)) }

            verifyNothingWritten()
        }

    @Test
    fun `manualMerge reports the child refusal before the reimbursed net-income refusal`() =
        runTest {
            // Anchor reimbursed and the result is net income (#519), but the reimbursed child (#539) wins.
            stubReimbursedChild(typedTransaction(2, 5.0, TransactionType.EXPENSE), typedTransaction(1, 100.0, TransactionType.INCOME))
            `when`(transactionReimbursementDao.getReimbursementsCountSync(1)).thenReturn(1)

            assertFailsWith<ReimbursedChildMergeException> { useCase.manualMerge(1, listOf(2)) }

            verifyNothingWritten()
        }

    @Test
    fun `autoMerge rejects a child with linked reimbursements before any write`() =
        runTest {
            stubReimbursedChild(typedTransaction(2, 30.0, TransactionType.EXPENSE), typedTransaction(1, 50.0, TransactionType.EXPENSE))

            assertFailsWith<ReimbursedChildMergeException> { useCase(parentTxnId = 1, childTxnId = 2) }

            verifyNothingWritten()
        }

    // ── Issue #548: a linked reimbursement is never merged away ──

    private fun linkedReimbursementChild(
        id: Int,
        amount: Double = 30.0,
    ) = typedTransaction(id, amount, TransactionType.INCOME).copy(parentReimbursementId = 99)

    private suspend fun stubTransactions(vararg transactions: Transaction) {
        transactions.forEach {
            `when`(transactionQueryDao.getTransactionByIdSync(it.id)).thenReturn(it)
        }
    }

    @Test
    fun `manualMerge rejects a child that is a linked reimbursement before any write`() =
        runTest {
            stubTransactions(
                typedTransaction(1, 100.0, TransactionType.EXPENSE),
                typedTransaction(2, 10.0, TransactionType.EXPENSE),
                linkedReimbursementChild(3),
            )

            assertFailsWith<LinkedReimbursementChildMergeException> { useCase.manualMerge(1, listOf(2, 3)) }

            verifyNothingWritten()
        }

    /** Stubs [parent] and [child], runs autoMerge, and asserts it throws [expected] before any write. */
    private suspend fun <T : Throwable> assertAutoMergeRefused(
        expected: KClass<T>,
        parent: Transaction,
        child: Transaction,
    ) {
        stubTransactions(parent, child)

        assertFailsWith(expected) { useCase(parentTxnId = parent.id, childTxnId = child.id) }

        verifyNothingWritten()
    }

    @Test
    fun `autoMerge rejects a child that is a linked reimbursement before any write`() =
        runTest {
            assertAutoMergeRefused(
                LinkedReimbursementChildMergeException::class,
                parent = typedTransaction(1, 50.0, TransactionType.INCOME),
                child = linkedReimbursementChild(2),
            )
        }

    @Test
    fun `manualMerge reports the reimbursed-child refusal before the linked-reimbursement refusal`() =
        runTest {
            // Put the linked reimbursement FIRST and the reimbursed expense SECOND to prove the #539 check runs over all children first.
            val linkedChild = linkedReimbursementChild(2)
            val reimbursedChild = typedTransaction(3, 20.0, TransactionType.EXPENSE)
            stubReimbursedChild(reimbursedChild, typedTransaction(1, 100.0, TransactionType.EXPENSE), linkedChild)

            assertFailsWith<ReimbursedChildMergeException> { useCase.manualMerge(1, listOf(linkedChild.id, reimbursedChild.id)) }

            verifyNothingWritten()
        }

    // ── Issue #572: linked reimbursement anchor/parent and split/pending precedence ──

    /** Stubs a missing parent id 1 and [child], with the auto-heal lookup for [child] returning [parent]. */
    private suspend fun stubAutoHealedParent(
        child: Transaction,
        parent: Transaction?,
    ) {
        `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(null)
        `when`(transactionQueryDao.getTransactionByIdSync(child.id)).thenReturn(child)
        `when`(
            transactionQueryDao.findRecentTransactionForMerge(
                merchant = child.description,
                accountId = child.accountId,
                transactionType = child.transactionType,
                timeWindowStart = child.date - (3 * 60 * 60 * 1000L),
                newTxnId = child.id,
            ),
        ).thenReturn(parent)
    }

    @Test
    fun `autoMerge refuses an auto-healed parent that is a linked reimbursement`() =
        runTest {
            stubAutoHealedParent(typedTransaction(2, 50.0, TransactionType.INCOME), linkedReimbursementChild(3, amount = 100.0))

            assertFailsWith<LinkedReimbursementAnchorMergeException> { useCase(parentTxnId = 1, childTxnId = 2) }

            verifyNothingWritten()
        }

    @Test
    fun `manualMerge reports the anchor refusal before the child refusals`() =
        runTest {
            stubTransactions(
                linkedReimbursementChild(1, amount = 100.0),
                linkedReimbursementChild(2, amount = 30.0),
            )

            assertFailsWith<LinkedReimbursementAnchorMergeException> { useCase.manualMerge(1, listOf(2)) }

            verifyNothingWritten()
        }

    @Test
    fun `manualMerge reports the linked-child refusal before the split refusal`() =
        runTest {
            stubTransactions(
                typedTransaction(1, 100.0, TransactionType.EXPENSE).copy(isSplit = true),
                linkedReimbursementChild(2, amount = 30.0),
            )

            assertFailsWith<LinkedReimbursementChildMergeException> { useCase.manualMerge(1, listOf(2)) }

            verifyNothingWritten()
        }

    @Test
    fun `manualMerge reports the split refusal before the reimbursed net-income refusal`() =
        runTest {
            stubReimbursedMerge(
                typedTransaction(1, 10.0, TransactionType.EXPENSE),
                typedTransaction(2, 100.0, TransactionType.INCOME).copy(status = TransactionStatus.PENDING),
            )

            assertFailsWith<SplitOrPendingMergeException> { useCase.manualMerge(1, listOf(2)) }

            verifyNothingWritten()
        }

    // ── Issue #582: notification merge (autoMerge) refuses split, pending and skipped rows ──

    /** The real DAO no longer returns such rows, so the auto-heal branch of the guard is proven with a stubbed lookup. */
    private suspend fun assertAutoHealedParentRefusedAsSplitOrPending(blockedParent: Transaction) {
        stubAutoHealedParent(typedTransaction(2, 50.0, TransactionType.EXPENSE), blockedParent)

        assertFailsWith<SplitOrPendingMergeException> { useCase(parentTxnId = 1, childTxnId = 2) }

        verifyNothingWritten()
    }

    private fun autoHealedParent() = typedTransaction(3, 100.0, TransactionType.EXPENSE)

    @Test
    fun `autoMerge refuses an auto-healed parent that is split`() =
        runTest { assertAutoHealedParentRefusedAsSplitOrPending(autoHealedParent().copy(isSplit = true)) }

    @Test
    fun `autoMerge refuses an auto-healed parent that is PENDING`() =
        runTest { assertAutoHealedParentRefusedAsSplitOrPending(autoHealedParent().copy(status = TransactionStatus.PENDING)) }

    @Test
    fun `autoMerge refuses an auto-healed parent that is SKIPPED`() =
        runTest { assertAutoHealedParentRefusedAsSplitOrPending(autoHealedParent().copy(status = TransactionStatus.SKIPPED)) }

    @Test
    fun `autoMerge reports the linked-parent refusal before the split refusal`() =
        runTest {
            assertAutoMergeRefused(
                LinkedReimbursementAnchorMergeException::class,
                parent = linkedReimbursementChild(1, amount = 100.0).copy(isSplit = true),
                child = typedTransaction(2, 50.0, TransactionType.INCOME),
            )
        }

    @Test
    fun `autoMerge reports the linked-child refusal before the split refusal`() =
        runTest {
            assertAutoMergeRefused(
                LinkedReimbursementChildMergeException::class,
                parent = typedTransaction(1, 100.0, TransactionType.EXPENSE).copy(isSplit = true),
                child = linkedReimbursementChild(2),
            )
        }

    @Test
    fun `manualMerge merges an excluded child that is not linked`() =
        runTest {
            val excludedUnlinkedChild = typedTransaction(2, 20.0, TransactionType.INCOME).copy(isExcluded = true)
            stubTransactions(typedTransaction(1, 100.0, TransactionType.EXPENSE), excludedUnlinkedChild)

            useCase.manualMerge(1, listOf(excludedUnlinkedChild.id))

            verify(transactionWriteDao).delete(excludedUnlinkedChild)
        }

    private fun manualRecord(
        childAmount: Double,
        childType: TransactionType,
        originalParentAmount: Double = 0.0,
        id: Int = 1,
        childDescription: String = "Child",
    ) = MergeRecord(
        id = id,
        parentTxnId = 1,
        originalParentAmount = originalParentAmount,
        originalParentDate = 1000L,
        originalParentNotes = null,
        childDescription = childDescription,
        childAmount = childAmount,
        childDate = 2000L,
        childAccountId = 1,
        childCategoryId = 1,
        childTransactionType = childType,
        childSource = "Manual",
        childNotes = null,
        childSourceSmsId = null,
        childSourceSmsHash = null,
        childSmsSignature = null,
        childOriginalDescription = null,
        childOriginalAmount = null,
        childCurrencyCode = null,
        childConversionRate = null,
        mergeGroupId = "group-reimbursed",
        mergeType = MergeType.MANUAL,
    )

    /** Unmerges a parent currently stored as [parentAmount]/[parentType] from [record] (and any [extraRecords]). */
    private suspend fun unmergeReimbursedParent(
        parentAmount: Double,
        record: MergeRecord,
        parentType: TransactionType = TransactionType.EXPENSE,
        reimbursementsCount: Int = 1,
        verifyTypeUnchanged: Boolean = true,
        extraRecords: List<MergeRecord> = emptyList(),
    ) {
        `when`(mergeRecordDao.getForParentSync(1)).thenReturn(record)
        `when`(mergeRecordDao.getAllForGroup(record.mergeGroupId)).thenReturn(listOf(record) + extraRecords)
        `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(typedTransaction(1, parentAmount, parentType))
        `when`(transactionReimbursementDao.getReimbursementsCountSync(1)).thenReturn(reimbursementsCount)

        useCase.unmerge(1)

        if (verifyTypeUnchanged) {
            verify(transactionWriteDao, never()).updateTransactionType(any(), any())
        }
    }

    @Test
    fun `unmerge MANUAL with reimbursed parent restores signed original amount`() =
        runTest {
            // current -30, minus child +20 = -50 -> stored amount 50.
            unmergeReimbursedParent(30.0, manualRecord(20.0, TransactionType.INCOME))

            verify(transactionWriteDao).updateAmount(1, 50.0)
        }

    @Test
    fun `unmerge MANUAL with reimbursed parent and net-positive restore stores negated amount`() =
        runTest {
            // current +50 (stored -50), minus child -50 = +100 -> stored amount -100 (MIGRATION_53_54 convention).
            unmergeReimbursedParent(-50.0, manualRecord(50.0, TransactionType.EXPENSE))

            verify(transactionWriteDao).updateAmount(1, -100.0)
        }

    // ── Issue #540: repair reimbursed merges stored unsigned before #519 ──

    @Test
    fun `unmerge MANUAL restores original amount for reimbursed merge stored unsigned before 519`() =
        runTest {
            // Reimbursed EXPENSE 10.0 merged with INCOME 100.0 was stored as EXPENSE 90.0 before #519.
            unmergeReimbursedParent(90.0, manualRecord(100.0, TransactionType.INCOME, originalParentAmount = 10.0))

            verify(transactionWriteDao).updateAmount(1, 10.0)
            val insertedCaptor = argumentCaptor<Transaction>()
            verify(transactionWriteDao).insert(insertedCaptor.capture())
            assertEquals(100.0, insertedCaptor.firstValue.amount)
            assertEquals(TransactionType.INCOME, insertedCaptor.firstValue.transactionType)
        }

    @Test
    fun `unmerge on real Room restores reimbursed expense damaged before 519`() =
        runTest {
            withInMemoryDb { inMemoryDb ->
                val writeDao = inMemoryDb.transactionWriteDao()
                writeDao.insert(typedTransaction(1, 90.0, TransactionType.EXPENSE))
                writeDao.insert(
                    typedTransaction(2, 5.0, TransactionType.INCOME).copy(
                        parentReimbursementId = 1,
                        isExcluded = true,
                    ),
                )
                inMemoryDb.mergeRecordDao().insert(
                    manualRecord(
                        childAmount = 100.0,
                        childType = TransactionType.INCOME,
                        originalParentAmount = 10.0,
                        id = 0,
                        childDescription = "Refund",
                    ).copy(mergeGroupId = "g-540"),
                )

                realUseCase(inMemoryDb).unmerge(1)

                val anchor = inMemoryDb.transactionQueryDao().getTransactionByIdSync(1)
                assertNotNull(anchor)
                assertEquals(10.0, anchor.amount)
                assertEquals(TransactionType.EXPENSE, anchor.transactionType)

                val allTxns = inMemoryDb.transactionQueryDao().getAllTransactionsSimple().first()
                val restoredChild = allTxns.find { it.description == "Refund" }
                assertNotNull(restoredChild)
                assertEquals(100.0, restoredChild.amount)
                assertEquals(TransactionType.INCOME, restoredChild.transactionType)

                val reimbursement = inMemoryDb.transactionQueryDao().getTransactionByIdSync(2)
                assertNotNull(reimbursement)
                assertEquals(1, reimbursement.parentReimbursementId)
                assertTrue(inMemoryDb.mergeRecordDao().getAllForParentAnyType(1).isEmpty())
            }
        }

    @Test
    fun `unmerge MANUAL skips snapshot repair when parent amount was edited after merge`() =
        runTest {
            // Stored amount 85.0 != mergedNet 90.0 -> user edited after merge; keep delta math (-85 - 100 = -185 -> 185).
            unmergeReimbursedParent(85.0, manualRecord(100.0, TransactionType.INCOME, originalParentAmount = 10.0))

            verify(transactionWriteDao).updateAmount(1, 185.0)
        }

    @Test
    fun `unmerge MANUAL keeps delta math for post-519 reimbursed merge`() =
        runTest {
            // mergedNet = 20 - 50 = -30 <= 0 -> fingerprint does not match; delta restores 50.0.
            unmergeReimbursedParent(30.0, manualRecord(20.0, TransactionType.INCOME, originalParentAmount = 50.0))

            verify(transactionWriteDao).updateAmount(1, 50.0)
        }

    @Test
    fun `unmerge on real Room round-trips post-519 reimbursed manual merge`() =
        runTest {
            withInMemoryDb { inMemoryDb ->
                val writeDao = inMemoryDb.transactionWriteDao()
                writeDao.insert(typedTransaction(1, 50.0, TransactionType.EXPENSE))
                writeDao.insert(
                    typedTransaction(2, 5.0, TransactionType.INCOME).copy(
                        parentReimbursementId = 1,
                        isExcluded = true,
                    ),
                )
                writeDao.insert(typedTransaction(3, 20.0, TransactionType.INCOME))

                val real = realUseCase(inMemoryDb)
                real.manualMerge(1, listOf(3))
                real.unmerge(1)

                val anchor = inMemoryDb.transactionQueryDao().getTransactionByIdSync(1)
                assertNotNull(anchor)
                assertEquals(50.0, anchor.amount)
                assertEquals(TransactionType.EXPENSE, anchor.transactionType)
                assertTrue(inMemoryDb.mergeRecordDao().getAllForParentAnyType(1).isEmpty())
            }
        }

    @Test
    fun `unmerge MANUAL without reimbursements does not apply snapshot repair`() =
        runTest {
            unmergeReimbursedParent(
                parentAmount = 90.0,
                record = manualRecord(100.0, TransactionType.INCOME, originalParentAmount = 10.0),
                reimbursementsCount = 0,
            )

            verify(transactionWriteDao).updateAmount(1, 190.0)
        }

    @Test
    fun `unmerge MANUAL skips snapshot repair when parent type changed to INCOME after merge`() =
        runTest {
            unmergeReimbursedParent(
                parentAmount = 50.0,
                record = manualRecord(100.0, TransactionType.INCOME, originalParentAmount = 10.0),
                parentType = TransactionType.INCOME,
                verifyTypeUnchanged = false,
            )

            verify(transactionWriteDao).updateAmount(1, 50.0)
            verify(transactionWriteDao).updateTransactionType(1, TransactionType.EXPENSE)
        }

    @Test
    fun `unmerge MANUAL restores original amount for multi-child damaged reimbursed group`() =
        runTest {
            // childrenSigned = 60 + 50 = 110; mergedNet = 110 - 10 = 100.
            unmergeReimbursedParent(
                parentAmount = 100.0,
                record = manualRecord(60.0, TransactionType.INCOME, originalParentAmount = 10.0, id = 1, childDescription = "Refund 1"),
                extraRecords = listOf(manualRecord(50.0, TransactionType.INCOME, originalParentAmount = 10.0, id = 2, childDescription = "Refund 2")),
            )

            verify(transactionWriteDao).updateAmount(1, 10.0)
        }

    @Test
    fun `unmerge MANUAL applies snapshot repair within tolerance`() =
        runTest {
            unmergeReimbursedParent(90.0005, manualRecord(100.0, TransactionType.INCOME, originalParentAmount = 10.0))

            verify(transactionWriteDao).updateAmount(1, 10.0)
        }

    @Test
    fun `unmerge MANUAL skips snapshot repair at exact tolerance boundary`() =
        runTest {
            unmergeReimbursedParent(90.001, manualRecord(100.0, TransactionType.INCOME, originalParentAmount = 10.0))

            verify(transactionWriteDao).updateAmount(1, 190.001)
        }

    @Test
    fun `unmerge MANUAL skips snapshot repair when merged net is exactly zero`() =
        runTest {
            unmergeReimbursedParent(0.0, manualRecord(10.0, TransactionType.INCOME, originalParentAmount = 10.0))

            verify(transactionWriteDao).updateAmount(1, 10.0)
        }

    @Test
    fun `manualMerge when netSigned positive without reimbursements sets finalType to INCOME`() =
        runTest {
            val anchor =
                Transaction(
                    id = 1,
                    description = "Anchor Expense",
                    amount = 20.0,
                    date = 1000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    transactionType = TransactionType.EXPENSE,
                )
            val child =
                Transaction(
                    id = 2,
                    description = "Child Income",
                    amount = 120.0,
                    date = 2000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    transactionType = TransactionType.INCOME,
                )

            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(anchor)
            `when`(transactionQueryDao.getTransactionByIdSync(2)).thenReturn(child)
            `when`(transactionReimbursementDao.getReimbursementsCountSync(1)).thenReturn(0)

            useCase.manualMerge(1, listOf(2))

            // -20 + 120 = +100 -> finalType = INCOME, amount = 100.0
            verify(transactionWriteDao).updateAmount(1, 100.0)
            verify(transactionWriteDao).updateTransactionType(1, TransactionType.INCOME)
        }

    // ── Tests: Breakdown ──────────────────────────────────────────────────────

    @Test
    fun `getMergedTransactionBreakdown calculates correct anchor and child items`() =
        runTest {
            val anchor = Transaction(id = 1, description = "Anchor", amount = 150.0, date = 3000L, accountId = 10, categoryId = 1, notes = null, transactionType = TransactionType.EXPENSE)
            val record =
                MergeRecord(
                    id = 1,
                    parentTxnId = 1,
                    originalParentAmount = 100.0,
                    originalParentDate = 1000L,
                    originalParentNotes = null,
                    childDescription = "Child",
                    childAmount = 50.0,
                    childDate = 2000L,
                    childAccountId = 20,
                    childCategoryId = 1,
                    childTransactionType = TransactionType.EXPENSE,
                    childSource = "SMS",
                    childNotes = null,
                    childSourceSmsId = null,
                    childSourceSmsHash = null,
                    childSmsSignature = null,
                    childOriginalDescription = null,
                    childOriginalAmount = null,
                    childCurrencyCode = null,
                    childConversionRate = null,
                    mergeGroupId = "group1",
                    mergeType = MergeType.MANUAL,
                )

            `when`(mergeRecordDao.getAllForParentAnyType(1)).thenReturn(listOf(record))
            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(anchor)
            `when`(accountDao.getAccountByIdSync(10)).thenReturn(Account(id = 10, name = "Account 1", type = "CHECKING"))
            `when`(accountDao.getAccountByIdSync(20)).thenReturn(Account(id = 20, name = "Account 2", type = "SAVINGS"))

            val breakdown = useCase.getMergedTransactionBreakdown(1)

            assertEquals(2, breakdown.size)
            val anchorItem = breakdown[0]
            assertEquals(10, anchorItem.accountId)
            assertEquals("Account 1", anchorItem.accountName)
            assertEquals(100.0, anchorItem.amount)
            assertTrue(anchorItem.isAnchor)

            val childItem = breakdown[1]
            assertEquals(20, childItem.accountId)
            assertEquals("Account 2", childItem.accountName)
            assertEquals(50.0, childItem.amount)
        }

    // ── Tests: Unmerge ────────────────────────────────────────────────────────

    @Test
    fun `unmerge returns early when getForParentSync returns null`() =
        runTest {
            `when`(mergeRecordDao.getForParentSync(999)).thenReturn(null)

            useCase.unmerge(999)

            verify(transactionWriteDao, never()).updateAmount(any(), any())
        }

    @Test
    fun `unmerge for MANUAL groupId restores anchor and reinserts children`() =
        runTest {
            val record =
                MergeRecord(
                    id = 1,
                    parentTxnId = 1,
                    originalParentAmount = 100.0,
                    originalParentDate = 1000L,
                    originalParentNotes = "Original notes",
                    childDescription = "Child",
                    childAmount = 50.0,
                    childDate = 2000L,
                    childAccountId = 1,
                    childCategoryId = 1,
                    childTransactionType = TransactionType.EXPENSE,
                    childSource = "SMS",
                    childNotes = null,
                    childSourceSmsId = null,
                    childSourceSmsHash = "hash1",
                    childSmsSignature = null,
                    childOriginalDescription = null,
                    childOriginalAmount = null,
                    childCurrencyCode = null,
                    childConversionRate = null,
                    mergeGroupId = "group-123",
                    mergeType = MergeType.MANUAL,
                )

            val parentTxn = Transaction(id = 1, description = "Merged Parent", amount = 150.0, date = 2000L, accountId = 1, categoryId = 1, notes = "Merged notes", transactionType = TransactionType.EXPENSE)

            `when`(mergeRecordDao.getForParentSync(1)).thenReturn(record)
            `when`(mergeRecordDao.getAllForGroup("group-123")).thenReturn(listOf(record))
            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(parentTxn)

            useCase.unmerge(1)

            verify(transactionWriteDao).updateAmount(1, 100.0)
            verify(transactionWriteDao).updateDate(1, 1000L)
            verify(transactionWriteDao).updateNotes(1, "Original notes")
            verify(transactionWriteDao).insert(any())
            verify(deletedSmsHashDao).deleteByHash("hash1")
            verify(mergeRecordDao).deleteByGroupId("group-123")
        }

    @Test
    fun `unmerge MANUAL returns early when allRecords is empty`() =
        runTest {
            val record =
                MergeRecord(
                    id = 1,
                    parentTxnId = 1,
                    originalParentAmount = 100.0,
                    originalParentDate = 1000L,
                    originalParentNotes = null,
                    childDescription = "Child",
                    childAmount = 50.0,
                    childDate = 2000L,
                    childAccountId = 1,
                    childCategoryId = 1,
                    childTransactionType = TransactionType.EXPENSE,
                    childSource = "SMS",
                    childNotes = null,
                    childSourceSmsId = null,
                    childSourceSmsHash = null,
                    childSmsSignature = null,
                    childOriginalDescription = null,
                    childOriginalAmount = null,
                    childCurrencyCode = null,
                    childConversionRate = null,
                    mergeGroupId = "group-empty",
                    mergeType = MergeType.MANUAL,
                )

            `when`(mergeRecordDao.getForParentSync(1)).thenReturn(record)
            `when`(mergeRecordDao.getAllForGroup("group-empty")).thenReturn(emptyList())

            useCase.unmerge(1)

            verify(transactionWriteDao, never()).updateAmount(any(), any())
        }

    @Test
    fun `unmerge for AUTO records restores parent and removes merge records`() =
        runTest {
            val record =
                MergeRecord(
                    id = 5,
                    parentTxnId = 1,
                    originalParentAmount = 100.0,
                    originalParentDate = 1000L,
                    originalParentNotes = "Original notes",
                    childDescription = "Child",
                    childAmount = 30.0,
                    childDate = 2000L,
                    childAccountId = 1,
                    childCategoryId = 1,
                    childTransactionType = TransactionType.EXPENSE,
                    childSource = "SMS",
                    childNotes = null,
                    childSourceSmsId = null,
                    childSourceSmsHash = "hash2",
                    childSmsSignature = null,
                    childOriginalDescription = null,
                    childOriginalAmount = null,
                    childCurrencyCode = null,
                    childConversionRate = null,
                    mergeGroupId = "",
                    mergeType = MergeType.AUTO,
                )

            val parentTxn = Transaction(id = 1, description = "Parent", amount = 130.0, date = 2000L, accountId = 1, categoryId = 1, notes = "Merged notes", transactionType = TransactionType.EXPENSE)

            `when`(mergeRecordDao.getForParentSync(1)).thenReturn(record)
            `when`(mergeRecordDao.getAllForParentSync(1)).thenReturn(listOf(record))
            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(parentTxn)

            useCase.unmerge(1)

            verify(transactionWriteDao).updateAmount(1, 100.0)
            verify(transactionWriteDao).updateDate(1, 1000L)
            verify(transactionWriteDao).updateNotes(1, "Original notes")
            verify(transactionWriteDao).insert(any())
            verify(deletedSmsHashDao).deleteByHash("hash2")
            verify(mergeRecordDao).deleteById(5)
        }

    @Test
    fun `unmerge AUTO with INCOME parent restores parent amount and date`() =
        runTest {
            val record =
                MergeRecord(
                    id = 6,
                    parentTxnId = 1,
                    originalParentAmount = 200.0,
                    originalParentDate = 1000L,
                    originalParentNotes = "Salary",
                    childDescription = "Child Bonus",
                    childAmount = 50.0,
                    childDate = 2000L,
                    childAccountId = 1,
                    childCategoryId = 1,
                    childTransactionType = TransactionType.INCOME,
                    childSource = "Manual",
                    childNotes = null,
                    childSourceSmsId = null,
                    childSourceSmsHash = null,
                    childSmsSignature = null,
                    childOriginalDescription = null,
                    childOriginalAmount = null,
                    childCurrencyCode = null,
                    childConversionRate = null,
                    mergeGroupId = "",
                    mergeType = MergeType.AUTO,
                )

            val parentTxn = Transaction(id = 1, description = "Salary", amount = 250.0, date = 2000L, accountId = 1, categoryId = 1, notes = "Merged notes", transactionType = TransactionType.INCOME)

            `when`(mergeRecordDao.getForParentSync(1)).thenReturn(record)
            `when`(mergeRecordDao.getAllForParentSync(1)).thenReturn(listOf(record))
            `when`(transactionQueryDao.getTransactionByIdSync(1)).thenReturn(parentTxn)

            useCase.unmerge(1)

            verify(transactionWriteDao).updateAmount(1, 200.0)
            verify(transactionWriteDao).updateDate(1, 1000L)
            verify(transactionWriteDao).updateNotes(1, "Salary")
            verify(mergeRecordDao).deleteById(6)
        }

    // ── Issue #583: a merged parent that is linked as a reimbursement is never unmerged ──

    /** Seeds E (expense id 1), I (income id 2), J (income id 3); merges J into I (manual or auto); links I to E. */
    private suspend fun seedMergedThenLinked(
        inMemoryDb: AppDatabase,
        auto: Boolean,
        e: Double,
        i: Double,
        j: Double,
    ): Pair<MergeTransactionsUseCase, ManageReimbursementUseCase> {
        val writeDao = inMemoryDb.transactionWriteDao()
        writeDao.insert(typedTransaction(1, e, TransactionType.EXPENSE))
        writeDao.insert(typedTransaction(2, i, TransactionType.INCOME))
        writeDao.insert(typedTransaction(3, j, TransactionType.INCOME))
        val merge = realUseCase(inMemoryDb)
        if (auto) merge.autoMerge(parentTxnId = 2, childTxnId = 3) else merge.manualMerge(2, listOf(3))
        val reimbursement = ManageReimbursementUseCase(inMemoryDb, TestDispatcherProvider())
        reimbursement.linkReimbursement(incomeId = 2, expenseId = 1)
        return merge to reimbursement
    }

    private suspend fun AppDatabase.requireTxn(id: Int): Transaction = assertNotNull(transactionQueryDao().getTransactionByIdSync(id))

    private suspend fun AppDatabase.txnByDescription(description: String): Transaction =
        assertNotNull(transactionQueryDao().getAllTransactionsSimple().first().find { it.description == description })

    /** Every transaction row plus the merge records of parent 2, so "nothing changed" compares two snapshots. */
    private suspend fun AppDatabase.unmergeSnapshot(): Pair<List<Transaction>, List<MergeRecord>> =
        transactionQueryDao().getAllTransactionsSimple().first().sortedBy { it.id } to mergeRecordDao().getAllForParentAnyType(2)

    private suspend fun assertUnmergeRefusedUnchanged(
        inMemoryDb: AppDatabase,
        merge: MergeTransactionsUseCase,
    ) {
        val before = inMemoryDb.unmergeSnapshot()
        assertFailsWith<LinkedReimbursementUnmergeException> { merge.unmerge(2) }
        assertEquals(before, inMemoryDb.unmergeSnapshot())
        assertEquals(1, before.second.size)
        assertNull(inMemoryDb.transactionQueryDao().getTransactionByIdSync(3))
    }

    /** Merge, link, refused unmerge; then the allowed path: unlink restores E, unmerge restores both incomes. */
    private suspend fun assertRefusedThenUnlinkThenUnmerge(
        auto: Boolean,
        e: Double,
        i: Double,
        j: Double,
    ) = withInMemoryDb { inMemoryDb ->
        val (merge, reimbursement) = seedMergedThenLinked(inMemoryDb, auto, e, i, j)

        assertUnmergeRefusedUnchanged(inMemoryDb, merge)
        assertEquals(e - (i + j), inMemoryDb.requireTxn(1).amount)
        val linked = inMemoryDb.requireTxn(2)
        assertEquals(i + j, linked.amount)
        assertTrue(linked.isExcluded)
        assertEquals(1, linked.parentReimbursementId)

        reimbursement.unlinkReimbursement(2)
        assertEquals(e, inMemoryDb.requireTxn(1).amount)
        assertEquals(i + j, inMemoryDb.requireTxn(2).amount)

        merge.unmerge(2)
        assertEquals(i, inMemoryDb.requireTxn(2).amount)
        val restored = inMemoryDb.txnByDescription("Txn 3")
        assertEquals(j, restored.amount)
        assertEquals(TransactionType.INCOME, restored.transactionType)
        assertEquals(e, inMemoryDb.requireTxn(1).amount)
        assertTrue(inMemoryDb.mergeRecordDao().getAllForParentAnyType(2).isEmpty())
    }

    @Test
    fun `unmerge refuses a manual-merged linked reimbursement - finding 1 amounts`() =
        runTest { assertRefusedThenUnlinkThenUnmerge(auto = false, e = 1000.0, i = 300.0, j = 100.0) }

    @Test
    fun `unmerge refuses a manual-merged linked reimbursement - finding 2 amounts`() =
        runTest { assertRefusedThenUnlinkThenUnmerge(auto = false, e = 1000.0, i = 500.0, j = 300.0) }

    @Test
    fun `unmerge refuses a manual-merged linked reimbursement - finding 3 amounts`() =
        runTest { assertRefusedThenUnlinkThenUnmerge(auto = false, e = 1000.0, i = 300.0, j = 200.0) }

    @Test
    fun `unmerge refuses an auto-merged linked reimbursement - finding 1 amounts`() =
        runTest { assertRefusedThenUnlinkThenUnmerge(auto = true, e = 1000.0, i = 300.0, j = 100.0) }

    @Test
    fun `unmerge refuses an auto-merged linked reimbursement - finding 2 amounts`() =
        runTest { assertRefusedThenUnlinkThenUnmerge(auto = true, e = 1000.0, i = 500.0, j = 300.0) }

    /** E=100, merged I=300+200, linked (I=100 plus a 400 surplus); optionally E deleted; unmerge is refused. */
    private suspend fun assertSurplusUnmergeRefused(
        auto: Boolean,
        deleteExpense: Boolean,
    ) = withInMemoryDb { inMemoryDb ->
        val (merge, _) = seedMergedThenLinked(inMemoryDb, auto, e = 100.0, i = 300.0, j = 200.0)
        if (deleteExpense) inMemoryDb.transactionWriteDao().delete(inMemoryDb.requireTxn(1))

        assertUnmergeRefusedUnchanged(inMemoryDb, merge)
        val linked = inMemoryDb.requireTxn(2)
        assertEquals(100.0, linked.amount)
        assertEquals(TransactionType.INCOME, linked.transactionType)
        assertTrue(linked.isExcluded)
        assertEquals(400.0, inMemoryDb.requireTxn(assertNotNull(linked.linkedSurplusTxnId)).amount)
    }

    @Test
    fun `unmerge refuses a manual-merged linked reimbursement that produced a surplus`() =
        runTest { assertSurplusUnmergeRefused(auto = false, deleteExpense = false) }

    @Test
    fun `unmerge refuses an auto-merged linked reimbursement that produced a surplus`() =
        runTest { assertSurplusUnmergeRefused(auto = true, deleteExpense = false) }

    @Test
    fun `unmerge refuses an orphaned surplus-linked reimbursement - MANUAL`() =
        runTest { assertSurplusUnmergeRefused(auto = false, deleteExpense = true) }

    @Test
    fun `unmerge refuses an orphaned surplus-linked reimbursement - AUTO`() =
        runTest { assertSurplusUnmergeRefused(auto = true, deleteExpense = true) }

    @Test
    fun `unmerge refuses a legacy income that was linked before it was merged`() =
        runTest {
            withInMemoryDb { inMemoryDb ->
                // Pre-#572 row: R=500 linked to E=1000 (E=500), then X=300 merged into R (R=800).
                val writeDao = inMemoryDb.transactionWriteDao()
                writeDao.insert(typedTransaction(1, 500.0, TransactionType.EXPENSE))
                writeDao.insert(
                    typedTransaction(2, 800.0, TransactionType.INCOME).copy(parentReimbursementId = 1, isExcluded = true),
                )
                inMemoryDb.mergeRecordDao().insert(
                    manualRecord(300.0, TransactionType.INCOME, originalParentAmount = 500.0, id = 0, childDescription = "Txn 3")
                        .copy(parentTxnId = 2, mergeGroupId = "g-legacy"),
                )
                val merge = realUseCase(inMemoryDb)

                assertUnmergeRefusedUnchanged(inMemoryDb, merge)
                assertEquals(500.0, inMemoryDb.requireTxn(1).amount)
                assertEquals(800.0, inMemoryDb.requireTxn(2).amount)

                // Accepted legacy outcome (Open Product Decision 6): unlink adds back the current 800, so after the
                // unmerge E stays overstated by the merged-in 300, which the user can correct by editing the expense.
                ManageReimbursementUseCase(inMemoryDb, TestDispatcherProvider()).unlinkReimbursement(2)
                assertEquals(1300.0, inMemoryDb.requireTxn(1).amount)
                assertNull(inMemoryDb.requireTxn(2).parentReimbursementId)

                merge.unmerge(2)
                assertEquals(500.0, inMemoryDb.requireTxn(2).amount)
                assertEquals(300.0, inMemoryDb.txnByDescription("Txn 3").amount)
                assertEquals(1300.0, inMemoryDb.requireTxn(1).amount)
            }
        }

    @Test
    fun `unmerge of an orphaned linked reimbursement proceeds`() =
        runTest {
            withInMemoryDb { inMemoryDb ->
                val (merge, _) = seedMergedThenLinked(inMemoryDb, auto = false, e = 1000.0, i = 300.0, j = 100.0)
                inMemoryDb.transactionWriteDao().delete(inMemoryDb.requireTxn(1))

                merge.unmerge(2)

                val income = inMemoryDb.requireTxn(2)
                assertEquals(300.0, income.amount)
                assertEquals(1, income.parentReimbursementId)
                assertEquals(100.0, inMemoryDb.txnByDescription("Txn 3").amount)
                assertTrue(inMemoryDb.mergeRecordDao().getAllForParentAnyType(2).isEmpty())
            }
        }

    /** Stubs a merged parent 1 (INCOME 400, linked to expense 99, no surplus) with one MANUAL or AUTO record. */
    private suspend fun stubLinkedParentUnmerge(
        auto: Boolean,
        expenseExists: Boolean,
    ) {
        val manual = manualRecord(100.0, TransactionType.INCOME, originalParentAmount = 300.0)
        val record = if (auto) manual.copy(mergeType = MergeType.AUTO, mergeGroupId = "") else manual
        `when`(mergeRecordDao.getForParentSync(1)).thenReturn(record)
        `when`(mergeRecordDao.getAllForGroup(record.mergeGroupId)).thenReturn(listOf(record))
        `when`(mergeRecordDao.getAllForParentSync(1)).thenReturn(listOf(record))
        val parent = linkedReimbursementChild(1, 400.0).copy(isExcluded = true)
        if (expenseExists) stubTransactions(parent, typedTransaction(99, 600.0, TransactionType.EXPENSE)) else stubTransactions(parent)
    }

    /** Asserts a refused unmerge made no write at all. */
    private suspend fun verifyNothingUnmerged() {
        verify(transactionWriteDao, never()).updateAmount(any(), any())
        verify(transactionWriteDao, never()).updateTransactionType(any(), any())
        verify(transactionWriteDao, never()).updateDate(any(), any())
        verify(transactionWriteDao, never()).updateNotes(any(), any())
        verify(transactionWriteDao, never()).insert(any())
        verify(mergeRecordDao, never()).deleteByGroupId(any())
        verify(mergeRecordDao, never()).deleteById(any())
        verify(deletedSmsHashDao, never()).deleteByHash(any())
    }

    private suspend fun assertMockUnmergeRefused(auto: Boolean) {
        stubLinkedParentUnmerge(auto, expenseExists = true)

        assertFailsWith<LinkedReimbursementUnmergeException> { useCase.unmerge(1) }

        verifyNothingUnmerged()
    }

    @Test
    fun `unmerge MANUAL refuses a linked-reimbursement parent before any write`() = runTest { assertMockUnmergeRefused(auto = false) }

    @Test
    fun `unmerge AUTO refuses a linked-reimbursement parent before any write`() = runTest { assertMockUnmergeRefused(auto = true) }

    @Test
    fun `unmerge AUTO proceeds when the linked expense no longer exists`() =
        runTest {
            stubLinkedParentUnmerge(auto = true, expenseExists = false)

            useCase.unmerge(1)

            verify(transactionWriteDao).updateAmount(1, 300.0)
        }

    @Test
    fun `observeMergeRecord delegates to MergeRecordDao`() =
        runTest {
            val record =
                MergeRecord(
                    id = 1,
                    parentTxnId = 1,
                    originalParentAmount = 100.0,
                    originalParentDate = 1000L,
                    originalParentNotes = null,
                    childDescription = "Child",
                    childAmount = 50.0,
                    childDate = 2000L,
                    childAccountId = 1,
                    childCategoryId = 1,
                    childTransactionType = TransactionType.EXPENSE,
                    childSource = "SMS",
                    childNotes = null,
                    childSourceSmsId = null,
                    childSourceSmsHash = null,
                    childSmsSignature = null,
                    childOriginalDescription = null,
                    childOriginalAmount = null,
                    childCurrencyCode = null,
                    childConversionRate = null,
                    mergeGroupId = "g1",
                    mergeType = MergeType.MANUAL,
                )
            `when`(mergeRecordDao.observeForParent(1)).thenReturn(flowOf(record))

            useCase.observeMergeRecord(1).test {
                val item = awaitItem()
                assertNotNull(item)
                assertEquals(1, item.parentTxnId)
                cancelAndIgnoreRemainingEvents()
            }
        }
}
