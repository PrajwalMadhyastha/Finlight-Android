package io.pm.finlight.ui.viewmodel

import io.pm.finlight.Tag
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.times
import org.mockito.kotlin.verify

/** Issue #552: only the detail screen that loaded the tag/SMS state last may clear it. */
@OptIn(ExperimentalCoroutinesApi::class)
class TransactionViewModelDetailStateTest : TransactionViewModelBaseSetup() {
    private val tagsA = listOf(Tag(id = 1, name = "Goa Trip"))
    private val tagsB = listOf(Tag(id = 2, name = "Work"))
    private val keyA = Any()
    private val keyB = Any()

    private suspend fun stubTwoDetails() {
        stubDetailLoad(1, tagsA, smsId = 11L, smsBody = "SMS A")
        stubDetailLoad(2, tagsB, smsId = 22L, smsBody = "SMS B")
    }

    /** Loads each (transaction id, owner key) in order, letting every load finish before the next one starts. */
    private fun TestScope.loadInOrder(vararg loads: Pair<Int, Any>) {
        for ((id, key) in loads) {
            viewModel.loadTransactionForDetailScreen(id, key)
            advanceUntilIdle()
        }
    }

    private fun assertDetailState(
        tags: List<Tag>,
        sms: String?,
    ) {
        assertEquals(tags.toSet(), viewModel.selectedTags.value)
        assertEquals(sms, viewModel.originalSmsText.value)
    }

    @Test
    fun `clearDetailScreenState from the previous detail keeps the next detail's tags and sms`() =
        runTest {
            stubTwoDetails()
            loadInOrder(1 to keyA, 2 to keyB)

            viewModel.clearDetailScreenState(keyA)

            assertDetailState(tagsB, "SMS B")
        }

    @Test
    fun `clearDetailScreenState from the detail left by Back keeps the returning detail's state`() =
        runTest {
            stubTwoDetails()
            loadInOrder(1 to keyA, 2 to keyB, 1 to Any())

            viewModel.clearDetailScreenState(keyB)

            assertDetailState(tagsA, "SMS A")
            verify(transactionRepository, times(2)).getTagsForTransaction(1)
        }

    @Test
    fun `adding a tag after arriving from another detail keeps the original tags`() =
        runTest {
            stubTwoDetails()
            loadInOrder(1 to keyA, 2 to keyB)
            viewModel.clearDetailScreenState(keyA)
            val newTag = Tag(id = 3, name = "Reimbursable")

            viewModel.onTagSelected(newTag)
            viewModel.updateTagsForTransaction(2)
            advanceUntilIdle()

            verify(transactionRepository).updateTagsForTransaction(2, (tagsB + newTag).toSet())
        }

    @Test
    fun `clearDetailScreenState by the owner clears tags and sms and allows a reload`() =
        runTest {
            stubTwoDetails()
            loadInOrder(1 to keyA)

            viewModel.clearDetailScreenState(keyA)
            assertDetailState(emptyList(), null)

            // The owner is reset, so a repeated clear is a no-op even after the state is set again.
            viewModel.onTagSelected(tagsB.single())
            viewModel.clearDetailScreenState(keyA)
            assertEquals(tagsB.toSet(), viewModel.selectedTags.value)

            loadInOrder(1 to Any())
            assertDetailState(tagsA, "SMS A")
            verify(transactionRepository, times(2)).getTagsForTransaction(1)
        }

    @Test
    fun `default owner key is the transaction id`() =
        runTest {
            stubTwoDetails()
            viewModel.loadTransactionForDetailScreen(1)
            advanceUntilIdle()

            viewModel.clearDetailScreenState(2)
            assertDetailState(tagsA, "SMS A")

            viewModel.clearDetailScreenState(1)
            assertDetailState(emptyList(), null)
        }
}
