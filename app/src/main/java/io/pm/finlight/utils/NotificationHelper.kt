// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/utils/NotificationHelper.kt
// REASON: REFACTOR - The `showDailyReportNotification` function has been
// simplified. It no longer contains complex logic to build a title string from a
// percentage. Instead, it now accepts a pre-constructed, intelligent title
// directly from the `DailyReportWorker`, making this helper cleaner and more
// focused on its presentation role.
//
// REASON: FEATURE (Backup) - The `showAutoBackupNotification` function now
// accepts a timestamp and includes it in the notification body for clarity.
// =================================================================================
package io.pm.finlight.utils

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.TaskStackBuilder
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import io.pm.finlight.*
import io.pm.finlight.data.model.TimePeriod
import java.text.NumberFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

internal fun canPostNotifications(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }

object NotificationHelper {
    private const val DEEP_LINK_URI_EDIT = "app://finlight.pm.io/transaction_detail"
    private const val DEEP_LINK_URI_REPORT_BASE = "app://finlight.pm.io/report"

    // --- UPDATED: New deep link for the confirm-pending bottom sheet ---
    private const val DEEP_LINK_URI_CONFIRM_PENDING = "app://finlight.pm.io/confirm_pending_transaction"
    private const val DEEP_LINK_URI_ADD_RECURRING = "app://finlight.pm.io/add_recurring_transaction"
    private const val DEEP_LINK_URI_APPROVE = "app://finlight.pm.io/approve_transaction_screen"
    private const val MASKED_CURRENCY = "₹ ****"
    private const val PUBLIC_TITLE = "Finlight"
    private const val PUBLIC_MESSAGE_DEFAULT = "New financial update"
    private const val PUBLIC_MESSAGE_TRANSACTION = "New transaction recorded"
    private const val NO_EXPENSES_MESSAGE = "No expenses recorded for this period."
    const val BACKUP_NOTIFICATION_ID = 99

    private fun createPublicNotification(
        context: Context,
        channelId: String,
        title: String = PUBLIC_TITLE,
        message: String = PUBLIC_MESSAGE_DEFAULT,
    ): Notification =
        NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(title)
            .setContentText(message)
            .build()

