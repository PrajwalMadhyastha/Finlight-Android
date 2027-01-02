package io.pm.finlight.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.verify
import io.pm.finlight.BaseViewModelTest
import io.pm.finlight.BuildConfig
import io.pm.finlight.ISmsRepository
import io.pm.finlight.ITransactionRepository
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionType
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.domain.usecase.LinkedReimbursementAnchorMergeException
import io.pm.finlight.domain.usecase.LinkedReimbursementChildMergeException
import io.pm.finlight.domain.usecase.MergeTransactionsUseCase
import io.pm.finlight.domain.usecase.ReimbursedChildMergeException
import io.pm.finlight.domain.usecase.SplitOrPendingMergeException
import io.pm.finlight.utils.NotificationHelper
import io.pm.finlight.utils.SecureLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class MergeActionReceiverTest : BaseViewModelTest() {
    private lateinit var context: Context
    private lateinit var transactionRepository: ITransactionRepository
    private lateinit var smsRepository: ISmsRepository
    private lateinit var mergeTransactionsUseCase: MergeTransactionsUseCase
    private lateinit var receiver: MergeActionReceiver
    private lateinit var mockNotificationManager: NotificationManagerCompat

    @Before
    override fun setup() {
        super.setup()
        ShadowLog.clear()
        context = ApplicationProvider.getApplicationContext()
        transactionRepository = mockk<ITransactionRepository>(relaxed = true)
        smsRepository = mockk<ISmsRepository>(relaxed = true)
        mergeTransactionsUseCase = mockk<MergeTransactionsUseCase>(relaxed = true)

        ServiceLocator.setTransactionRepository(transactionRepository)
        ServiceLocator.setSmsRepository(smsRepository)
        ServiceLocator.setMergeTransactionsUseCase(mergeTransactionsUseCase)

        coEvery { mergeTransactionsUseCase.invoke(any(), any(), any(), any()) } returns Unit
        coEvery { transactionRepository.getTransactionSync(any()) } returns null
        coEvery { transactionRepository.dismissMerge(any()) } returns Unit

        mockkStatic(NotificationManagerCompat::class)
        mockNotificationManager = mockk<NotificationManagerCompat>(relaxed = true)
        every { NotificationManagerCompat.from(any()) } returns mockNotificationManager

        receiver = MergeActionReceiver()
    }

    @After
    override fun tearDown() {
        SecureLog.isDebugProvider = { BuildConfig.DEBUG }
        ShadowLog.clear()
        ServiceLocator.reset()
        unmockkAll()
        super.tearDown()
    }

    @Test
    fun `ACTION_MERGE triggers mergeTransactions and cancels notification`() =
        runTest {
            val intent =
                Intent("ACTION_MERGE").apply {
                    putExtra("parentTxnId", 1)
                    putExtra("childTxnId", 2)
                    putExtra("notificationId", 10002)
                }

            receiver.onReceive(context, intent)

            coVerify(timeout = 2000) { mergeTransactionsUseCase(1, 2, any(), any()) }
            verify(timeout = 2000) { mockNotificationManager.cancel(10002) }
            verify(timeout = 2000) { mockNotificationManager.cancel(2) }
            delay(100)
        }

    @Test
    fun `ACTION_DISMISS triggers dismissMerge and cancels notification`() =
        runTest {
            val intent =
                Intent("ACTION_DISMISS").apply {
                    putExtra("childTxnId", 2)
                    putExtra("notificationId", 10002)
                }

            receiver.onReceive(context, intent)

            coVerify(timeout = 2000) { transactionRepository.dismissMerge(2) }
            verify(timeout = 2000) { mockNotificationManager.cancel(10002) }
            verify(timeout = 2000) { mockNotificationManager.cancel(2) }
            delay(100)
        }

    @Test
    fun `ACTION_MERGE fetches SMS if child transaction has sourceSmsId`() =
        runTest {
            val childTxn =
                io.pm.finlight.Transaction(
                    id = 2,
                    description = "Child",
                    amount = 100.0,
                    transactionType = TransactionType.EXPENSE,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    originalDescription = "Child",
                    sourceSmsId = 5,
                )
            val sms = io.pm.finlight.SmsMessage(id = 5, sender = "Bank", body = "Test SMS body", date = 1000L)

            coEvery { transactionRepository.getTransactionSync(2) } returns childTxn
            coEvery { smsRepository.getSmsDetailsById(5) } returns sms

            val intent =
                Intent("ACTION_MERGE").apply {
                    putExtra("parentTxnId", 1)
                    putExtra("childTxnId", 2)
                    putExtra("notificationId", 10002)
                }

            receiver.onReceive(context, intent)

            coVerify(timeout = 2000) {
                mergeTransactionsUseCase(1, 2, "Test SMS body", 1000L)
            }
            delay(100)
        }

    @Test
    fun `onReceive with null action does nothing`() =
        runTest {
            val intent = Intent()
            receiver.onReceive(context, intent)
            coVerify(exactly = 0) { mergeTransactionsUseCase(any(), any(), any(), any()) }
            coVerify(exactly = 0) { transactionRepository.dismissMerge(any()) }
        }

    @Test
    fun `onReceive with unknown action cancels notification if childId valid`() =
        runTest {
            val intent =
                Intent("UNKNOWN_ACTION").apply {
                    putExtra("childTxnId", 2)
                    putExtra("notificationId", 10002)
                }
            receiver.onReceive(context, intent)
            coVerify(exactly = 0) { mergeTransactionsUseCase(any(), any(), any(), any()) }
            coVerify(exactly = 0) { transactionRepository.dismissMerge(any()) }
            verify(timeout = 2000) { mockNotificationManager.cancel(10002) }
            verify(timeout = 2000) { mockNotificationManager.cancel(2) }
            delay(100)
        }

    @Test
    fun `ACTION_MERGE with invalid IDs does not trigger merge`() =
        runTest {
            val intent =
                Intent("ACTION_MERGE").apply {
                    putExtra("parentTxnId", -1)
                    putExtra("childTxnId", -1)
                }
            receiver.onReceive(context, intent)
            coVerify(exactly = 0) { mergeTransactionsUseCase(any(), any(), any(), any()) }
            delay(100)
        }

    @Test
    fun `ACTION_DISMISS with invalid childId does not call dismissMerge`() =
        runTest {
            val intent =
                Intent("ACTION_DISMISS").apply {
                    putExtra("childTxnId", -1)
                }
            receiver.onReceive(context, intent)
            coVerify(exactly = 0) { transactionRepository.dismissMerge(any()) }
            delay(100)
        }

    @Test
    fun `ACTION_MERGE handles missing SMS details gracefully`() =
        runTest {
            val childTxn =
                io.pm.finlight.Transaction(
                    id = 2,
                    description = "Child",
                    amount = 100.0,
                    transactionType = TransactionType.EXPENSE,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    originalDescription = "Child",
                    sourceSmsId = 5,
                )
            coEvery { transactionRepository.getTransactionSync(2) } returns childTxn
            coEvery { smsRepository.getSmsDetailsById(5) } returns null

            val intent =
                Intent("ACTION_MERGE").apply {
                    putExtra("parentTxnId", 1)
                    putExtra("childTxnId", 2)
                    putExtra("notificationId", 10002)
                }

            receiver.onReceive(context, intent)

            coVerify(timeout = 2000) {
                mergeTransactionsUseCase(1, 2, null, null)
            }
            delay(100)
        }

    @Test
    fun `ACTION_MERGE uses injected MergeTransactionsUseCase from ServiceLocator`() =
        runTest {
            val customUseCase = mockk<MergeTransactionsUseCase>(relaxed = true)
            ServiceLocator.setMergeTransactionsUseCase(customUseCase)

            val intent =
                Intent("ACTION_MERGE").apply {
                    putExtra("parentTxnId", 10)
                    putExtra("childTxnId", 20)
                    putExtra("notificationId", 10020)
                }

            receiver.onReceive(context, intent)

            coVerify(timeout = 2000) { customUseCase(10, 20, any(), any()) }
            delay(100)
        }

    private fun spyWithPendingResult(): Pair<MergeActionReceiver, BroadcastReceiver.PendingResult> {
        val mockPendingResult = mockk<BroadcastReceiver.PendingResult>(relaxed = true)
        val spyReceiver = spyk(receiver)
        every { spyReceiver.goAsync() } returns mockPendingResult
        return spyReceiver to mockPendingResult
    }

    /** Sends [action] through a receiver spy and returns once its pendingResult has finished. */
    private fun receiveAndAwaitFinish(
        action: String,
        parentTxnId: Int?,
        childTxnId: Int,
    ) {
        val (spyReceiver, mockPendingResult) = spyWithPendingResult()
        val intent =
            Intent(action).apply {
                parentTxnId?.let { putExtra("parentTxnId", it) }
                putExtra("childTxnId", childTxnId)
            }

        spyReceiver.onReceive(context, intent)

        verify(timeout = 2000) { mockPendingResult.finish() }
    }

    private fun assertActionFailureHandled(
        action: String,
        parentTxnId: Int? = null,
        childTxnId: Int,
        vararg forbiddenTokens: String,
    ) {
        receiveAndAwaitFinish(action, parentTxnId, childTxnId)
        verify(exactly = 0) { mockNotificationManager.cancel(any()) }

        val logs = ShadowLog.getLogsForTag("MergeActionReceiver")
        assertTrue("Expected an error log for MergeActionReceiver", logs.any { it.type == Log.ERROR })
        val combined = logs.joinToString("\n") { "${it.msg}\n${it.throwable?.stackTraceToString().orEmpty()}" }
        assertTrue(combined.contains("Failed to handle merge notification action"))
        forbiddenTokens.forEach { token ->
            assertFalse("Log must not contain sensitive token: $token", combined.contains(token))
        }
    }

    @Test
    fun `ACTION_MERGE catches exception from mergeTransactionsUseCase, logs via SecureLog without PII, and finishes pendingResult`() =
        runTest {
            SecureLog.isDebugProvider = { false }
            coEvery { mergeTransactionsUseCase.invoke(any(), any(), any(), any()) } throws SQLiteException("disk full")

            assertActionFailureHandled("ACTION_MERGE", parentTxnId = 4321, childTxnId = 8765, "4321", "8765")
        }

    @Test
    fun `ACTION_DISMISS catches exception from dismissMerge, logs via SecureLog, and finishes pendingResult`() =
        runTest {
            SecureLog.isDebugProvider = { false }
            coEvery { transactionRepository.dismissMerge(any()) } throws SQLiteException("db error")

            assertActionFailureHandled("ACTION_DISMISS", childTxnId = 9876, forbiddenTokens = arrayOf("9876"))
        }

    @Test
    fun `ACTION_MERGE catches exception from getTransactionSync, logs via SecureLog, and finishes pendingResult`() =
        runTest {
            SecureLog.isDebugProvider = { false }
            coEvery { transactionRepository.getTransactionSync(any()) } throws SQLiteException("read failed")

            assertActionFailureHandled("ACTION_MERGE", parentTxnId = 1357, childTxnId = 2468, "1357", "2468")
        }

    @Test
    fun `ACTION_MERGE catches exception from getSmsDetailsById, logs via SecureLog, and finishes pendingResult`() =
        runTest {
            SecureLog.isDebugProvider = { false }
            val childTxn =
                io.pm.finlight.Transaction(
                    id = 2468,
                    description = "Child",
                    amount = 100.0,
                    transactionType = TransactionType.EXPENSE,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    originalDescription = "Child",
                    sourceSmsId = 555,
                )
            coEvery { transactionRepository.getTransactionSync(2468) } returns childTxn
            coEvery { smsRepository.getSmsDetailsById(555) } throws SQLiteException("sms read failed")

            assertActionFailureHandled("ACTION_MERGE", parentTxnId = 1357, childTxnId = 2468, "1357", "2468")
        }

    private fun assertProviderFailureHandled(stubFailure: () -> Unit) {
        SecureLog.isDebugProvider = { false }
        mockkObject(ServiceLocator)
        stubFailure()

        assertActionFailureHandled("ACTION_MERGE", parentTxnId = 1357, childTxnId = 2468, "1357", "2468")
    }

    @Test
    fun `ACTION_MERGE catches exception from provideTransactionRepository, logs via SecureLog, and finishes pendingResult`() =
        runTest {
            assertProviderFailureHandled {
                every { ServiceLocator.provideTransactionRepository(any()) } throws IllegalStateException("keystore unavailable")
            }
        }

    @Test
    fun `ACTION_MERGE catches exception from provideMergeTransactionsUseCase, logs via SecureLog, and finishes pendingResult`() =
        runTest {
            assertProviderFailureHandled {
                every { ServiceLocator.provideMergeTransactionsUseCase(any(), any()) } throws IllegalStateException("keystore unavailable")
            }
        }

    private fun assertMergeRefusedNotification(
        error: Exception,
        stubPoster: () -> Unit,
        verifyPoster: () -> Unit,
        expectedLogFragment: String,
    ) {
        SecureLog.isDebugProvider = { false }
        coEvery { mergeTransactionsUseCase.invoke(any(), any(), any(), any()) } throws error
        mockkObject(NotificationHelper)
        stubPoster()

        receiveAndAwaitFinish("ACTION_MERGE", parentTxnId = 1357, childTxnId = 2468)

        verifyPoster()
        // The refusal notice replaces the prompt at 12468, so neither it nor the transaction notification is cancelled.
        verify(exactly = 0) { mockNotificationManager.cancel(any()) }
        val logs = ShadowLog.getLogsForTag("MergeActionReceiver")
        val refusal = logs.single { it.type == Log.WARN }
        assertTrue(refusal.msg.contains(expectedLogFragment))
        assertFalse("Refusal log must not contain ids", listOf("1357", "2468").any { refusal.msg.contains(it) })
        assertFalse("Refusal must not be logged as a failure", logs.any { it.type == Log.ERROR })
    }

    @Test
    fun `ACTION_MERGE with reimbursed child posts refusal notification and finishes pendingResult`() =
        runTest {
            assertMergeRefusedNotification(
                error = ReimbursedChildMergeException(),
                stubPoster = { every { NotificationHelper.showReimbursedMergeRefusedNotification(any(), any()) } returns Unit },
                verifyPoster = { verify(exactly = 1) { NotificationHelper.showReimbursedMergeRefusedNotification(any(), 2468) } },
                expectedLogFragment = "Merge refused: transaction has linked reimbursements",
            )
        }

    @Test
    fun `ACTION_MERGE with linked reimbursement child posts refusal notification and finishes pendingResult`() =
        runTest {
            assertMergeRefusedNotification(
                error = LinkedReimbursementChildMergeException(),
                stubPoster = { every { NotificationHelper.showLinkedReimbursementMergeRefusedNotification(any(), any()) } returns Unit },
                verifyPoster = { verify(exactly = 1) { NotificationHelper.showLinkedReimbursementMergeRefusedNotification(any(), 2468) } },
                expectedLogFragment = "Merge refused: transaction is linked as a reimbursement",
            )
        }

    @Test
    fun `ACTION_MERGE with linked reimbursement parent posts refusal notification and finishes pendingResult`() =
        runTest {
            assertMergeRefusedNotification(
                error = LinkedReimbursementAnchorMergeException(),
                stubPoster = { every { NotificationHelper.showLinkedReimbursementParentMergeRefusedNotification(any(), any()) } returns Unit },
                verifyPoster = { verify(exactly = 1) { NotificationHelper.showLinkedReimbursementParentMergeRefusedNotification(any(), 2468) } },
                expectedLogFragment = "Merge refused: earlier transaction is linked as a reimbursement",
            )
        }

    @Test
    fun `ACTION_MERGE with split or pending transaction posts refusal notification and finishes pendingResult`() =
        runTest {
            assertMergeRefusedNotification(
                error = SplitOrPendingMergeException(),
                stubPoster = { every { NotificationHelper.showSplitOrPendingMergeRefusedNotification(any(), any()) } returns Unit },
                verifyPoster = { verify(exactly = 1) { NotificationHelper.showSplitOrPendingMergeRefusedNotification(any(), 2468) } },
                expectedLogFragment = "Merge refused: a transaction is split, pending or skipped",
            )
        }
}
