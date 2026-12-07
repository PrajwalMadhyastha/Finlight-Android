// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/receiver/SmsReceiver.kt
// REASON: REFACTOR (Bug Fix) — The receiver is now a thin dispatcher.
// All heavy processing (ML inference, NER, parsing, DB writes) has been moved
// to SmsProcessorWorker, which runs under WorkManager with a 10-minute
// guaranteed execution window. This eliminates the risk of the Android OS
// killing the receiver mid-work (Doze mode, memory pressure) before the
// transaction is saved.
//
// The receiver's only job is now to extract the raw SMS data from the Intent
// and immediately enqueue a SmsProcessorWorker for each message. goAsync()
// is no longer needed.
// =================================================================================
package io.pm.finlight

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import androidx.annotation.VisibleForTesting
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import io.pm.finlight.utils.SecureLog
import io.pm.finlight.workers.SmsProcessorWorker

class SmsReceiver : BroadcastReceiver() {
    private val tag = "SmsReceiver"

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val nonNullMessages = messages.filterNotNull()
        if (nonNullMessages.isEmpty()) return

        val messagesBySender = nonNullMessages.groupBy { it.originatingAddress }
        dispatchMessages(context, messagesBySender)
    }

    @VisibleForTesting
    internal fun dispatchMessages(
        context: Context,
        messagesBySender: Map<String?, List<SmsMessage>>,
    ) {
        for ((sender, parts) in messagesBySender) {
            if (sender.isNullOrBlank() || parts.isEmpty()) continue
            val body = parts.joinToString("") { it.messageBody.orEmpty() }
            if (body.isBlank()) continue
            val date = parts.firstOrNull()?.timestampMillis?.takeIf { it > 0L } ?: System.currentTimeMillis()

            SecureLog.d(tag, "SMS received (senderHash=${sender.hashCode()}). Enqueuing SmsProcessorWorker.")

            val workRequest =
                OneTimeWorkRequestBuilder<SmsProcessorWorker>()
                    .setInputData(
                        workDataOf(
                            SmsProcessorWorker.KEY_SENDER to sender,
                            SmsProcessorWorker.KEY_BODY to body,
                            SmsProcessorWorker.KEY_DATE to date,
                        ),
                    )
                    .build()

            WorkManager.getInstance(context).enqueue(workRequest)
        }
    }
}