    /**
     * Marks the notification [NotificationCompat.VISIBILITY_PRIVATE] with a generic public version.
     *
     * Android shows the public version only when the user hides sensitive lock-screen content. With default system
     * settings a secure lock screen shows the private content, so this redaction alone protects nothing there.
     *
     * Invariant: no transaction, total or surplus amount and no merchant name is inserted into any rendered text
     * (title, text, style lines, action titles) of a notification built with this function. User-entered goal, account
     * and category names are shown as entered. Callers of [showDailyReportNotification] must pass a `title` without
     * amounts or merchant names. Deep links and intent extras are not rendered and may carry transaction data.
     */
    private fun NotificationCompat.Builder.withLockScreenRedaction(
        context: Context,
        channelId: String,
        publicMessage: String = PUBLIC_MESSAGE_DEFAULT,
    ): NotificationCompat.Builder =
        setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                createPublicNotification(
                    context = context,
                    channelId = channelId,
                    message = publicMessage,
                ),
            )

    fun canPostNotifications(context: Context): Boolean = io.pm.finlight.utils.canPostNotifications(context)

    fun showAutoBackupNotification(
        context: Context,
        backupTimestamp: Long,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) {
            return
        }

        // --- NEW: Format the timestamp ---
        val sdf = FormatUtils.getFormatter("dd MMM, hh:mm a", Locale.getDefault())
        val formattedTime = sdf.format(Date(backupTimestamp))
        val contentText = "Your Finlight data and settings were backed up at $formattedTime (receipt photos excluded from cloud backup)."

        val builder =
            NotificationCompat.Builder(context, MainApplication.BACKUP_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("Backup Complete")
                // --- UPDATED: Use the new content text ---
                .setContentText(contentText)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setAutoCancel(true)
                .withLockScreenRedaction(context, MainApplication.BACKUP_CHANNEL_ID)

        with(NotificationManagerCompat.from(context)) {
            notify(BACKUP_NOTIFICATION_ID, builder.build())
        }
    }

    fun showTravelModeSmsNotification(
        context: Context,
        potentialTxn: PotentialTransaction,
        travelSettings: TravelModeSettings,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) {
            return
        }

        val homeCurrencySymbol = CurrencyHelper.getCurrencySymbol("INR")
        val foreignCurrencyCode = travelSettings.currencyCode
        val contentTitle = "Transaction while traveling?"
        val contentText = "Was this transaction in $foreignCurrencyCode or $homeCurrencySymbol?"

        val foreignTxn = potentialTxn.copy(isForeignCurrency = true)
        val foreignJson = PotentialTransactionNavArg.encode(foreignTxn)
        val foreignIntent =
            Intent(
                Intent.ACTION_VIEW,
                "$DEEP_LINK_URI_APPROVE?potentialTxnJson=$foreignJson".toUri(),
            ).apply {
                `package` = context.packageName
            }
        val foreignPendingIntent: PendingIntent? =
            TaskStackBuilder.create(context).run {
                addNextIntentWithParentStack(foreignIntent)
                getPendingIntent(
                    potentialTxn.sourceSmsId.toInt() + 1,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }

        val homeTxn = potentialTxn.copy(isForeignCurrency = false)
        val homeJson = PotentialTransactionNavArg.encode(homeTxn)
        val homeIntent =
            Intent(
                Intent.ACTION_VIEW,
                "$DEEP_LINK_URI_APPROVE?potentialTxnJson=$homeJson".toUri(),
            ).apply {
                `package` = context.packageName
            }
        val homePendingIntent: PendingIntent? =
            TaskStackBuilder.create(context).run {
                addNextIntentWithParentStack(homeIntent)
                getPendingIntent(
                    potentialTxn.sourceSmsId.toInt() + 2,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }

        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle(contentTitle)
                .setContentText(contentText)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .addAction(0, "It was in $foreignCurrencyCode", foreignPendingIntent)
                .addAction(0, "It was in $homeCurrencySymbol", homePendingIntent)
                .withLockScreenRedaction(
                    context,
                    MainApplication.TRANSACTION_CHANNEL_ID,
                    PUBLIC_MESSAGE_TRANSACTION,
                )

        with(NotificationManagerCompat.from(context)) {
            notify(potentialTxn.sourceSmsId.toInt(), builder.build())
        }
    }

    /**
     * Shows the notification for a newly captured transaction.
     *
     * @param merchantTotalSpent never rendered. It only decides whether the masked "Total spent here" line is shown
     * in privacy mode.
     * @param isPrivacyMode shows masked amounts instead of wording without amounts.
     */
    @JvmOverloads
    fun showRichTransactionNotification(
        context: Context,
        details: TransactionDetails,
        visitCount: Int,
        merchantTotalSpent: Double = 0.0,
        isPrivacyMode: Boolean = false,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) {
            return
        }

        val pendingIntent = transactionDetailPendingIntent(context, details.transaction.id)

        val title = "Finlight · ${details.accountName}"
        val contentText =
            if (isPrivacyMode) {
                "$MASKED_CURRENCY · $PUBLIC_MESSAGE_TRANSACTION"
            } else {
                PUBLIC_MESSAGE_TRANSACTION
            }

        val categoryBitmap = createCategoryIconBitmap(context, details)

        val inboxStyle =
            NotificationCompat.InboxStyle()
                // --- MODIFIED: Use the contentText for the big title ---
                .setBigContentTitle(contentText)
                .setSummaryText(details.categoryName ?: "Uncategorized")

        if (isPrivacyMode) {
            val totalLabel =
                if (details.transaction.transactionType == TransactionType.INCOME) "income this month" else "spent this month"
            inboxStyle.addLine("$MASKED_CURRENCY $totalLabel")
        }

        if (visitCount > 0 && details.transaction.transactionType != TransactionType.INCOME) {
            val visitText =
                when (visitCount) {
                    1 -> "This is your first visit here."
                    2 -> "This is your 2nd visit here."
                    3 -> "This is your 3rd visit here."
                    else -> "This is your ${visitCount}th visit here."
                }
            inboxStyle.addLine(visitText)
            if (isPrivacyMode && merchantTotalSpent > 0.0) {
                inboxStyle.addLine("Total spent here: $MASKED_CURRENCY")
            }
        }

        val builder =
            NotificationCompat.Builder(context, MainApplication.RICH_TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle(title)
                .setContentText(contentText)
                .setLargeIcon(categoryBitmap)
                .setPriority(NotificationCompat.PRIORITY_HIGH) // Retained as requested
                .setContentIntent(pendingIntent)
                .setStyle(inboxStyle)
                .setAutoCancel(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .addAction(0, "View Details", pendingIntent)
                .withLockScreenRedaction(
                    context,
                    MainApplication.RICH_TRANSACTION_CHANNEL_ID,
                    PUBLIC_MESSAGE_TRANSACTION,
                )

        with(NotificationManagerCompat.from(context)) {
            notify(details.transaction.id, builder.build())
        }
    }

    @DrawableRes
    private fun getFallbackDrawableRes(iconKey: String?): Int {
        return when (iconKey) {
            "restaurant", "fastfood" -> R.drawable.ic_restaurant
            "shopping_cart", "shopping_bag" -> R.drawable.ic_shopping_cart
            "receipt_long", "schedule" -> R.drawable.ic_receipt_long
            "local_gas_station" -> R.drawable.ic_local_gas_station
            "travel_explore" -> R.drawable.ic_travel_explore
            "work", "business" -> R.drawable.ic_work
            "favorite", "fitness_center" -> R.drawable.ic_favorite
            "school" -> R.drawable.ic_school
            "directions_car" -> R.drawable.ic_directions_car
            "home", "house" -> R.drawable.ic_home
            "shield" -> R.drawable.ic_shield
            "star" -> R.drawable.ic_star
            "swap_horiz" -> R.drawable.ic_swap_horiz
            "trending_up" -> R.drawable.ic_trending_up
            "redo" -> R.drawable.ic_redo
            "add_card" -> R.drawable.ic_add_card
            "two_wheeler" -> R.drawable.ic_two_wheeler
            "credit_score" -> R.drawable.ic_credit_score
            "people" -> R.drawable.ic_people
            "group" -> R.drawable.ic_group
            "card_giftcard" -> R.drawable.ic_card_giftcard
            "pets" -> R.drawable.ic_pets
            "account_balance" -> R.drawable.ic_account_balance
            "more_horiz" -> R.drawable.ic_more_horiz
            else -> R.drawable.ic_help_outline
        }
    }

    private fun createCategoryIconBitmap(
        context: Context,
        details: TransactionDetails,
    ): Bitmap {
        val width = 128
        val height = (width * 1.2).toInt()
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)

        val colorKey = details.categoryColorKey ?: "gray_light"
        val backgroundColor = CategoryIconHelper.getIconBackgroundColor(colorKey).toArgb()
        val backgroundPaint =
            Paint().apply {
                color = backgroundColor
                style = Paint.Style.FILL
                isAntiAlias = true
            }
        canvas.drawCircle(width / 2f, height / 2f, width / 2f, backgroundPaint)

        val iconKey = details.categoryIconKey

        if (iconKey != null && iconKey != "letter_default" && iconKey != "category") {
            val drawableResId = getFallbackDrawableRes(iconKey)
            val iconDrawable = ContextCompat.getDrawable(context, drawableResId)

            if (iconDrawable == null) {
                SecureLog.e(
                    "NotificationHelper",
                    "Failed to load drawable for key '$iconKey' (Res ID: $drawableResId)",
                )
            }

            val iconSize = (width * 0.6).toInt()
            val iconLeft = (width - iconSize) / 2
            val iconTop = (height - iconSize) / 2
            iconDrawable?.setBounds(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize)
            iconDrawable?.setTint(android.graphics.Color.BLACK)
            iconDrawable?.draw(canvas)
        } else {
            val categoryName = details.categoryName ?: "Other"
            val text = categoryName.firstOrNull()?.uppercase() ?: "?"
            val textPaint =
                Paint().apply {
                    color = android.graphics.Color.BLACK
                    textSize = width * 0.5f
                    textAlign = Paint.Align.CENTER
                    isAntiAlias = true
                    typeface =
                        android.graphics.Typeface.create(
                            android.graphics.Typeface.DEFAULT,
                            android.graphics.Typeface.BOLD,
                        )
                }
            val textY = (height / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
            canvas.drawText(text, width / 2f, textY, textPaint)
        }

        return bitmap
    }

    fun showRecurringPatternDetectedNotification(
        context: Context,
        pattern: RecurringPattern,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) {
            return
        }

        val deepLinkUri = "app://finlight.pm.io/dashboard".toUri()

        val intent =
            Intent(Intent.ACTION_VIEW, deepLinkUri).apply {
                `package` = context.packageName
            }

        val pendingIntent =
            PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("New Recurring Pattern Detected")
                .setContentText("We noticed a payment you make regularly. Tap to review.")
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .withLockScreenRedaction(context, MainApplication.TRANSACTION_CHANNEL_ID)

        NotificationManagerCompat.from(context).notify(pattern.smsSignature.hashCode(), builder.build())
    }

    /**
     * Fired when a recurring rule becomes due. Points to the ConfirmPendingBottomSheet
     * via the confirm_pending_transaction deep link, passing both the draft transaction
     * ID and the rule ID so the sheet can load all the context it needs.
     */
    fun showRecurringTransactionDueNotification(
        context: Context,
        rule: RecurringTransaction,
        draftTransactionId: Int,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) {
            return
        }

        // Deep link: confirm_pending_transaction/{draftTransactionId}/{ruleId}
        val deepLinkUri = "$DEEP_LINK_URI_CONFIRM_PENDING/$draftTransactionId/${rule.id}".toUri()

        val intent =
            Intent(Intent.ACTION_VIEW, deepLinkUri).apply {
                `package` = context.packageName
            }

        val pendingIntent: PendingIntent? =
            TaskStackBuilder.create(context).run {
                addNextIntentWithParentStack(intent)
                getPendingIntent(
                    draftTransactionId,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }

        val contentText = "A recurring payment is due. Tap to confirm."

        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("Recurring Payment Due")
                .setContentText(contentText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .addAction(0, "Confirm Payment", pendingIntent)
                .withLockScreenRedaction(context, MainApplication.TRANSACTION_CHANNEL_ID)

        with(NotificationManagerCompat.from(context)) {
            notify(draftTransactionId, builder.build())
        }
    }

    /**
     * Fired when a variable bill differs clearly from its usual amount. The amounts only select the
     * "higher"/"lower" wording and are never rendered.
     */
    fun showVariableBillAnomalyNotification(
        context: Context,
        rule: RecurringTransaction,
        transactionId: Int,
        actualAmount: Double,
        averageAmount: Double,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) {
            return
        }
        val direction = if (actualAmount > averageAmount) "higher" else "lower"
        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("Anomaly in Variable Bill")
                .setContentText("A variable bill was $direction than usual. Open Finlight to review.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(transactionDetailPendingIntent(context, transactionId))
                .setAutoCancel(true)
                .withLockScreenRedaction(context, MainApplication.TRANSACTION_CHANNEL_ID)
        NotificationManagerCompat.from(context).notify(rule.id + 5000, builder.build())
    }

    /**
     * Quiet, low-priority notification fired when a recurring payment was auto-approved.
     * Gives the user awareness without demanding attention.
     */
    fun showAutoApprovedPaymentNotification(
        context: Context,
        rule: RecurringTransaction,
        transactionId: Int,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) return

        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("Recurring Payment Saved")
                .setContentText("A recurring payment was auto-approved. Open Finlight to view it.")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(transactionDetailPendingIntent(context, transactionId))
                .setAutoCancel(true)
                .withLockScreenRedaction(context, MainApplication.TRANSACTION_CHANNEL_ID)

        with(NotificationManagerCompat.from(context)) {
            notify("auto_${rule.id}".hashCode(), builder.build())
        }
    }

    /**
     * Opens the transaction detail screen of [transactionId] on top of its parent back stack.
     * The transaction id is the request code, so each transaction gets its own PendingIntent.
     */
    private fun transactionDetailPendingIntent(
        context: Context,
        transactionId: Int,
    ): PendingIntent? {
        val intent =
            Intent(Intent.ACTION_VIEW, "$DEEP_LINK_URI_EDIT/$transactionId".toUri()).apply {
                `package` = context.packageName
            }
        return TaskStackBuilder.create(context).run {
            addNextIntentWithParentStack(intent)
            getPendingIntent(
                transactionId,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }

    private fun createEnhancedSummaryNotification(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        totalExpenses: Double,
        topCategories: List<CategorySpending>,
        deepLinkUri: String,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) {
            return
        }

        val intent = Intent(Intent.ACTION_VIEW, deepLinkUri.toUri())
        intent.`package` = context.packageName

        val pendingIntent: PendingIntent? =
            TaskStackBuilder.create(context).run {
                addNextIntentWithParentStack(intent)
                getPendingIntent(
                    notificationId,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }

        val contentText =
            if (totalExpenses > 0.0) "Your spending summary is ready. Tap to review." else NO_EXPENSES_MESSAGE

        val inboxStyle =
            NotificationCompat.InboxStyle()
                .setBigContentTitle(title)
                .setSummaryText("Tap to review the details")

        if (topCategories.isNotEmpty()) {
            inboxStyle.addLine("Top spends:")
            for (category in topCategories.take(3)) { // Limit to top 3 for clarity
                inboxStyle.addLine("• ${category.categoryName}")
            }
        } else {
            inboxStyle.addLine(NO_EXPENSES_MESSAGE)
        }

        val builder =
            NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle(title)
                .setContentText(contentText)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setStyle(inboxStyle)
                .setAutoCancel(true)
                .addAction(android.R.drawable.ic_menu_view, "Review", pendingIntent)
                .withLockScreenRedaction(context, channelId)

        with(NotificationManagerCompat.from(context)) {
            notify(notificationId, builder.build())
        }
    }

    /**
     * Prompts the user to merge [newTxn] into [parentTxn], showing their combined total.
     *
     * @param isPrivacyMode shows the total as a masked amount.
     */
    fun showMergeTransactionNotification(
        context: Context,
        newTxn: Transaction,
        parentTxn: Transaction,
        isPrivacyMode: Boolean,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) return

        val totalAmount =
            if (isPrivacyMode) {
                MASKED_CURRENCY
            } else {
                NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(newTxn.amount + parentTxn.amount)
            }

        val mergeIntent =
            Intent().apply {
                setClassName(context, "io.pm.finlight.receiver.MergeActionReceiver")
                action = "ACTION_MERGE"
                putExtra("parentTxnId", parentTxn.id)
                putExtra("childTxnId", newTxn.id)
            }
        val mergePendingIntent =
            PendingIntent.getBroadcast(
                context,
                newTxn.id * 10,
                mergeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val dismissIntent =
            Intent().apply {
                setClassName(context, "io.pm.finlight.receiver.MergeActionReceiver")
                action = "ACTION_DISMISS"
                putExtra("childTxnId", newTxn.id)
            }
        val dismissPendingIntent =
            PendingIntent.getBroadcast(
                context,
                newTxn.id * 10 + 1,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val contentText = "Another charge at ${newTxn.description}. Merge for a total of $totalAmount?"

        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("Merge Transactions?")
                .setContentText(contentText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(mergePendingIntent)
                .addAction(0, "Merge", mergePendingIntent)
                .addAction(0, "Dismiss", dismissPendingIntent)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)

        with(NotificationManagerCompat.from(context)) {
            notify(newTxn.id + 10000, builder.build())
        }
    }

    /**
     * Replaces the merge prompt for [childTxnId] with a notice that the merge was refused because the
     * transaction has linked reimbursements. Carries no amount or merchant text.
     */
    fun showReimbursedMergeRefusedNotification(
        context: Context,
        childTxnId: Int,
    ) {
        postMergeRefusedNotification(
            context = context,
            childTxnId = childTxnId,
            contentText = "This transaction has linked reimbursements. Unlink them first, then merge it from the app.",
        )
    }

    /**
     * Replaces the merge prompt for [childTxnId] with a notice that the merge was refused because the
     * transaction is itself linked as a reimbursement. Carries no amount or merchant text.
     */
    fun showLinkedReimbursementMergeRefusedNotification(
        context: Context,
        childTxnId: Int,
    ) {
        postMergeRefusedNotification(
            context = context,
            childTxnId = childTxnId,
            contentText = "This transaction is linked as a reimbursement. Unlink it first, then merge it from the app.",
        )
    }

    /**
     * Replaces the merge prompt for [childTxnId] with a notice that the merge was refused because the
     * earlier transaction is itself linked as a reimbursement. Carries no amount or merchant text.
     */
    fun showLinkedReimbursementParentMergeRefusedNotification(
        context: Context,
        childTxnId: Int,
    ) {
        postMergeRefusedNotification(
            context = context,
            childTxnId = childTxnId,
            contentText = "The earlier transaction is linked as a reimbursement. Unlink it first, then merge them from the app.",
        )
    }

    /**
     * Replaces the merge prompt for [childTxnId] with a notice that the merge was refused because one of the
     * transactions is split, pending or skipped. Carries no amount or merchant text.
     */
    fun showSplitOrPendingMergeRefusedNotification(
        context: Context,
        childTxnId: Int,
    ) {
        postMergeRefusedNotification(
            context = context,
            childTxnId = childTxnId,
            contentText = "One of these transactions is split, pending or skipped, so they can't be merged.",
        )
    }

    private fun postMergeRefusedNotification(
        context: Context,
        childTxnId: Int,
        contentText: String,
    ) {
        if (!canPostNotifications(context)) return

        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("Can't merge")
                .setContentText(contentText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)

        with(NotificationManagerCompat.from(context)) {
            // Same id as the merge prompt, so this notice replaces it.
            notify(childTxnId + 10000, builder.build())
        }
    }

    fun showDailyReportNotification(
        context: Context,
        // --- UPDATED: Receive the intelligent title directly
        title: String,
        totalExpenses: Double,
        topCategories: List<CategorySpending>,
        dateMillis: Long,
    ) {
        val deepLinkUri = "$DEEP_LINK_URI_REPORT_BASE/${TimePeriod.DAILY}?date=$dateMillis"

        createEnhancedSummaryNotification(
            context,
            MainApplication.DAILY_REPORT_CHANNEL_ID,
            2,
            title,
            totalExpenses,
            topCategories,
            deepLinkUri,
        )
    }

    fun showWeeklySummaryNotification(
        context: Context,
        totalExpenses: Double,
        percentageChange: Int?,
        topCategories: List<CategorySpending>,
    ) {
        val title =
            when {
                percentageChange == null -> "Your Weekly Summary"
                percentageChange == 0 -> "Spends same as last week"
                percentageChange > 0 -> "Spends up by $percentageChange% this week"
                else -> "Spends down by ${abs(percentageChange)}% this week"
            }
        createEnhancedSummaryNotification(
            context,
            MainApplication.SUMMARY_CHANNEL_ID,
            3,
            title,
            totalExpenses,
            topCategories,
            "$DEEP_LINK_URI_REPORT_BASE/${TimePeriod.WEEKLY}",
        )
    }

    fun showMonthlySummaryNotification(
        context: Context,
        calendar: Calendar,
        totalExpenses: Double,
        percentageChange: Int?,
        topCategories: List<CategorySpending>,
    ) {
        val monthName =
            calendar.getDisplayName(Calendar.MONTH, Calendar.LONG, Locale.getDefault()) ?: "Month"
        val title =
            when {
                percentageChange == null -> "Your $monthName Summary"
                percentageChange == 0 -> "Spends same as last month"
                percentageChange > 0 -> "Spends up by $percentageChange% in $monthName"
                else -> "Spends down by ${abs(percentageChange)}% in $monthName"
            }
        val deepLinkUri = "$DEEP_LINK_URI_REPORT_BASE/${TimePeriod.MONTHLY}?showPreviousMonth=true"

        createEnhancedSummaryNotification(
            context,
            MainApplication.MONTHLY_SUMMARY_CHANNEL_ID,
            4,
            title,
            totalExpenses,
            topCategories,
            deepLinkUri,
        )
    }

    fun showAutoSaveConfirmationNotification(
        context: Context,
        transaction: Transaction,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) {
            return
        }

        val detailIntent =
            Intent(
                Intent.ACTION_VIEW,
                "$DEEP_LINK_URI_EDIT/${transaction.id}".toUri(),
                context,
                MainActivity::class.java,
            )

        val pendingIntent: PendingIntent? =
            TaskStackBuilder.create(context).run {
                addNextIntentWithParentStack(detailIntent)
                getPendingIntent(
                    transaction.id,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }

        val groupKey = "finlight_transaction_group_${transaction.id}"

        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("Transaction Auto-Saved")
                .setContentText("Saved a new transaction. Tap to edit or categorize.")
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setGroup(groupKey)
                .addAction(android.R.drawable.ic_menu_edit, "Edit", pendingIntent)
                .withLockScreenRedaction(
                    context,
                    MainApplication.TRANSACTION_CHANNEL_ID,
                    PUBLIC_MESSAGE_TRANSACTION,
                )

        with(NotificationManagerCompat.from(context)) {
            notify(transaction.id, builder.build())
        }
    }

    fun showTransactionNotification(
        context: Context,
        transaction: Transaction,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) {
            return
        }

        val pendingIntent = transactionDetailPendingIntent(context, transaction.id)

        val typeText = transaction.transactionType.name.lowercase().replaceFirstChar { it.uppercase() }
        val bigText = "$typeText detected. Tap to review and categorize."

        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("New Transaction Found")
                .setContentText("Tap to review a new transaction.")
                .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .addAction(R.drawable.ic_notification_logo, "Review & Categorize", pendingIntent)
                .withLockScreenRedaction(
                    context,
                    MainApplication.TRANSACTION_CHANNEL_ID,
                    PUBLIC_MESSAGE_TRANSACTION,
                )

        with(NotificationManagerCompat.from(context)) {
            notify(transaction.id, builder.build())
        }
    }

    /**
     * Shows a high-priority notification when the amount parser flagged a transaction as suspicious.
     *
     * The transaction has already been saved (with [Transaction.needsReview] = true) so no data
     * is lost. The notification invites the user to tap and verify the amount on the edit screen.
     *
     * Triggered by Options A (large amount) or D (low NER confidence).
     */
    fun showSuspiciousAmountNotification(
        context: Context,
        transaction: Transaction,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) return

        val pendingIntent = transactionDetailPendingIntent(context, transaction.id)

        val bigText =
            "⚠️ A captured transaction amount looks unusual.\n\nPlease tap to verify — the transaction has been saved but marked for review."

        val builder =
            NotificationCompat.Builder(context, MainApplication.TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("⚠️ Suspicious Amount Detected")
                .setContentText("A transaction amount looks unusual. Tap to verify.")
                .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .addAction(android.R.drawable.ic_menu_edit, "Review Now", pendingIntent)
                .withLockScreenRedaction(
                    context,
                    MainApplication.TRANSACTION_CHANNEL_ID,
                    PUBLIC_MESSAGE_TRANSACTION,
                )

        with(NotificationManagerCompat.from(context)) {
            notify(transaction.id, builder.build())
        }
    }

    // --- NEW: Goal Notifications ---
    fun showGoalSurplusNotification(
        context: Context,
        topGoal: GoalWithAccountName?,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) return

        val deepLinkUri = "app://finlight.pm.io/dashboard".toUri()
        val intent = Intent(Intent.ACTION_VIEW, deepLinkUri).apply { `package` = context.packageName }
        val pendingIntent =
            PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val bigText =
            if (topGoal != null) {
                "You had a surplus last month! Want to put some of it towards '${topGoal.name}'?"
            } else {
                "You had a surplus last month! Great job staying under budget."
            }

        val builder =
            NotificationCompat.Builder(context, MainApplication.GOALS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle("Budget Surplus! 🎉")
                .setContentText("You had a surplus last month. Tap to view.")
                .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .withLockScreenRedaction(context, MainApplication.GOALS_CHANNEL_ID)

        with(NotificationManagerCompat.from(context)) {
            notify("surplus_nudge".hashCode(), builder.build())
        }
    }

    fun showGoalMilestoneNotification(
        context: Context,
        goalName: String,
        percentReached: Int,
    ) {
        val canShowNotification = canPostNotifications(context)

        if (!canShowNotification) return

        val deepLinkUri = "app://finlight.pm.io/dashboard".toUri()
        val intent = Intent(Intent.ACTION_VIEW, deepLinkUri).apply { `package` = context.packageName }
        val pendingIntent =
            PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val title = if (percentReached >= 100) "Goal Reached! 🥳" else "Milestone Reached! 🚀"
        val text =
            if (percentReached >= 100) {
                "Congratulations! You've reached your savings goal for '$goalName'."
            } else {
                "You're $percentReached% of the way to your goal for '$goalName'. Keep it up!"
            }

        val builder =
            NotificationCompat.Builder(context, MainApplication.GOALS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .withLockScreenRedaction(context, MainApplication.GOALS_CHANNEL_ID)

        with(NotificationManagerCompat.from(context)) {
            notify("milestone_$goalName".hashCode(), builder.build())
        }
    }
}
