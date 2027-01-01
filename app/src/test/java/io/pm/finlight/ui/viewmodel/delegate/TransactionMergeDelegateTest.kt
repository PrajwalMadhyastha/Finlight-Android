package io.pm.finlight.ui.viewmodel.delegate

import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.data.model.MergedTransactionItem
import io.pm.finlight.domain.usecase.LinkedReimbursementAnchorMergeException
import io.pm.finlight.domain.usecase.LinkedReimbursementChildMergeException
import io.pm.finlight.domain.usecase.LinkedReimbursementUnmergeException
import io.pm.finlight.domain.usecase.MergeTransactionsUseCase
import io.pm.finlight.domain.usecase.ReimbursedChildMergeException
import io.pm.finlight.domain.usecase.ReimbursedNetIncomeMergeException
import io.pm.finlight.domain.usecase.SplitOrPendingMergeException
import io.pm.finlight.utils.TestDispatcherProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when` as whenever
import org.mockito.MockitoAnnotations

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionMergeDelegateTest {
    @Mock
    private lateinit var mergeTransactionsUseCase: MergeTransactionsUseCase

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val dispatcherProvider = TestDispatcherProvider(testDispatcher)

    private lateinit var delegate: TransactionMergeDelegate

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
        delegate =
            TransactionMergeDelegate(
                coroutineScope = testScope,
                mergeTransactionsUseCase = mergeTransactionsUseCase,
                dispatcherProvider = dispatcherProvider,
            )
    }

    @Test
    fun `openReviewMergeSheet selects largest amount transaction as anchor`() =
        runTest(testDispatcher) {
            val t1 =
                TransactionDetails(
                    transaction = Transaction(id = 1, description = "A", categoryId = null, amount = 50.0, date = 0L, accountId = 1, notes = null),
                    images = emptyList(), accountName = "Bank", categoryName = null, categoryIconKey = null, categoryColorKey = null, tagNames = null,
                )
            val t2 =
                TransactionDetails(
                    transaction = Transaction(id = 2, description = "B", categoryId = null, amount = 150.0, date = 0L, accountId = 1, notes = null),
                    images = emptyList(), accountName = "Bank", categoryName = null, categoryIconKey = null, categoryColorKey = null, tagNames = null,
                )

            delegate.openReviewMergeSheet(setOf(1, 2), listOf(t1, t2))
            testScope.advanceUntilIdle()

            assertTrue(delegate.showReviewMergeSheet.value)
            assertEquals(2, delegate.anchorTransactionId.value)
        }

    @Test
    fun `dismissReviewMergeSheet resets sheet state and error`() =
        runTest(testDispatcher) {
            val t1 =
                TransactionDetails(
                    transaction = Transaction(id = 1, description = "A", categoryId = null, amount = 50.0, date = 0L, accountId = 1, notes = null),
                    images = emptyList(), accountName = "Bank", categoryName = null, categoryIconKey = null, categoryColorKey = null, tagNames = null,
                )
            val t2 =
                TransactionDetails(
                    transaction = Transaction(id = 2, description = "B", categoryId = null, amount = 150.0, date = 0L, accountId = 1, notes = null),
                    images = emptyList(), accountName = "Bank", categoryName = null, categoryIconKey = null, categoryColorKey = null, tagNames = null,
                )
            delegate.openReviewMergeSheet(setOf(1, 2), listOf(t1, t2))
            testScope.advanceUntilIdle()

            delegate.dismissReviewMergeSheet()
            assertFalse(delegate.showReviewMergeSheet.value)
            assertNull(delegate.anchorTransactionId.value)
            assertNull(delegate.mergeValidationError.value)
        }

    @Test
    fun `setAnchorTransaction updates anchor ID`() {
        delegate.setAnchorTransaction(5, setOf(1, 5))
        assertEquals(5, delegate.anchorTransactionId.value)
    }

    private fun mergeCandidate(
        id: Int,
        amount: Double,
    ) = TransactionDetails(
        transaction = Transaction(id = id, description = "T$id", categoryId = null, amount = amount, date = 0L, accountId = 1, notes = null),
        images = emptyList(),
        accountName = "Bank",
        categoryName = null,
        categoryIconKey = null,
        categoryColorKey = null,
        tagNames = null,
    )

    /** Opens the review sheet for transactions 1 (50.0) and 2 (150.0, the anchor), confirms, and returns (event, cleared). */
    private fun openSheetAndConfirmMerge(): Pair<String, Boolean> {
        delegate.openReviewMergeSheet(setOf(1, 2), listOf(mergeCandidate(1, 50.0), mergeCandidate(2, 150.0)))
        testScope.advanceUntilIdle()

        var eventMsg = ""
        var cleared = false
        delegate.confirmManualMerge(
            selectedIds = setOf(1, 2),
            onEvent = { eventMsg = it },
            onClearSelection = { cleared = true },
        )
        testScope.advanceUntilIdle()
        return eventMsg to cleared
    }

    @Test
    fun `confirmManualMerge executes merge and invokes callbacks on success`() =
        runTest(testDispatcher) {
            val (eventMsg, cleared) = openSheetAndConfirmMerge()

            verify(mergeTransactionsUseCase).manualMerge(2, listOf(1))
            assertEquals("Successfully merged 2 transactions.", eventMsg)
            assertTrue(cleared)
            assertFalse(delegate.showReviewMergeSheet.value)
        }

    /** Makes the merge throw [error], confirms it, and asserts [expectedMessage] with the sheet open and selection kept. */
    private suspend fun assertRejectionKeepsSheetOpen(
        error: Exception,
        expectedMessage: String,
    ) {
        whenever(mergeTransactionsUseCase.manualMerge(2, listOf(1))).thenThrow(error)

        val (eventMsg, cleared) = openSheetAndConfirmMerge()

        assertEquals(expectedMessage, eventMsg)
        assertFalse(cleared)
        assertTrue(delegate.showReviewMergeSheet.value)
    }

    @Test
    fun `confirmManualMerge reports reimbursed net income rejection and keeps sheet open`() =
        runTest(testDispatcher) {
            assertRejectionKeepsSheetOpen(ReimbursedNetIncomeMergeException(), REIMBURSED_NET_INCOME_MERGE_MESSAGE)
        }

    @Test
    fun `confirmManualMerge reports reimbursed child rejection and keeps sheet open`() =
        runTest(testDispatcher) {
            assertRejectionKeepsSheetOpen(ReimbursedChildMergeException(), REIMBURSED_CHILD_MERGE_MESSAGE)
        }

    @Test
    fun `confirmManualMerge reports linked reimbursement rejection and keeps sheet open`() =
        runTest(testDispatcher) {
            assertRejectionKeepsSheetOpen(
                LinkedReimbursementChildMergeException(),
                LINKED_REIMBURSEMENT_CHILD_MERGE_MESSAGE,
            )
        }

    @Test
    fun `confirmManualMerge reports linked reimbursement anchor rejection and keeps sheet open`() =
        runTest(testDispatcher) {
            assertRejectionKeepsSheetOpen(
                LinkedReimbursementAnchorMergeException(),
                LINKED_REIMBURSEMENT_ANCHOR_MERGE_MESSAGE,
            )
        }

    @Test
    fun `confirmManualMerge reports split or pending rejection and keeps sheet open`() =
        runTest(testDispatcher) {
            assertRejectionKeepsSheetOpen(
                SplitOrPendingMergeException(),
                SPLIT_OR_PENDING_MERGE_MESSAGE,
            )
        }

    @Test
    fun `confirmManualMerge reports generic failure when merge throws`() =
        runTest(testDispatcher) {
            assertRejectionKeepsSheetOpen(IllegalStateException("db failure"), "Failed to merge transactions.")
        }

    @Test
    fun `loadMergedTransactionBreakdown updates state`() =
        runTest(testDispatcher) {
            val breakdown =
                listOf(
                    MergedTransactionItem(
                        accountId = 1,
                        accountName = "Bank",
                        amount = 25.0,
                        transactionType = TransactionType.EXPENSE,
                        isAnchor = false,
                        description = "Split Item",
                        date = 0L,
                    ),
                )
            whenever(mergeTransactionsUseCase.getMergedTransactionBreakdown(10)).thenReturn(breakdown)

            delegate.loadMergedTransactionBreakdown(10)
            testScope.advanceUntilIdle()

            assertEquals(breakdown, delegate.mergedTransactionBreakdown.value)
        }

    /** Runs unmergeTransaction(10) to completion and returns the emitted event and whether onUnmerged ran. */
    private fun runUnmerge(): Pair<String?, Boolean> {
        var event: String? = null
        var unmergedCalled = false
        delegate.unmergeTransaction(10, onEvent = { event = it }, onUnmerged = { unmergedCalled = true })
        testScope.advanceUntilIdle()
        return event to unmergedCalled
    }

    @Test
    fun `unmergeTransaction delegates to mergeTransactionsUseCase`() =
        runTest(testDispatcher) {
            delegate.unmergeTransaction(10)
            testScope.advanceUntilIdle()

            verify(mergeTransactionsUseCase).unmerge(10)
        }

    @Test
    fun `unmergeTransaction calls onUnmerged after a successful unmerge`() =
        runTest(testDispatcher) {
            assertEquals(null to true, runUnmerge())
            verify(mergeTransactionsUseCase).unmerge(10)
        }

    @Test
    fun `unmergeTransaction reports linked reimbursement refusal and does not call onUnmerged`() =
        runTest(testDispatcher) {
            whenever(mergeTransactionsUseCase.unmerge(10)).thenThrow(LinkedReimbursementUnmergeException())

            assertEquals(LINKED_REIMBURSEMENT_UNMERGE_MESSAGE to false, runUnmerge())
        }

    @Test
    fun `unmergeTransaction reports generic failure and does not call onUnmerged`() =
        runTest(testDispatcher) {
            whenever(mergeTransactionsUseCase.unmerge(10)).thenThrow(IllegalStateException("db"))

            assertEquals("Failed to unmerge transactions." to false, runUnmerge())
        }

    @Test
    fun `resetBreakdown clears mergedTransactionBreakdown state`() =
        runTest(testDispatcher) {
            val breakdown =
                listOf(
                    MergedTransactionItem(
                        accountId = 1,
                        accountName = "Bank",
                        amount = 25.0,
                        transactionType = TransactionType.EXPENSE,
                        isAnchor = false,
                        description = "Split Item",
                        date = 0L,
                    ),
                )
            whenever(mergeTransactionsUseCase.getMergedTransactionBreakdown(10)).thenReturn(breakdown)

            delegate.loadMergedTransactionBreakdown(10)
            testScope.advanceUntilIdle()
            assertEquals(breakdown, delegate.mergedTransactionBreakdown.value)

            delegate.resetBreakdown()
            assertTrue(delegate.mergedTransactionBreakdown.value.isEmpty())
        }

    @Test
    fun `loadMergedTransactionBreakdown immediately resets previous breakdown before loading new breakdown`() =
        runTest(testDispatcher) {
            val breakdown =
                listOf(
                    MergedTransactionItem(
                        accountId = 1,
                        accountName = "Bank",
                        amount = 25.0,
                        transactionType = TransactionType.EXPENSE,
                        isAnchor = false,
                        description = "Split Item",
                        date = 0L,
                    ),
                )
            whenever(mergeTransactionsUseCase.getMergedTransactionBreakdown(10)).thenReturn(breakdown)
            whenever(mergeTransactionsUseCase.getMergedTransactionBreakdown(20)).thenReturn(emptyList())

            delegate.loadMergedTransactionBreakdown(10)
            testScope.advanceUntilIdle()
            assertEquals(breakdown, delegate.mergedTransactionBreakdown.value)

            delegate.loadMergedTransactionBreakdown(20)
            assertTrue(delegate.mergedTransactionBreakdown.value.isEmpty())
        }
}
