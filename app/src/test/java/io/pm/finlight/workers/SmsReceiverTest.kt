// =================================================================================
// FILE: ./app/src/test/java/io/pm/finlight/workers/SmsReceiverTest.kt
// REASON: REWRITE — SmsReceiver is now a thin dispatcher that only extracts
// SMS data and enqueues a SmsProcessorWorker. All tests now verify this single
// responsibility: one WorkManager job enqueued per unique SMS sender.
//
// Previous tests for parsing, account creation, travel mode, etc. have been
// moved to SmsProcessorWorkerTest and SmsTransactionSaverTest.
// =================================================================================
package io.pm.finlight.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsMessage as AndroidSmsMessage
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.verify
import io.pm.finlight.BuildConfig
import io.pm.finlight.FeatureSettingsRepository
import io.pm.finlight.IFeatureSettingsRepository
import io.pm.finlight.SmsReceiver
import io.pm.finlight.TestApplication
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.SecureLog
import io.pm.finlight.utils.throwingPreferencesDataStore
import io.pm.finlight.workers.SmsProcessorWorker
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLog

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    application = TestApplication::class,
    shadows = [SmsReceiverTest.ShadowTelephonyIntents::class],
)
class SmsReceiverTest {
    private lateinit var context: Context
    private lateinit var receiver: SmsReceiver
    private lateinit var mockWorkManager: WorkManager
    private lateinit var mockFeatureSettingsRepo: IFeatureSettingsRepository

    @Implements(Telephony.Sms.Intents::class)
    object ShadowTelephonyIntents {
        var mockSmsMessages: Array<AndroidSmsMessage?>? = emptyArray()

        @JvmStatic
        @Implementation
        fun getMessagesFromIntent(intent: Intent?): Array<AndroidSmsMessage?>? = mockSmsMessages
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        mockFeatureSettingsRepo = mockk(relaxed = true)
        every { mockFeatureSettingsRepo.getSmsIngestionEnabled() } returns flowOf(true)
        ServiceLocator.setFeatureSettingsRepository(mockFeatureSettingsRepo)
        receiver =
            SmsReceiver(
                featureSettingsRepository = mockFeatureSettingsRepo,
                ioDispatcher = UnconfinedTestDispatcher(),
            )
        SecureLog.isDebugProvider = { true }
        ShadowLog.clear()

        mockkObject(WorkManager)
        mockWorkManager = mockk(relaxed = true)
        every { WorkManager.getInstance(any()) } returns mockWorkManager
    }

    @After
    fun tearDown() {
        SecureLog.isDebugProvider = { BuildConfig.DEBUG }
        ShadowLog.clear()
        ShadowTelephonyIntents.mockSmsMessages = emptyArray()
        ServiceLocator.reset()
        unmockkAll()
    }

    private fun createSmsIntent(
        sender: String,
        body: String,
    ): Intent {
        val mockMessage = mockk<AndroidSmsMessage>()
        every { mockMessage.originatingAddress } returns sender
        every { mockMessage.messageBody } returns body
        every { mockMessage.timestampMillis } returns System.currentTimeMillis()
        ShadowTelephonyIntents.mockSmsMessages = arrayOf(mockMessage)
        return Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
    }

    // -------------------------------------------------------------------------
    // Core dispatch behaviour
    // -------------------------------------------------------------------------

