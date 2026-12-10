// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/receiver/SmsReceiver.kt
// REASON: REFACTOR (Bug Fix) — The receiver is now a thin dispatcher.
// All heavy processing (ML inference, NER, parsing, DB writes) has been moved
// to SmsProcessorWorker, which runs under WorkManager with a 10-minute
// guaranteed execution window. This eliminates the risk of the Android OS
// killing the receiver mid-work (Doze mode, memory pressure) before the
// transaction is saved.
//
// The receiver extracts raw SMS data from the Intent, checks whether SMS ingestion
// is enabled asynchronously via goAsync(), and enqueues a SmsProcessorWorker per sender.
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
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.SecureLog
import io.pm.finlight.workers.SmsProcessorWorker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SmsReceiver
    @JvmOverloads
    constructor(
        @VisibleForTesting internal var featureSettingsRepository: IFeatureSettingsRepository? = null,
        @VisibleForTesting internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : BroadcastReceiver() {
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
            val repo = featureSettingsRepository ?: ServiceLocator.provideFeatureSettingsRepository(context)
            val pendingResult = goAsync()

            CoroutineScope(ioDispatcher).launch {
                try {
                    if (repo.getSmsIngestionEnabled().first()) {
                        dispatchMessages(context, messagesBySender)
                    }
                } catch (t: Throwable) {
                    SecureLog.e(tag, "Failed to check SMS ingestion setting", t)
                } finally {
                    pendingResult?.finish()
                }
            }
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
