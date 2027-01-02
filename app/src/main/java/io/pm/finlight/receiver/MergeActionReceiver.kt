package io.pm.finlight.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.domain.usecase.LinkedReimbursementAnchorMergeException
import io.pm.finlight.domain.usecase.LinkedReimbursementChildMergeException
import io.pm.finlight.domain.usecase.ReimbursedChildMergeException
import io.pm.finlight.domain.usecase.SplitOrPendingMergeException
import io.pm.finlight.utils.NotificationHelper
import io.pm.finlight.utils.SecureLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class MergeActionReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "MergeActionReceiver"
    }

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val action = intent.action ?: return
        val parentTxnId = intent.getIntExtra("parentTxnId", -1)
        val childTxnId = intent.getIntExtra("childTxnId", -1)
        val notificationId = childTxnId + 10000

        val dispatcherProvider = ServiceLocator.provideDispatcherProvider(context)

        val pendingResult = goAsync()
        CoroutineScope(dispatcherProvider.io).launch {
            try {
                // Resolved here (off the main thread, inside the guard): on a cold process these
                // open the database, which reads the passphrase file and the Android Keystore.
                val transactionRepository = ServiceLocator.provideTransactionRepository(context)
                val mergeTransactionsUseCase = ServiceLocator.provideMergeTransactionsUseCase(context)
                if (action == "ACTION_MERGE" && parentTxnId != -1 && childTxnId != -1) {
                    val childTxn = transactionRepository.getTransactionSync(childTxnId)
                    var childSmsBody: String? = null
                    var childSmsDate: Long? = null
                    if (childTxn?.sourceSmsId != null) {
                        val smsRepository = ServiceLocator.provideSmsRepository(context)
                        val sms = smsRepository.getSmsDetailsById(childTxn.sourceSmsId)
                        if (sms != null) {
                            childSmsBody = sms.body
                            childSmsDate = sms.date
                        }
                    }
                    mergeTransactionsUseCase(parentTxnId, childTxnId, childSmsBody, childSmsDate)
                } else if (action == "ACTION_DISMISS" && childTxnId != -1) {
                    transactionRepository.dismissMerge(childTxnId)
                }
                with(NotificationManagerCompat.from(context)) {
                    cancel(notificationId)
                    if (childTxnId != -1) cancel(childTxnId)
                }
            } catch (e: ReimbursedChildMergeException) {
                // Thrown before the cancels above: the prompt is replaced by the refusal notice, and the
                // transaction's own notification (childTxnId) stays because the transaction was not merged.
                SecureLog.w(TAG, "Merge refused: transaction has linked reimbursements")
                NotificationHelper.showReimbursedMergeRefusedNotification(context, childTxnId)
            } catch (e: LinkedReimbursementChildMergeException) {
                SecureLog.w(TAG, "Merge refused: transaction is linked as a reimbursement")
                NotificationHelper.showLinkedReimbursementMergeRefusedNotification(context, childTxnId)
            } catch (e: LinkedReimbursementAnchorMergeException) {
                SecureLog.w(TAG, "Merge refused: earlier transaction is linked as a reimbursement")
                NotificationHelper.showLinkedReimbursementParentMergeRefusedNotification(context, childTxnId)
            } catch (e: SplitOrPendingMergeException) {
                SecureLog.w(TAG, "Merge refused: a transaction is split, pending or skipped")
                NotificationHelper.showSplitOrPendingMergeRefusedNotification(context, childTxnId)
            } catch (t: Throwable) {
                SecureLog.e(TAG, "Failed to handle merge notification action", t)
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