    @Test
    fun `valid SMS enqueues SmsProcessorWorker`() {
        val intent = createSmsIntent("AM-HDFCBK", "Spent Rs.100 at Starbucks")
        receiver.onReceive(context, intent)
        verify(exactly = 1) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `wrong intent action does nothing`() {
        val intent = Intent("SOME_OTHER_ACTION")
        receiver.onReceive(context, intent)
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `SMS with null sender is skipped`() {
        val mockMessage = mockk<AndroidSmsMessage>()
        every { mockMessage.originatingAddress } returns null
        every { mockMessage.messageBody } returns "Spent Rs.100"
        every { mockMessage.timestampMillis } returns 1L
        ShadowTelephonyIntents.mockSmsMessages = arrayOf(mockMessage)

        receiver.onReceive(context, Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION))
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `SMS with empty sender is skipped`() {
        val mockMessage = mockk<AndroidSmsMessage>()
        every { mockMessage.originatingAddress } returns ""
        every { mockMessage.messageBody } returns "Spent Rs.100"
        every { mockMessage.timestampMillis } returns 1L
        ShadowTelephonyIntents.mockSmsMessages = arrayOf(mockMessage)

        receiver.onReceive(context, Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION))
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `SMS with whitespace sender is skipped`() {
        val mockMessage = mockk<AndroidSmsMessage>()
        every { mockMessage.originatingAddress } returns "   "
        every { mockMessage.messageBody } returns "Spent Rs.100"
        every { mockMessage.timestampMillis } returns 1L
        ShadowTelephonyIntents.mockSmsMessages = arrayOf(mockMessage)

        receiver.onReceive(context, Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION))
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `SMS with null message body is skipped`() {
        val mockMessage = mockk<AndroidSmsMessage>()
        every { mockMessage.originatingAddress } returns "AM-HDFCBK"
        every { mockMessage.messageBody } returns null
        every { mockMessage.timestampMillis } returns 1L
        ShadowTelephonyIntents.mockSmsMessages = arrayOf(mockMessage)

        receiver.onReceive(context, Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION))
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `SMS with blank message body is skipped`() {
        val mockMessage = mockk<AndroidSmsMessage>()
        every { mockMessage.originatingAddress } returns "AM-HDFCBK"
        every { mockMessage.messageBody } returns "   "
        every { mockMessage.timestampMillis } returns 1L
        ShadowTelephonyIntents.mockSmsMessages = arrayOf(mockMessage)

        receiver.onReceive(context, Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION))
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `SMS with non-positive timestamp falls back to system time`() {
        val mockMessage = mockk<AndroidSmsMessage>()
        every { mockMessage.originatingAddress } returns "AM-HDFCBK"
        every { mockMessage.messageBody } returns "Spent Rs.100"
        every { mockMessage.timestampMillis } returns 0L
        ShadowTelephonyIntents.mockSmsMessages = arrayOf(mockMessage)

        val beforeTime = System.currentTimeMillis()
        val captor = slot<OneTimeWorkRequest>()
        every { mockWorkManager.enqueue(capture(captor)) } returns mockk(relaxed = true)

        receiver.onReceive(context, Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION))
        val afterTime = System.currentTimeMillis()

        verify(exactly = 1) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
        val date = captor.captured.workSpec.input.getLong(SmsProcessorWorker.KEY_DATE, -1L)
        assert(date in beforeTime..afterTime)
    }

    @Test
    fun `messages array containing null elements does not crash and processes valid elements`() {
        val validMsg = mockk<AndroidSmsMessage>()
        every { validMsg.originatingAddress } returns "AM-HDFCBK"
        every { validMsg.messageBody } returns "Spent Rs.100"
        every { validMsg.timestampMillis } returns 1000L

        ShadowTelephonyIntents.mockSmsMessages = arrayOf(null, validMsg)
        val intent = Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
        receiver.onReceive(context, intent)

        verify(exactly = 1) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `messages array containing only null elements does nothing and does not crash`() {
        ShadowTelephonyIntents.mockSmsMessages = arrayOf(null)
        val intent = Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
        receiver.onReceive(context, intent)

        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `null messages array from intent does nothing and does not crash`() {
        ShadowTelephonyIntents.mockSmsMessages = null
        val intent = Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
        receiver.onReceive(context, intent)
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `empty messages array from intent does nothing and does not crash`() {
        ShadowTelephonyIntents.mockSmsMessages = emptyArray()
        val intent = Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
        receiver.onReceive(context, intent)
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `empty parts list for sender does not throw NoSuchElementException and is skipped`() {
        receiver.dispatchMessages(
            context,
            mapOf("AM-HDFCBK" to emptyList()),
        )
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `sender with empty parts is skipped while sender with valid parts is enqueued`() {
        val validMsg = mockk<AndroidSmsMessage>()
        every { validMsg.originatingAddress } returns "AM-ICICI"
        every { validMsg.messageBody } returns "Spent Rs.200"
        every { validMsg.timestampMillis } returns 2L

        receiver.dispatchMessages(
            context,
            mapOf(
                "AM-EMPTY" to emptyList(),
                "AM-ICICI" to listOf(validMsg),
            ),
        )
        verify(exactly = 1) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `two different senders produce two separate worker enqueues`() {
        val msg1 = mockk<AndroidSmsMessage>()
        every { msg1.originatingAddress } returns "AM-HDFCBK"
        every { msg1.messageBody } returns "Spent Rs.100"
        every { msg1.timestampMillis } returns 1L

        val msg2 = mockk<AndroidSmsMessage>()
        every { msg2.originatingAddress } returns "AM-ICICI"
        every { msg2.messageBody } returns "Spent Rs.200"
        every { msg2.timestampMillis } returns 2L

        ShadowTelephonyIntents.mockSmsMessages = arrayOf(msg1, msg2)
        receiver.onReceive(context, Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION))

        verify(exactly = 2) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `two messages from same sender are concatenated into one worker`() {
        val msg1 = mockk<AndroidSmsMessage>()
        every { msg1.originatingAddress } returns "AM-HDFCBK"
        every { msg1.messageBody } returns "Part 1 "
        every { msg1.timestampMillis } returns 1L

        val msg2 = mockk<AndroidSmsMessage>()
        every { msg2.originatingAddress } returns "AM-HDFCBK"
        every { msg2.messageBody } returns "Part 2"
        every { msg2.timestampMillis } returns 2L

        ShadowTelephonyIntents.mockSmsMessages = arrayOf(msg1, msg2)
        receiver.onReceive(context, Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION))

        // Same sender → grouped → single enqueue
        verify(exactly = 1) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `worker input data contains sender body and date`() {
        val ts = 1717000000000L
        val mockMessage = mockk<AndroidSmsMessage>()
        every { mockMessage.originatingAddress } returns "AM-HDFCBK"
        every { mockMessage.messageBody } returns "Spent Rs.500 at Zomato"
        every { mockMessage.timestampMillis } returns ts
        ShadowTelephonyIntents.mockSmsMessages = arrayOf(mockMessage)

        val captor = slot<OneTimeWorkRequest>()
        every { mockWorkManager.enqueue(capture(captor)) } returns mockk(relaxed = true)

        receiver.onReceive(context, Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION))

        val data = captor.captured.workSpec.input
        assert(data.getString(SmsProcessorWorker.KEY_SENDER) == "AM-HDFCBK")
        assert(data.getString(SmsProcessorWorker.KEY_BODY) == "Spent Rs.500 at Zomato")
        assert(data.getLong(SmsProcessorWorker.KEY_DATE, -1L) == ts)
    }

    @Test
    fun `sms dispatch does not log raw sender PII and suppresses debug logs in release mode`() {
        val sensitiveSender = "+919876543210"
        receiver.onReceive(context, createSmsIntent(sensitiveSender, "Spent Rs.500 at Zomato"))

        val debugLogs = ShadowLog.getLogsForTag("SmsReceiver")
        assertTrue(debugLogs.any { it.type == Log.DEBUG })
        assertFalse(debugLogs.any { it.msg.contains("9876543210") || it.msg.contains(sensitiveSender) })

        ShadowLog.clear()
        SecureLog.isDebugProvider = { false }
        receiver.onReceive(context, createSmsIntent(sensitiveSender, "Spent Rs.500 at Zomato"))
        assertTrue(ShadowLog.getLogsForTag("SmsReceiver").isEmpty())
    }

    @Test
    fun `SMS is skipped when ingestion is disabled`() {
        every { mockFeatureSettingsRepo.getSmsIngestionEnabled() } returns flowOf(false)
        receiver.onReceive(context, createSmsIntent("AM-HDFCBK", "Spent Rs.100 at Starbucks"))
        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
    }

    private fun spyWithPendingResult(
        target: SmsReceiver,
    ): Pair<SmsReceiver, BroadcastReceiver.PendingResult> {
        val mockPendingResult = mockk<BroadcastReceiver.PendingResult>(relaxed = true)
        val spyReceiver = spyk(target)
        every { spyReceiver.goAsync() } returns mockPendingResult
        return spyReceiver to mockPendingResult
    }

    @Test
    fun `DataStore exception during ingestion check is caught and finishes pendingResult`() {
        every { mockFeatureSettingsRepo.getSmsIngestionEnabled() } returns
            flow { throw IllegalStateException("DataStore read error") }
        val (spyReceiver, mockPendingResult) = spyWithPendingResult(receiver)

        spyReceiver.onReceive(context, createSmsIntent("AM-HDFCBK", "Spent Rs.100 at Starbucks"))

        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
        verify(exactly = 1) { mockPendingResult.finish() }
        assertTrue(ShadowLog.getLogsForTag("SmsReceiver").any { it.type == Log.ERROR })
    }

    @Test
    fun `DataStore read failure with real FeatureSettingsRepository skips dispatch and finishes pendingResult`() {
        val realRepoReceiver =
            SmsReceiver(
                featureSettingsRepository = FeatureSettingsRepository(throwingPreferencesDataStore()),
                ioDispatcher = UnconfinedTestDispatcher(),
            )
        val (spyReceiver, mockPendingResult) = spyWithPendingResult(realRepoReceiver)

        spyReceiver.onReceive(context, createSmsIntent("AM-HDFCBK", "Spent Rs.100 at Starbucks"))

        verify(exactly = 0) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
        verify(exactly = 1) { mockPendingResult.finish() }
    }

    @Test
    fun `receiver resolves ServiceLocator fallback when repository is not injected`() {
        val fallbackReceiver = SmsReceiver(ioDispatcher = UnconfinedTestDispatcher())
        val (spyReceiver, mockPendingResult) = spyWithPendingResult(fallbackReceiver)

        every { mockFeatureSettingsRepo.getSmsIngestionEnabled() } returns flowOf(true)
        spyReceiver.onReceive(context, createSmsIntent("AM-HDFCBK", "Spent Rs.100 at Starbucks"))
        verify(exactly = 1) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
        verify(exactly = 1) { mockPendingResult.finish() }

        every { mockFeatureSettingsRepo.getSmsIngestionEnabled() } returns flowOf(false)
        spyReceiver.onReceive(context, createSmsIntent("AM-HDFCBK", "Spent Rs.200 at Swiggy"))
        verify(exactly = 1) { mockWorkManager.enqueue(any<OneTimeWorkRequest>()) }
        verify(exactly = 2) { mockPendingResult.finish() }
    }
}
