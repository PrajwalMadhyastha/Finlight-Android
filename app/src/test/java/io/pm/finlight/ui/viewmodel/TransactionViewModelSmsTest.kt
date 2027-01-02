package io.pm.finlight.ui.viewmodel

import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.pm.finlight.Account
import io.pm.finlight.ParseResult
import io.pm.finlight.PotentialAccount
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.SmsMessage
import io.pm.finlight.Transaction
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import io.pm.finlight.SmsParser
import io.pm.finlight.Tag
import io.pm.finlight.data.db.entity.Trip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.Mockito.`when` as whenever

class TransactionViewModelSmsTest : TransactionViewModelBaseSetup() {
    @Test
    fun `approveSmsTransaction creates account if not exists and saves transaction`() =
        runTest {
            // ARRANGE
            val potentialTxn =
                PotentialTransaction(1L, "Test", 100.0, "expense", "Test Merchant", "Msg", PotentialAccount("New Account", "Bank"), "hash", originalMerchantName = "Raw Test")
            val transactionCaptor = argumentCaptor<Transaction>()
            whenever(accountRepository.findByName("New Account")).thenReturn(null).thenReturn(Account(1, "New Account", "Bank"))
            whenever(accountRepository.insert(any())).thenReturn(1L)
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)

            // ACT
            val result = viewModel.approveSmsTransaction(potentialTxn, "Test Merchant", null, null, emptySet(), false)
            advanceUntilIdle()

            // ASSERT
            assertTrue(result)
            verify(accountRepository).insert(any())
            verify(transactionRepository).insertTransactionWithTags(transactionCaptor.capture(), eq(emptySet()))
            assertEquals("Test Merchant", transactionCaptor.firstValue.description)
            assertEquals("Raw Test", transactionCaptor.firstValue.originalDescription)
        }

    @Test
    fun `approveSmsTransaction saves foreign transaction correctly`() =
        runTest {
            // ARRANGE
            val potentialTxn =
                PotentialTransaction(1L, "Test", 100.0, "expense", "Test Merchant", "Msg", PotentialAccount("New Account", "Bank"), "hash", originalMerchantName = "Raw Foreign")
            val transactionCaptor = argumentCaptor<Transaction>()
            whenever(accountRepository.findByName("New Account")).thenReturn(Account(1, "New Account", "Bank"))
            val travelSettings =
                TravelModeSettings(
                    isEnabled = true, tripName = "Trip", tripType = TripType.INTERNATIONAL,
                    startDate = 0L, endDate = Long.MAX_VALUE, currencyCode = "EUR", conversionRate = 90f,
                )
            whenever(settingsRepository.getTravelModeSettings()).thenReturn(flowOf(travelSettings))
            initializeViewModel()
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)

            // ACT
            val result = viewModel.approveSmsTransaction(potentialTxn, "Test Merchant", null, null, emptySet(), true)
            advanceUntilIdle()

            // ASSERT
            assertTrue(result)
            verify(transactionRepository).insertTransactionWithTags(transactionCaptor.capture(), eq(emptySet()))
            assertEquals("Test Merchant", transactionCaptor.firstValue.description)
            assertEquals("Raw Foreign", transactionCaptor.firstValue.originalDescription)
            assertEquals(9000.0, transactionCaptor.firstValue.amount, 0.01)
        }

    @Test
    fun `autoSaveSmsTransaction saves transaction with correct details`() =
        runTest {
            // ARRANGE
            val potentialTxn =
                PotentialTransaction(1L, "Test", 100.0, "expense", "Auto Merchant", "Msg", PotentialAccount("Cash", "Wallet"), "hash", 1, originalMerchantName = "Raw Auto")
            val transactionCaptor = argumentCaptor<Transaction>()
            whenever(accountRepository.findByName("Cash")).thenReturn(Account(1, "Cash", "Wallet"))
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)

            // ACT
            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            // ASSERT
            assertTrue(result)
            verify(transactionRepository).insertTransactionWithTags(transactionCaptor.capture(), eq(emptySet()))
            assertEquals("Auto Merchant", transactionCaptor.firstValue.description)
            assertEquals("Raw Auto", transactionCaptor.firstValue.originalDescription)
            assertEquals(1, transactionCaptor.firstValue.categoryId)
        }

    @Test
    fun `autoSaveSmsTransaction handles IGNORE conflict on account creation`() =
        runTest {
            // ARRANGE
            val potentialTxn =
                PotentialTransaction(1L, "Test", 100.0, "expense", "Auto Merchant", "Msg", PotentialAccount("ConcurrentAccount", "Bank"), "hash", 1)
            val transactionCaptor = argumentCaptor<Transaction>()

            // 1st call returns null (simulate race condition start)
            // 2nd call returns the existing account (simulate finding it after IGNORE)
            whenever(accountRepository.findByName("ConcurrentAccount"))
                .thenReturn(null)
                .thenReturn(Account(99, "ConcurrentAccount", "Bank"))

            // Simulate IGNORE conflict returning -1
            whenever(accountRepository.insert(any())).thenReturn(-1L)

            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)

            // ACT
            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            // ASSERT
            assertTrue(result)
            verify(transactionRepository).insertTransactionWithTags(transactionCaptor.capture(), eq(emptySet()))
            assertEquals(99, transactionCaptor.firstValue.accountId)
        }

    @Test
    fun `autoSaveSmsTransaction creates new account and uses getAccountByIdSync`() =
        runTest {
            // ARRANGE
            val potentialTxn =
                PotentialTransaction(
                    1L,
                    "Test",
                    100.0,
                    "expense",
                    "Auto Merchant",
                    "Msg",
                    PotentialAccount("NewAccount", "Bank"),
                    "hash",
                    1,
                )
            val transactionCaptor = argumentCaptor<Transaction>()

            whenever(accountRepository.findByName("NewAccount")).thenReturn(null)
            whenever(accountRepository.insert(Account(name = "NewAccount", type = "Bank"))).thenReturn(5L)
            whenever(accountRepository.getAccountByIdSync(5)).thenReturn(Account(5, "NewAccount", "Bank"))
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)

            // ACT
            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            // ASSERT
            assertTrue(result)
            verify(accountRepository).getAccountByIdSync(5)
            verify(transactionRepository).insertTransactionWithTags(transactionCaptor.capture(), eq(emptySet()))
            assertEquals(5, transactionCaptor.firstValue.accountId)
        }

    @Test
    fun `reparseTransactionFromSms updates transaction with new parsed data`() =
        runTest {
            // ARRANGE
            mockkObject(SmsParser)
            val originalTxn =
                Transaction(
                    id = 1,
                    description = "Old",
                    categoryId = 1,
                    amount = 100.0,
                    date = 0,
                    accountId = 1,
                    notes = null,
                    sourceSmsId = 123L,
                )
            val sms = SmsMessage(123L, "Sender", "New Merchant spent 150", 0L)
            val newParsedTxn = PotentialTransaction(123L, "Sender", 150.0, "expense", "New Merchant", "Msg", categoryId = 2)

            whenever(transactionRepository.getTransactionById(1)).thenReturn(flowOf(originalTxn))
            whenever(smsRepository.getSmsDetailsById(123L)).thenReturn(sms)
            whenever(merchantMappingRepository.allMappings).thenReturn(flowOf(emptyList()))

            // Mock the object SmsParser to return our desired new transaction
            coEvery {
                SmsParser.parseWithReason(any(), any(), any(), any(), any(), any(), any(), any(), any())
            } returns ParseResult.Success(newParsedTxn)

            // ACT
            viewModel.reparseTransactionFromSms(1)
            advanceUntilIdle()

            // ASSERT
            verify(transactionRepository).updateDescription(1, "New Merchant")
            verify(transactionRepository).updateCategoryId(1, 2)

            unmockkObject(SmsParser)
        }

    @Test
    fun `reparseTransactionFromSms updates account when new parsed account is detected`() =
        runTest {
            // ARRANGE
            mockkObject(SmsParser)
            val originalTxn =
                Transaction(
                    id = 1,
                    description = "Old",
                    categoryId = 1,
                    amount = 100.0,
                    date = 0,
                    accountId = 1,
                    notes = null,
                    sourceSmsId = 123L,
                )
            val sms = SmsMessage(123L, "Sender", "New Merchant spent 150 from HDFC", 0L)
            val newParsedTxn =
                PotentialTransaction(
                    sourceSmsId = 123L,
                    smsSender = "Sender",
                    amount = 150.0,
                    transactionType = "expense",
                    merchantName = "New Merchant",
                    originalMessage = "Msg",
                    potentialAccount = PotentialAccount("HDFC Bank", "Bank"),
                    categoryId = 2,
                )

            whenever(transactionRepository.getTransactionById(1)).thenReturn(flowOf(originalTxn))
            whenever(smsRepository.getSmsDetailsById(123L)).thenReturn(sms)
            whenever(merchantMappingRepository.allMappings).thenReturn(flowOf(emptyList()))

            whenever(accountRepository.getAccountByIdSync(1)).thenReturn(Account(1, "Old Bank", "Bank"))
            whenever(accountRepository.findByName("HDFC Bank")).thenReturn(null)
            whenever(accountRepository.insert(Account(name = "HDFC Bank", type = "Bank"))).thenReturn(2L)
            whenever(accountRepository.getAccountByIdSync(2)).thenReturn(Account(2, "HDFC Bank", "Bank"))

            coEvery {
                SmsParser.parseWithReason(any(), any(), any(), any(), any(), any(), any(), any(), any())
            } returns ParseResult.Success(newParsedTxn)

            // ACT
            viewModel.reparseTransactionFromSms(1)
            advanceUntilIdle()

            // ASSERT
            verify(accountRepository).getAccountByIdSync(1)
            verify(accountRepository).insert(Account(name = "HDFC Bank", type = "Bank"))
            verify(accountRepository).getAccountByIdSync(2)
            verify(transactionRepository).updateAccountId(1, 2)

            unmockkObject(SmsParser)
        }

    @Test
    fun `deleteTransaction records sourceSmsHash in deny-list before deleting`() =
        runTest {
            // ARRANGE
            val hash = "sms_hash_abc123"
            val transactionToDelete =
                Transaction(
                    id = 1, description = "Test", amount = 1.0, date = 0,
                    accountId = 1, categoryId = 1, notes = null,
                    sourceSmsHash = hash,
                )

            // ACT
            viewModel.deleteTransaction(transactionToDelete)
            advanceUntilIdle()

            // ASSERT: deny-list insert must be called with the hash
            verify(transactionRepository).insertDeletedSmsHash(hash)
            // AND the transaction itself must be deleted
            verify(transactionRepository).delete(transactionToDelete)
        }

    @Test
    fun `deleteTransaction without sourceSmsHash does not insert into deny-list`() =
        runTest {
            // ARRANGE — manual entry, no SMS hash
            val transactionToDelete =
                Transaction(
                    id = 2, description = "Manual", amount = 50.0, date = 0,
                    accountId = 1, categoryId = 1, notes = null,
                    sourceSmsHash = null,
                )

            // ACT
            viewModel.deleteTransaction(transactionToDelete)
            advanceUntilIdle()

            // ASSERT: deny-list must NOT be touched for non-SMS transactions
            verify(transactionRepository, never()).insertDeletedSmsHash(any())
            verify(transactionRepository).delete(transactionToDelete)
        }

    @Test
    fun `onConfirmDeleteSelection records SMS hashes in deny-list before deleting`() =
        runTest {
            // Arrange
            val id1 = 1
            val id2 = 2
            val hash1 = "sms_hash_bulk_1"
            val hash2 = "sms_hash_bulk_2"
            viewModel.enterSelectionMode(id1)
            viewModel.toggleTransactionSelection(id2)
            viewModel.onDeleteSelectionClick()
            advanceUntilIdle()

            // Stub: both selected transactions have SMS hashes
            whenever(transactionRepository.getSmsHashesByIds(any())).thenReturn(listOf(hash1, hash2))

            // Act
            viewModel.onConfirmDeleteSelection()
            advanceUntilIdle()

            // Assert: deny-list must be updated for each hash
            verify(transactionRepository).insertDeletedSmsHash(hash1)
            verify(transactionRepository).insertDeletedSmsHash(hash2)
            // And the bulk delete must still happen
            verify(transactionRepository).deleteByIds(any())
        }

    @Test
    fun `clearOriginalSms clears the sms text flow`() =
        runTest {
            // Arrange
            val transactionId = 1
            val smsBody = "This is the original SMS body"
            stubDetailLoad(transactionId, smsId = 123L, smsBody = smsBody)

            initializeViewModel()

            viewModel.originalSmsText.test {
                assertNull("Initial state should be null", awaitItem())

                // Act 1: Load the SMS
                viewModel.loadTransactionForDetailScreen(transactionId)
                advanceUntilIdle()

                // Assert 1: SMS is loaded
                assertEquals(smsBody, awaitItem())

                // Act 2: Clear the SMS
                viewModel.clearOriginalSms()

                // Assert 2: SMS is cleared
                assertNull(awaitItem())

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `autoSaveSmsTransaction uses account alias if found`() =
        runTest {
            // Arrange
            val potentialAccount = PotentialAccount("Alias", "Bank")
            val potentialTxn =
                PotentialTransaction(
                    sourceSmsId = 1L,
                    smsSender = "S1",
                    amount = 100.0,
                    transactionType = "expense",
                    merchantName = "M",
                    originalMessage = "Msg",
                    potentialAccount = potentialAccount,
                    sourceSmsHash = "hash",
                )
            whenever(accountRepository.findOrCreateByName("Alias", "Bank")).thenReturn(Account(2, "Alias", "Bank"))
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)

            // Act
            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            // Assert
            assertTrue(result)
            val captor = argumentCaptor<Transaction>()
            verify(transactionRepository).insertTransactionWithTags(captor.capture(), any())
            assertEquals(2, captor.firstValue.accountId)
        }

    @Test
    fun `autoSaveSmsTransaction returns false when insertTransactionWithTags returns -1L`() =
        runTest {
            val potentialTxn =
                PotentialTransaction(1L, "Test", 100.0, "expense", "Auto Merchant", "Msg", PotentialAccount("Cash", "Wallet"), "hash", 1)
            whenever(accountRepository.findByName("Cash")).thenReturn(Account(1, "Cash", "Wallet"))
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(-1L)

            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            assertFalse(result)
        }

    @Test
    fun `autoSaveSmsTransaction returns false when existsBySmsHash returns true`() =
        runTest {
            val potentialTxn =
                PotentialTransaction(1L, "Test", 100.0, "expense", "Auto Merchant", "Msg", PotentialAccount("Cash", "Wallet"), "existing_hash", 1)
            whenever(transactionRepository.existsBySmsHash("existing_hash")).thenReturn(true)

            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            assertFalse(result)
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `approveSmsTransaction returns false when insertTransactionWithTags returns -1L`() =
        runTest {
            val potentialTxn =
                PotentialTransaction(1L, "Test", 100.0, "expense", "Test Merchant", "Msg", PotentialAccount("Cash", "Bank"), "hash")
            whenever(accountRepository.findByName("Cash")).thenReturn(Account(1, "Cash", "Bank"))
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(-1L)

            val result = viewModel.approveSmsTransaction(potentialTxn, "Test Merchant", null, null, emptySet(), false)
            advanceUntilIdle()

            assertFalse(result)
        }

    @Test
    fun `approveSmsTransaction returns false when existsBySmsHash returns true`() =
        runTest {
            val potentialTxn =
                PotentialTransaction(1L, "Test", 100.0, "expense", "Test Merchant", "Msg", PotentialAccount("Cash", "Bank"), "existing_hash")
            whenever(transactionRepository.existsBySmsHash("existing_hash")).thenReturn(true)

            val result = viewModel.approveSmsTransaction(potentialTxn, "Test Merchant", null, null, emptySet(), false)
            advanceUntilIdle()

            assertFalse(result)
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `approveSmsTransaction returns false and updates hash when legacy sourceSmsHash exists in database`() =
        runTest {
            val sender = "AM-HDFCBK"
            val message = "Spent Rs. 100 at Swiggy"
            val currentHash = SmsParser.computeSmsHash(sender, message)
            val legacyHash = SmsParser.computeLegacySmsHash(sender, message)
            val potentialTxn =
                PotentialTransaction(1L, sender, 100.0, "expense", "Test Merchant", message, PotentialAccount("Cash", "Bank"), currentHash)
            whenever(transactionRepository.existsBySmsHash(currentHash)).thenReturn(false)
            whenever(transactionRepository.existsBySmsHash(legacyHash)).thenReturn(true)

            val result = viewModel.approveSmsTransaction(potentialTxn, "Test Merchant", null, null, emptySet(), false)
            advanceUntilIdle()

            assertFalse(result)
            verify(transactionRepository).updateSmsHashByLegacy(oldHash = legacyHash, newHash = currentHash)
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `autoSaveSmsTransaction returns false and updates hash when legacy sourceSmsHash exists in database`() =
        runTest {
            val sender = "AM-HDFCBK"
            val message = "Spent Rs. 100 at Swiggy"
            val currentHash = SmsParser.computeSmsHash(sender, message)
            val legacyHash = SmsParser.computeLegacySmsHash(sender, message)
            val potentialTxn =
                PotentialTransaction(1L, sender, 100.0, "expense", "Auto Merchant", message, PotentialAccount("Cash", "Wallet"), currentHash, 1)
            whenever(transactionRepository.existsBySmsHash(currentHash)).thenReturn(false)
            whenever(transactionRepository.existsBySmsHash(legacyHash)).thenReturn(true)

            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            assertFalse(result)
            verify(transactionRepository).updateSmsHashByLegacy(oldHash = legacyHash, newHash = currentHash)
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `autoSaveSmsTransaction returns false when current sourceSmsHash exists in deletedSmsHashDao`() =
        runTest {
            val sender = "AM-HDFCBK"
            val message = "Spent Rs. 100 at Swiggy"
            val currentHash = SmsParser.computeSmsHash(sender, message)
            val legacyHash = SmsParser.computeLegacySmsHash(sender, message)
            val potentialTxn =
                PotentialTransaction(1L, sender, 100.0, "expense", "Auto Merchant", message, PotentialAccount("Cash", "Wallet"), currentHash, 1)
            whenever(transactionRepository.existsBySmsHash(currentHash)).thenReturn(false)
            whenever(transactionRepository.existsBySmsHash(legacyHash)).thenReturn(false)
            whenever(transactionRepository.existsDeletedSmsHash(currentHash)).thenReturn(true)
            whenever(transactionRepository.existsDeletedSmsHash(legacyHash)).thenReturn(false)

            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            assertFalse(result)
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `autoSaveSmsTransaction returns false and inserts upgraded hash when legacy sourceSmsHash exists in deletedSmsHashDao`() =
        runTest {
            val sender = "AM-HDFCBK"
            val message = "Spent Rs. 100 at Swiggy"
            val currentHash = SmsParser.computeSmsHash(sender, message)
            val legacyHash = SmsParser.computeLegacySmsHash(sender, message)
            val potentialTxn =
                PotentialTransaction(1L, sender, 100.0, "expense", "Auto Merchant", message, PotentialAccount("Cash", "Wallet"), currentHash, 1)
            whenever(transactionRepository.existsBySmsHash(currentHash)).thenReturn(false)
            whenever(transactionRepository.existsBySmsHash(legacyHash)).thenReturn(false)
            whenever(transactionRepository.existsDeletedSmsHash(currentHash)).thenReturn(false)
            whenever(transactionRepository.existsDeletedSmsHash(legacyHash)).thenReturn(true)

            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            assertFalse(result)
            verify(transactionRepository).insertDeletedSmsHash(currentHash)
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `approveSmsTransaction returns false when current sourceSmsHash exists in deletedSmsHashDao`() =
        runTest {
            val sender = "AM-HDFCBK"
            val message = "Spent Rs. 100 at Swiggy"
            val currentHash = SmsParser.computeSmsHash(sender, message)
            val legacyHash = SmsParser.computeLegacySmsHash(sender, message)
            val potentialTxn =
                PotentialTransaction(1L, sender, 100.0, "expense", "Test Merchant", message, PotentialAccount("Cash", "Bank"), currentHash)
            whenever(transactionRepository.existsBySmsHash(currentHash)).thenReturn(false)
            whenever(transactionRepository.existsBySmsHash(legacyHash)).thenReturn(false)
            whenever(transactionRepository.existsDeletedSmsHash(currentHash)).thenReturn(true)
            whenever(transactionRepository.existsDeletedSmsHash(legacyHash)).thenReturn(false)

            val result = viewModel.approveSmsTransaction(potentialTxn, "Test Merchant", null, null, emptySet(), false)
            advanceUntilIdle()

            assertFalse(result)
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `approveSmsTransaction returns false and inserts upgraded hash when legacy sourceSmsHash exists in deletedSmsHashDao`() =
        runTest {
            val sender = "AM-HDFCBK"
            val message = "Spent Rs. 100 at Swiggy"
            val currentHash = SmsParser.computeSmsHash(sender, message)
            val legacyHash = SmsParser.computeLegacySmsHash(sender, message)
            val potentialTxn =
                PotentialTransaction(1L, sender, 100.0, "expense", "Test Merchant", message, PotentialAccount("Cash", "Bank"), currentHash)
            whenever(transactionRepository.existsBySmsHash(currentHash)).thenReturn(false)
            whenever(transactionRepository.existsBySmsHash(legacyHash)).thenReturn(false)
            whenever(transactionRepository.existsDeletedSmsHash(currentHash)).thenReturn(false)
            whenever(transactionRepository.existsDeletedSmsHash(legacyHash)).thenReturn(true)

            val result = viewModel.approveSmsTransaction(potentialTxn, "Test Merchant", null, null, emptySet(), false)
            advanceUntilIdle()

            assertFalse(result)
            verify(transactionRepository).insertDeletedSmsHash(currentHash)
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    // -------------------------------------------------------------------------
    // Issue #305 / Remediation: Amount Positivity and Account Sanitization
    // -------------------------------------------------------------------------

    @Test
    fun `autoSaveSmsTransaction drops non-positive, NaN, or Infinite amount and returns false`() =
        runTest {
            val baseTxn =
                PotentialTransaction(
                    sourceSmsId = 1L,
                    smsSender = "AM-HDFCBK",
                    amount = 0.0,
                    transactionType = "expense",
                    merchantName = "Test",
                    originalMessage = "Msg",
                    potentialAccount = PotentialAccount("HDFC", "Bank"),
                    sourceSmsHash = "hash1",
                )

            assertFalse(viewModel.autoSaveSmsTransaction(baseTxn.copy(amount = 0.0)))
            assertFalse(viewModel.autoSaveSmsTransaction(baseTxn.copy(amount = -50.0)))
            assertFalse(viewModel.autoSaveSmsTransaction(baseTxn.copy(amount = Double.NaN)))
            assertFalse(viewModel.autoSaveSmsTransaction(baseTxn.copy(amount = Double.POSITIVE_INFINITY)))
            assertFalse(viewModel.autoSaveSmsTransaction(baseTxn.copy(amount = Double.NEGATIVE_INFINITY)))
            advanceUntilIdle()

            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `autoSaveSmsTransaction sanitizes account name before checking alias or dao`() =
        runTest {
            val dirtyAccount = "HDFC\n\u0000\t Bank. Do not share OTP."
            val expectedCleanName = "HDFC Bank"
            val potentialTxn =
                PotentialTransaction(
                    sourceSmsId = 1L,
                    smsSender = "AM-HDFCBK",
                    amount = 100.0,
                    transactionType = "expense",
                    merchantName = "Test",
                    originalMessage = "Msg",
                    potentialAccount = PotentialAccount(dirtyAccount, "Bank"),
                    sourceSmsHash = "hash2",
                )
            whenever(accountRepository.findByName(expectedCleanName)).thenReturn(Account(1, expectedCleanName, "Bank"))
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)

            val result = viewModel.autoSaveSmsTransaction(potentialTxn)
            advanceUntilIdle()

            assertTrue(result)
            verify(accountRepository).findOrCreateByName(expectedCleanName, "Bank")
        }

    @Test
    fun `approveSmsTransaction drops non-positive, NaN, or Infinite amount and returns false`() =
        runTest {
            val baseTxn =
                PotentialTransaction(
                    sourceSmsId = 1L,
                    smsSender = "AM-HDFCBK",
                    amount = 0.0,
                    transactionType = "expense",
                    merchantName = "Test",
                    originalMessage = "Msg",
                    potentialAccount = PotentialAccount("HDFC", "Bank"),
                    sourceSmsHash = "hash3",
                )

            assertFalse(viewModel.approveSmsTransaction(baseTxn.copy(amount = 0.0), "Test", null, null, emptySet(), false))
            assertFalse(viewModel.approveSmsTransaction(baseTxn.copy(amount = -100.0), "Test", null, null, emptySet(), false))
            assertFalse(viewModel.approveSmsTransaction(baseTxn.copy(amount = Double.NaN), "Test", null, null, emptySet(), false))
            assertFalse(viewModel.approveSmsTransaction(baseTxn.copy(amount = Double.POSITIVE_INFINITY), "Test", null, null, emptySet(), false))
            advanceUntilIdle()

            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `approveSmsTransaction sanitizes account name before checking or inserting account`() =
        runTest {
            val dirtyAccount = "SBI\nBank A/c 1234. Ignore OTP."
            val expectedCleanName = "SBI Bank A/c 1234"
            val potentialTxn =
                PotentialTransaction(
                    sourceSmsId = 1L,
                    smsSender = "AM-SBIBK",
                    amount = 100.0,
                    transactionType = "expense",
                    merchantName = "Test",
                    originalMessage = "Msg",
                    potentialAccount = PotentialAccount(dirtyAccount, "Bank"),
                    sourceSmsHash = "hash4",
                )
            whenever(accountRepository.findByName(expectedCleanName)).thenReturn(null).thenReturn(Account(10, expectedCleanName, "Bank"))
            whenever(accountRepository.insert(any())).thenReturn(10L)
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)

            val result = viewModel.approveSmsTransaction(potentialTxn, "Test", null, null, emptySet(), false)
            advanceUntilIdle()

            assertTrue(result)
            val accountCaptor = argumentCaptor<Account>()
            verify(accountRepository).insert(accountCaptor.capture())
            assertEquals(expectedCleanName, accountCaptor.firstValue.name)
        }

    @Test
    fun `approveSmsTransaction falls back to conversion rate 1_0 when travel conversion rate is invalid`() =
        runTest {
            val potentialTxn =
                PotentialTransaction(
                    sourceSmsId = 1L,
                    smsSender = "AM-HDFCBK",
                    amount = 100.0,
                    transactionType = "expense",
                    merchantName = "Test Merchant",
                    originalMessage = "Msg",
                    potentialAccount = PotentialAccount("HDFC", "Bank"),
                    sourceSmsHash = "hash5",
                )
            whenever(accountRepository.findByName("HDFC")).thenReturn(Account(1, "HDFC", "Bank"))
            val invalidRateSettings =
                TravelModeSettings(
                    isEnabled = true,
                    tripName = "Trip",
                    tripType = TripType.INTERNATIONAL,
                    startDate = 0L,
                    endDate = Long.MAX_VALUE,
                    currencyCode = "EUR",
                    conversionRate = 0f,
                )
            whenever(settingsRepository.getTravelModeSettings()).thenReturn(flowOf(invalidRateSettings))
            initializeViewModel()
            val transactionCaptor = argumentCaptor<Transaction>()
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)

            val result = viewModel.approveSmsTransaction(potentialTxn, "Test Merchant", null, null, emptySet(), true)
            advanceUntilIdle()

            assertTrue(result)
            verify(transactionRepository).insertTransactionWithTags(transactionCaptor.capture(), eq(emptySet()))
            assertEquals(100.0, transactionCaptor.firstValue.amount, 0.01)
            assertEquals("EUR", transactionCaptor.firstValue.currencyCode)
        }

    private val storedUsdTrip =
        Trip(
            id = 7, name = "Abroad", startDate = 500L, endDate = 5_000L, tagId = 3,
            tripType = TripType.INTERNATIONAL, currencyCode = "USD", conversionRate = 80f,
        )

    private val foreignSmsTxn =
        PotentialTransaction(
            sourceSmsId = 1L, smsSender = "AM-HDFCBK", amount = 50.0, transactionType = "expense",
            merchantName = "Shop", originalMessage = "Msg", potentialAccount = PotentialAccount("HDFC", "Bank"),
            sourceSmsHash = "hash588", date = 1_500L,
        )

    private fun activeTrip(
        tripType: TripType,
        startDate: Long,
        endDate: Long,
    ) = TravelModeSettings(
        isEnabled = true, tripName = "Active", tripType = tripType,
        startDate = startDate, endDate = endDate, currencyCode = "EUR", conversionRate = 90f,
    )

    private fun useActiveSettings(active: TravelModeSettings?) {
        whenever(settingsRepository.getTravelModeSettings()).thenReturn(flowOf(active))
        initializeViewModel()
    }

    private suspend fun approveForeignSms(): Boolean =
        viewModel.approveSmsTransaction(foreignSmsTxn, "Shop", null, null, emptySet(), true)

    private suspend fun stubTripLookupThrows(error: Throwable) {
        whenever(tripRepository.findInternationalTripCovering(anyLong())).thenAnswer { throw error }
    }

    /** Approves the USD 50 SMS dated 1_500 with [active] settings and asserts it saved with the stored USD trip. */
    private suspend fun assertSavedWithStoredTrip(active: TravelModeSettings?) {
        useActiveSettings(active)
        stubStoredTrip(storedUsdTrip)
        whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(1L)
        val transactionCaptor = argumentCaptor<Transaction>()
        val tagsCaptor = argumentCaptor<Set<Tag>>()

        assertTrue(approveForeignSms())

        verify(tripRepository).findInternationalTripCovering(1_500L)
        verify(transactionRepository).insertTransactionWithTags(transactionCaptor.capture(), tagsCaptor.capture())
        val saved = transactionCaptor.firstValue
        assertEquals(4000.0, saved.amount, 0.001)
        assertEquals(50.0, saved.originalAmount!!, 0.001)
        assertEquals("USD", saved.currencyCode)
        assertEquals(80.0, saved.conversionRate!!, 0.001)
        assertTrue(tagsCaptor.firstValue.contains(Tag(id = 3, name = "Abroad")))
    }

    @Test
    fun `approveSmsTransaction converts with stored international trip covering the SMS date when travel settings are cleared`() =
        runTest { assertSavedWithStoredTrip(active = null) }

    @Test
    fun `approveSmsTransaction uses stored trip when a different international trip is active`() =
        runTest { assertSavedWithStoredTrip(activeTrip(TripType.INTERNATIONAL, 10_000L, 20_000L)) }

    @Test
    fun `approveSmsTransaction uses stored trip when a domestic trip not covering the date is active`() =
        runTest { assertSavedWithStoredTrip(activeTrip(TripType.DOMESTIC, 10_000L, 20_000L)) }

    @Test
    fun `approveSmsTransaction uses stored international trip when a domestic trip covering the date is active`() =
        runTest { assertSavedWithStoredTrip(activeTrip(TripType.DOMESTIC, 1_000L, 2_000L)) }

    @Test
    fun `approveSmsTransaction refuses foreign SMS with a message when no international trip covers its date`() =
        runTest {
            viewModel.uiEvent.test {
                assertFalse(approveForeignSms())

                assertEquals("Not saved: no international trip covers this transaction's date.", awaitItem())
            }
            verify(tripRepository).findInternationalTripCovering(1_500L)
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
            verify(accountRepository, never()).findOrCreateByName(anyString(), anyString())
        }

    @Test
    fun `approveSmsTransaction returns false without the refusal message when the trip lookup fails`() =
        runTest {
            stubTripLookupThrows(RuntimeException("db"))

            viewModel.uiEvent.test {
                assertFalse(approveForeignSms())

                expectNoEvents()
            }
            verify(transactionRepository, never()).insertTransactionWithTags(any(), any())
        }

    @Test
    fun `approveSmsTransaction propagates cancellation from the trip lookup`() =
        runTest {
            stubTripLookupThrows(CancellationException("cancelled"))

            try {
                approveForeignSms()
                fail("CancellationException was swallowed")
            } catch (_: CancellationException) {
            }
        }

    @Test
    fun `resolveForeignTravelSettings returns the stored trip covering the date`() =
        runTest {
            stubStoredTrip(storedUsdTrip)

            val resolved = viewModel.resolveForeignTravelSettings(1_500L)

            assertEquals("USD", resolved?.currencyCode)
            assertEquals(80f, resolved?.conversionRate)
            assertEquals("Abroad", resolved?.tripName)
            verify(tripRepository).findInternationalTripCovering(1_500L)
        }

    @Test
    fun `resolveForeignTravelSettings returns null when the trip lookup fails`() =
        runTest {
            stubTripLookupThrows(RuntimeException("db"))

            assertNull(viewModel.resolveForeignTravelSettings(1_500L))
        }

    @Test
    fun `resolveForeignTravelSettings propagates cancellation`() =
        runTest {
            stubTripLookupThrows(CancellationException("cancelled"))

            try {
                viewModel.resolveForeignTravelSettings(1_500L)
                fail("CancellationException was swallowed")
            } catch (_: CancellationException) {
            }
        }
}
