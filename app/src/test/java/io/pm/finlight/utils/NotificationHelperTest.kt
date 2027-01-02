// =================================================================================
// FILE: ./app/src/test/java/io/pm/finlight/utils/NotificationHelperTest.kt
//
// REASON: FIX (Test) - Updated the `showAutoBackupNotification` test to pass
// a mock timestamp to the function, aligning it with the new method signature
// and resolving the build error.
// =================================================================================
package io.pm.finlight.utils

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import io.pm.finlight.BaseViewModelTest
import io.pm.finlight.CategorySpending
import io.pm.finlight.MainApplication
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionType
import io.pm.finlight.RecurringTransaction
import io.pm.finlight.RecurringPattern
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import io.pm.finlight.ui.navigation.APPROVE_ARG
import io.pm.finlight.ui.navigation.APPROVE_DEEP_LINK
import io.pm.finlight.ui.navigation.APPROVE_ROUTE
import io.pm.finlight.ui.navigation.buildFinlightTestNavGraph
import io.pm.finlight.ui.navigation.matchDeepLinkArgs
import io.pm.finlight.ui.navigation.percentAndPlusPotentialTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowPendingIntent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@SuppressLint("RestrictedApi")
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class NotificationHelperTest : BaseViewModelTest() {
    private lateinit var context: Application
    private lateinit var shadowNotificationManager: ShadowNotificationManager

    @Before
    override fun setup() {
        super.setup()
        context = ApplicationProvider.getApplicationContext()
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowNotificationManager = shadowOf(notificationManager)

        val shadowApplication = shadowOf(context)
        shadowApplication.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Create all necessary notification channels for the tests
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channels =
                listOf(
                    NotificationChannel(MainApplication.BACKUP_CHANNEL_ID, "Backups", NotificationManager.IMPORTANCE_LOW),
                    NotificationChannel(MainApplication.DAILY_REPORT_CHANNEL_ID, "Daily Reports", NotificationManager.IMPORTANCE_DEFAULT),
                    NotificationChannel(
                        MainApplication.RICH_TRANSACTION_CHANNEL_ID,
                        "Rich Transactions",
                        NotificationManager.IMPORTANCE_HIGH,
                    ),
                    NotificationChannel(MainApplication.TRANSACTION_CHANNEL_ID, "Transactions", NotificationManager.IMPORTANCE_DEFAULT),
                    NotificationChannel(MainApplication.GOALS_CHANNEL_ID, "Goals", NotificationManager.IMPORTANCE_DEFAULT),
                )
            channels.forEach(notificationManager::createNotificationChannel)
        }
    }

    private fun contentText(notification: Notification): String = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    private fun bigText(notification: Notification): String = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()

    private fun inboxLines(notification: Notification): List<String> =
        notification.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).orEmpty().map { it.toString() }

    @Test
    fun `showAutoBackupNotification creates and posts a notification correctly`() {
        // Arrange
        val expectedTitle = "Backup Complete"
        val notificationId = NotificationHelper.BACKUP_NOTIFICATION_ID
        // --- FIX: Pass a mock timestamp ---
        val backupTime = System.currentTimeMillis()
        val sdf = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        val formattedTime = sdf.format(Date(backupTime))
        val expectedText =
            "Your Finlight data and settings were backed up at $formattedTime (receipt photos excluded from cloud backup)."

        // Act
        NotificationHelper.showAutoBackupNotification(context, backupTime)

        // Assert
        val postedNotification = shadowNotificationManager.getNotification(notificationId)
        assertNotNull("Notification should have been posted", postedNotification)

        val extras = postedNotification.extras
        assertEquals("Notification title should match", expectedTitle, extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Notification text should match", expectedText, extras.getString(Notification.EXTRA_TEXT))
        assertEquals("Notification channel ID should match", MainApplication.BACKUP_CHANNEL_ID, postedNotification.channelId)
        assertTrue("Notification should be auto-cancel", (postedNotification.flags and Notification.FLAG_AUTO_CANCEL) != 0)
    }

    @Test
    fun `showDailyReportNotification_buildsCorrectlyWithDeepLink`() {
        // Arrange
        val dateMillis = System.currentTimeMillis()
        val expectedUri = "app://finlight.pm.io/report/DAILY?date=$dateMillis"

        // Act
        NotificationHelper.showDailyReportNotification(context, "Test Daily Report", 123.45, emptyList(), dateMillis)

        // Assert
        val notification = shadowNotificationManager.getNotification(2) // Daily Report ID is 2
        assertNotNull("Notification should not be null", notification)
        assertEquals("Test Daily Report", notification.extras.getString(Notification.EXTRA_TITLE))

        val pendingIntent = notification.contentIntent
        assertNotNull("PendingIntent should not be null", pendingIntent)
        val shadowPendingIntent: ShadowPendingIntent = shadowOf(pendingIntent)
        val savedIntent = shadowPendingIntent.savedIntent
        assertEquals("Intent data URI should match the deep link", expectedUri, savedIntent.data.toString())
    }

    @Test
    fun `showRichTransactionNotification_buildsCorrectlyWithActionsAndDeepLink`() {
        // Arrange
        val transactionId = 123
        val details =
            TransactionDetails(
                transaction = Transaction(id = transactionId, description = "Test Coffee", amount = 4.56, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null, originalDescription = "Test Coffee"),
                images = emptyList(),
                accountName = "Test Account",
                categoryName = "Food",
                categoryIconKey = "restaurant",
                categoryColorKey = "red_light",
                tagNames = null,
            )
        val expectedUri = "app://finlight.pm.io/transaction_detail/$transactionId"

        // Act
        NotificationHelper.showRichTransactionNotification(context, details, 3)

        // Assert
        val notification = shadowNotificationManager.getNotification(transactionId)
        assertNotNull(notification)
        assertEquals("Finlight · Test Account", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("New transaction recorded", contentText(notification))
        assertEquals("New transaction recorded", notification.extras.getCharSequence(Notification.EXTRA_TITLE_BIG).toString())

        // Check content intent
        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())

        // Check action intent
        assertEquals("View Details", notification.actions[0].title)
        val actionPI = notification.actions[0].actionIntent
        val actionIntent = shadowOf(actionPI).savedIntent
        assertEquals(expectedUri, actionIntent.data.toString())

        // Check inbox style lines
        assertEquals(listOf("This is your 3rd visit here."), inboxLines(notification))
    }

    @Test
    fun `showRichTransactionNotification_withMerchantTotalSpent_showsNoTotalWhenPrivacyModeDisabled`() {
        val transactionId = 42
        val details =
            TransactionDetails(
                Transaction(
                    id = transactionId,
                    description = "Starbucks",
                    amount = 450.0,
                    date = System.currentTimeMillis(),
                    accountId = 1,
                    categoryId = 1,
                    transactionType = TransactionType.EXPENSE,
                    notes = null,
                ),
                emptyList(),
                accountName = "HDFC",
                categoryName = "Coffee",
                categoryIconKey = null,
                categoryColorKey = null,
                tagNames = null,
            )

        NotificationHelper.showRichTransactionNotification(
            context = context,
            details = details,
            visitCount = 3,
            merchantTotalSpent = 1350.0,
        )

        val notification = shadowNotificationManager.getNotification(transactionId)
        assertNotNull(notification)
        assertEquals(listOf("This is your 3rd visit here."), inboxLines(notification))
    }

    @Test
    fun `showRecurringTransactionDueNotification_buildsCorrectlyWithDeepLinkAndAction`() {
        // Arrange
        val potentialTxn =
            PotentialTransaction(
                456L,
                "RecurringSender",
                599.0,
                "expense",
                "Netflix",
                "Recurring payment for Netflix",
                date = System.currentTimeMillis(),
            )
        val gson = Gson()
        val encodedJson = java.net.URLEncoder.encode(gson.toJson(potentialTxn), "UTF-8")
        val rule = RecurringTransaction(1, "Amazon Prime", 1499.0, TransactionType.EXPENSE, "Yearly", System.currentTimeMillis(), 1, 1, null)
        NotificationHelper.showRecurringTransactionDueNotification(context, rule, 101)

        val expectedUri = "app://finlight.pm.io/confirm_pending_transaction/101/${rule.id}"

        // Assert
        val notification = shadowNotificationManager.getNotification(101)
        assertNotNull(notification)
        assertEquals("Recurring Payment Due", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("A recurring payment is due. Tap to confirm.", contentText(notification))
        assertEquals("A recurring payment is due. Tap to confirm.", bigText(notification))

        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())
        assertEquals("Confirm Payment", notification.actions[0].title)
        val actionPI = notification.actions[0].actionIntent
        val actionIntent = shadowOf(actionPI).savedIntent
        assertEquals(expectedUri, actionIntent.data.toString())
    }

    @Test
    fun `showTravelModeSmsNotification_buildsCorrectlyWithTwoActions`() {
        // Arrange: % and + in the SMS body and merchant must survive Navigation's single decode.
        val potentialTxn = percentAndPlusPotentialTransaction()
        val travelSettings = TravelModeSettings(true, "US Trip", TripType.INTERNATIONAL, 0L, Long.MAX_VALUE, "USD", 83.5f)
        val approveDest = buildFinlightTestNavGraph(context).second.findNode(APPROVE_ROUTE)!!

        // Act
        NotificationHelper.showTravelModeSmsNotification(context, potentialTxn, travelSettings)

        // Assert
        val notification = shadowNotificationManager.getNotification(potentialTxn.sourceSmsId.toInt())
        assertNotNull(notification)
        assertEquals("Transaction while traveling?", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(2, notification.actions.size)

        listOf(
            "It was in USD" to potentialTxn.copy(isForeignCurrency = true),
            "It was in ₹" to potentialTxn.copy(isForeignCurrency = false),
        ).forEach { (title, expectedTxn) ->
            val action = notification.actions.find { it.title == title }
            assertNotNull(action)
            val uri = shadowOf(action!!.actionIntent).savedIntent.data.toString()
            assertTrue(uri.startsWith(APPROVE_DEEP_LINK))
            val navArg = approveDest.matchDeepLinkArgs(uri)!!.getString(APPROVE_ARG)
            assertEquals(Gson().toJson(expectedTxn), navArg)
            assertEquals(expectedTxn, PotentialTransactionNavArg.decode(navArg))
        }
    }

    @Test
    fun `showRecurringPatternDetectedNotification_buildsCorrectly`() {
        // Arrange
        val rule =
            io.pm.finlight.RecurringTransaction(
                id = 1,
                description = "Netflix",
                amount = 199.0,
                transactionType = TransactionType.EXPENSE,
                recurrenceInterval = "MONTHLY",
                startDate = System.currentTimeMillis(),
                accountId = 1,
                categoryId = null,
            )
        val expectedUri = "app://finlight.pm.io/dashboard"

        // Act
        NotificationHelper.showRecurringPatternDetectedNotification(context, RecurringPattern(smsSignature = "hash", description = "Spotify", amount = 10.0, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = null, occurrences = 3, firstSeen = 0L, lastSeen = 0L))

        // Assert
        val notification = shadowNotificationManager.getNotification("hash".hashCode())
        assertNotNull(notification)
        assertEquals("New Recurring Pattern Detected", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("We noticed a payment you make regularly. Tap to review.", contentText(notification))

        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())
    }

    @Test
    fun `showWeeklySummaryNotification_buildsCorrectly`() {
        // Arrange
        val totalExpenses = 5000.0
        val percentageChange = 10 // +10%
        val topCategories =
            listOf(
                CategorySpending("Food", 2000.0, "red_light", "restaurant"),
                CategorySpending("Travel", 1500.0, "blue_light", "travel_explore"),
            )
        val expectedUri = "app://finlight.pm.io/report/WEEKLY"

        // Act
        NotificationHelper.showWeeklySummaryNotification(context, totalExpenses, percentageChange, topCategories)

        // Assert
        val notification = shadowNotificationManager.getNotification(3) // ID for Weekly Summary
        assertNotNull(notification)
        assertEquals("Spends up by 10% this week", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Your spending summary is ready. Tap to review.", contentText(notification))

        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())

        // Check inbox style lines for categories
        assertEquals(listOf("Top spends:", "• Food", "• Travel"), inboxLines(notification))
    }

    @Test
    fun `showMonthlySummaryNotification_buildsCorrectly`() {
        // Arrange
        val calendar = java.util.Calendar.getInstance()
        calendar.set(2023, java.util.Calendar.JANUARY, 1) // January
        val totalExpenses = 20000.0
        val percentageChange = -5 // -5%
        val topCategories = emptyList<CategorySpending>()
        val expectedUri = "app://finlight.pm.io/report/MONTHLY?showPreviousMonth=true"

        // Act
        NotificationHelper.showMonthlySummaryNotification(context, calendar, totalExpenses, percentageChange, topCategories)

        // Assert
        val notification = shadowNotificationManager.getNotification(4) // ID for Monthly Summary
        assertNotNull(notification)
        assertEquals("Spends down by 5% in January", notification.extras.getString(Notification.EXTRA_TITLE))

        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())

        // Should show "No expenses recorded" since topCategories is empty
        assertEquals(listOf("No expenses recorded for this period."), inboxLines(notification))
    }

    @Test
    fun `showAutoSaveConfirmationNotification_buildsCorrectly`() {
        // Arrange
        val transaction =
            Transaction(
                id = 101,
                description = "Uber Ride",
                amount = 150.0,
                transactionType = TransactionType.EXPENSE,
                date = System.currentTimeMillis(),
                accountId = 1,
                categoryId = 1,
                notes = null,
            )
        val expectedUri = "app://finlight.pm.io/transaction_detail/101"

        // Act
        NotificationHelper.showAutoSaveConfirmationNotification(context, transaction)

        // Assert
        val notification = shadowNotificationManager.getNotification(101)
        assertNotNull(notification)
        assertEquals("Transaction Auto-Saved", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Saved a new transaction. Tap to edit or categorize.", contentText(notification))

        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())

        assertEquals("finlight_transaction_group_101", notification.group)
        assertEquals("Edit", notification.actions[0].title)
    }

    @Test
    fun `showTransactionNotification_buildsCorrectly`() {
        // Arrange
        val transaction =
            Transaction(
                id = 202,
                description = "Salary",
                amount = 50000.0,
                transactionType = TransactionType.INCOME,
                date = System.currentTimeMillis(),
                accountId = 1,
                categoryId = 1,
                notes = null,
            )
        val expectedUri = "app://finlight.pm.io/transaction_detail/202"

        // Act
        NotificationHelper.showTransactionNotification(context, transaction)

        // Assert
        val notification = shadowNotificationManager.getNotification(202)
        assertNotNull(notification)
        assertEquals("New Transaction Found", notification.extras.getString(Notification.EXTRA_TITLE))

        assertEquals("Tap to review a new transaction.", contentText(notification))
        assertEquals("Income detected. Tap to review and categorize.", bigText(notification))

        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())
        assertEquals("Review & Categorize", notification.actions[0].title)
    }

    @Test
    fun `showAutoBackupNotification_whenPermissionDenied_doesNotPostNotification`() {
        // Arrange
        val shadowApplication = shadowOf(context)
        shadowApplication.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val backupTime = System.currentTimeMillis()

        // Act
        NotificationHelper.showAutoBackupNotification(context, backupTime)

        // Assert
        val postedNotification = shadowNotificationManager.getNotification(NotificationHelper.BACKUP_NOTIFICATION_ID)
        assertTrue("Notification should NOT have been posted", postedNotification == null)
    }

    @Test
    fun `showRichTransactionNotification_withDifferentVisitCounts`() {
        // Arrange
        val transactionId = 123
        val baseDetails =
            TransactionDetails(
                transaction = Transaction(id = transactionId, description = "Test Coffee", amount = 4.56, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null, originalDescription = "Test Coffee"),
                images = emptyList(),
                accountName = "Test Account",
                categoryName = "Food",
                categoryIconKey = "restaurant",
                categoryColorKey = "red_light",
                tagNames = null,
            )

        mapOf(
            0 to emptyList(),
            1 to listOf("This is your first visit here."),
            2 to listOf("This is your 2nd visit here."),
            5 to listOf("This is your 5th visit here."),
        ).forEach { (visitCount, expectedLines) ->
            NotificationHelper.showRichTransactionNotification(context, baseDetails, visitCount)
            assertEquals(expectedLines, inboxLines(shadowNotificationManager.getNotification(transactionId)))
        }
    }

    @Test
    fun `showRichTransactionNotification_withIncomeType`() {
        // Arrange
        val transactionId = 123
        val details =
            TransactionDetails(
                transaction =
                    Transaction(
                        id = transactionId,
                        description = "Salary",
                        amount = 50000.0,
                        transactionType = TransactionType.INCOME,
                        date = 0L,
                        accountId = 1,
                        categoryId = 1,
                        notes = null,
                    ),
                images = emptyList(),
                accountName = "Test Account",
                categoryName = "Salary",
                categoryIconKey = "account_balance",
                categoryColorKey = "green_light",
                tagNames = null,
            )

        // Act
        NotificationHelper.showRichTransactionNotification(context, details, 3)

        // Assert
        val notification = shadowNotificationManager.getNotification(transactionId)
        assertEquals("New transaction recorded", contentText(notification))
        // No visit count line for income even if visitCount > 0, and no monthly total outside privacy mode
        assertEquals(emptyList<String>(), inboxLines(notification))
    }

    @Test
    fun `showRichTransactionNotification_withMissingIconKey`() {
        // Arrange
        val transactionId = 123
        val details =
            TransactionDetails(
                transaction =
                    Transaction(
                        id = transactionId,
                        description = "Test Coffee",
                        amount = 4.56,
                        transactionType = TransactionType.EXPENSE,
                        date = 0L,
                        accountId = 1,
                        categoryId = 1,
                        notes = null,
                    ),
                images = emptyList(),
                accountName = "Test Account",
                categoryName = "Food",
                // Will trigger letter icon
                categoryIconKey = null,
                categoryColorKey = "red_light",
                tagNames = null,
            )

        // Act
        NotificationHelper.showRichTransactionNotification(context, details, 0)

        // Assert
        val notification = shadowNotificationManager.getNotification(transactionId)
        assertNotNull(notification.getLargeIcon()) // Should still have an icon (the generated bitmap)
    }

    @Test
    fun `showWeeklySummaryNotification_withEdgePercentageChanges`() {
        // No change (0%)
        NotificationHelper.showWeeklySummaryNotification(context, 1000.0, 0, emptyList())
        var notification = shadowNotificationManager.getNotification(3)
        assertEquals("Spends same as last week", notification.extras.getString(Notification.EXTRA_TITLE))

        // Null change
        NotificationHelper.showWeeklySummaryNotification(context, 1000.0, null, emptyList())
        notification = shadowNotificationManager.getNotification(3)
        assertEquals("Your Weekly Summary", notification.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test
    fun `showMonthlySummaryNotification_withEdgePercentageChanges`() {
        val calendar = java.util.Calendar.getInstance()
        calendar.set(2023, java.util.Calendar.MARCH, 1) // March

        // No change (0%)
        NotificationHelper.showMonthlySummaryNotification(context, calendar, 1000.0, 0, emptyList())
        var notification = shadowNotificationManager.getNotification(4)
        assertEquals("Spends same as last month", notification.extras.getString(Notification.EXTRA_TITLE))

        // Null change
        NotificationHelper.showMonthlySummaryNotification(context, calendar, 1000.0, null, emptyList())
        notification = shadowNotificationManager.getNotification(4)
        assertEquals("Your March Summary", notification.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test
    fun `showDailyReportNotification_withEmptyCategories`() {
        // Act
        NotificationHelper.showDailyReportNotification(context, "Today's Summary", 0.0, emptyList(), System.currentTimeMillis())

        // Assert
        val notification = shadowNotificationManager.getNotification(2)
        assertEquals("No expenses recorded for this period.", contentText(notification))
        assertEquals(listOf("No expenses recorded for this period."), inboxLines(notification))
    }

    @Test
    fun `showRichTransactionNotification_withVisitCount3`() {
        // Arrange
        val transactionId = 123
        val details =
            TransactionDetails(
                transaction = Transaction(id = transactionId, description = "Test Coffee", amount = 4.56, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null, originalDescription = "Test Coffee"),
                images = emptyList(),
                accountName = "Test Account",
                categoryName = "Food",
                categoryIconKey = "restaurant",
                categoryColorKey = "red_light",
                tagNames = null,
            )

        // Act
        NotificationHelper.showRichTransactionNotification(context, details, 3)

        // Assert
        val notification = shadowNotificationManager.getNotification(transactionId)
        assertEquals(listOf("This is your 3rd visit here."), inboxLines(notification))
    }

    @Test
    fun `showRichTransactionNotification_withLetterDefaultIconKey`() {
        // Arrange
        val transactionId = 321
        val details =
            TransactionDetails(
                transaction =
                    Transaction(
                        id = transactionId,
                        description = "Misc",
                        amount = 1.0,
                        transactionType = TransactionType.EXPENSE,
                        date = 0L,
                        accountId = 1,
                        categoryId = 1,
                        notes = null,
                    ),
                images = emptyList(),
                accountName = "Test Account",
                categoryName = "Other",
                categoryIconKey = "letter_default",
                categoryColorKey = "gray_light",
                tagNames = null,
            )

        // Act
        NotificationHelper.showRichTransactionNotification(context, details, 0)

        // Assert
        val notification = shadowNotificationManager.getNotification(transactionId)
        assertNotNull(notification.getLargeIcon())
    }

    @Test
    fun `showRichTransactionNotification_withCategoryIconKey`() {
        // Arrange
        val transactionId = 322
        val details =
            TransactionDetails(
                transaction =
                    Transaction(
                        id = transactionId,
                        description = "Misc",
                        amount = 1.0,
                        transactionType = TransactionType.EXPENSE,
                        date = 0L,
                        accountId = 1,
                        categoryId = 1,
                        notes = null,
                    ),
                images = emptyList(),
                accountName = "Test Account",
                categoryName = "Other",
                categoryIconKey = "category",
                categoryColorKey = "gray_light",
                tagNames = null,
            )

        // Act
        NotificationHelper.showRichTransactionNotification(context, details, 0)

        // Assert
        val notification = shadowNotificationManager.getNotification(transactionId)
        assertNotNull(notification.getLargeIcon())
    }

    @Test
    fun `showWeeklySummaryNotification_withNegativeChange`() {
        // Act
        NotificationHelper.showWeeklySummaryNotification(context, 1000.0, -15, emptyList())

        // Assert
        val notification = shadowNotificationManager.getNotification(3)
        assertEquals("Spends down by 15% this week", notification.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test
    fun `showMonthlySummaryNotification_withPositiveChange`() {
        // Arrange
        val calendar = java.util.Calendar.getInstance()
        calendar.set(2023, java.util.Calendar.APRIL, 1) // April

        // Act
        NotificationHelper.showMonthlySummaryNotification(context, calendar, 5000.0, 20, emptyList())

        // Assert
        val notification = shadowNotificationManager.getNotification(4)
        assertEquals("Spends up by 20% in April", notification.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test
    fun `getFallbackDrawableRes_coversVariousIcons`() {
        val iconsToTest =
            listOf(
                "fastfood", "shopping_cart", "local_gas_station", "travel_explore",
                "work", "school", "directions_car", "home", "shield", "star",
                "swap_horiz", "trending_up", "redo", "add_card", "two_wheeler",
                "credit_score", "pets", "account_balance", "more_horiz", "unknown_key",
            )

        iconsToTest.forEachIndexed { index, iconKey ->
            val transactionId = 1000 + index
            val details =
                TransactionDetails(
                    transaction =
                        Transaction(
                            id = transactionId,
                            description = "Icon Test",
                            amount = 1.0,
                            transactionType = TransactionType.EXPENSE,
                            date = 0L,
                            accountId = 1,
                            categoryId = 1,
                            notes = null,
                        ),
                    images = emptyList(),
                    accountName = "Test Account",
                    categoryName = "Test Category",
                    categoryIconKey = iconKey,
                    categoryColorKey = "blue_light",
                    tagNames = null,
                )

            NotificationHelper.showRichTransactionNotification(context, details, 0)
            val notification = shadowNotificationManager.getNotification(transactionId)
            assertNotNull("Icon should not be null for $iconKey", notification.getLargeIcon())
        }
    }

    @Test
    fun `showNotification_onOlderSdk_worksWithoutPermissionCheck`() {
        // Arrange
        val transaction =
            Transaction(
                id = 505,
                description = "Old SDK Test",
                amount = 10.0,
                transactionType = TransactionType.EXPENSE,
                date = System.currentTimeMillis(),
                accountId = 1,
                categoryId = 1,
                notes = null,
            )

        // Act
        NotificationHelper.showTransactionNotification(context, transaction)

        // Assert
        val notification = shadowNotificationManager.getNotification(505)
        assertNotNull(notification)
    }

    @Test
    fun `showTravelModeSmsNotification_whenPermissionDenied_doesNotPostNotification`() {
        // Arrange
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val potentialTxn =
            PotentialTransaction(789L, "TravelSender", 50.0, "expense", "Uber", "Uber ride", date = System.currentTimeMillis())
        val travelSettings = TravelModeSettings(true, "US Trip", TripType.INTERNATIONAL, 0L, Long.MAX_VALUE, "USD", 83.5f)

        // Act
        NotificationHelper.showTravelModeSmsNotification(context, potentialTxn, travelSettings)

        // Assert
        val notification = shadowNotificationManager.getNotification(potentialTxn.sourceSmsId.toInt())
        assertTrue("Notification should NOT have been posted", notification == null)
    }

    @Test
    fun `showRecurringPatternDetectedNotification_whenPermissionDenied_doesNotPost`() {
        // Arrange
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val rule =
            io.pm.finlight.RecurringTransaction(
                id = 8,
                description = "Test",
                amount = 1.0,
                transactionType = TransactionType.EXPENSE,
                recurrenceInterval = "DAILY",
                startDate = 0L,
                accountId = 1,
                categoryId = null,
            )

        // Act
        NotificationHelper.showRecurringPatternDetectedNotification(context, RecurringPattern(smsSignature = "hash", description = "Spotify", amount = 10.0, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = null, occurrences = 3, firstSeen = 0L, lastSeen = 0L))

        // Assert
        val notification = shadowNotificationManager.getNotification("hash".hashCode())
        assertTrue(notification == null)
    }

    @Test
    fun `showVariableBillAnomalyNotification_buildsCorrectly`() {
        // Arrange
        val rule = RecurringTransaction(id = 201, description = "Electricity Bill", amount = 1500.0, transactionType = TransactionType.EXPENSE, recurrenceInterval = "Monthly", startDate = 0L, accountId = 1, categoryId = 1)

        // Act
        NotificationHelper.showVariableBillAnomalyNotification(context, rule, 901, 2500.0, 1500.0)

        // Assert
        val notification = shadowNotificationManager.getNotification(201 + 5000)
        assertNotNull(notification)
        assertEquals("Anomaly in Variable Bill", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("A variable bill was higher than usual. Open Finlight to review.", contentText(notification))
        assertEquals(NotificationCompat.PRIORITY_HIGH, notification.priority)
        assertTransactionDetailContentIntent(notification, 901)

        // Act & Assert: below average
        NotificationHelper.showVariableBillAnomalyNotification(context, rule, 901, 500.0, 1500.0)
        assertEquals(
            "A variable bill was lower than usual. Open Finlight to review.",
            contentText(shadowNotificationManager.getNotification(201 + 5000)),
        )
    }

    @Test
    fun `showAutoApprovedPaymentNotification_buildsCorrectly`() {
        // Arrange
        val rule = RecurringTransaction(id = 202, description = "Internet", amount = 999.0, transactionType = TransactionType.EXPENSE, recurrenceInterval = "Monthly", startDate = 0L, accountId = 1, categoryId = 1)

        // Act
        NotificationHelper.showAutoApprovedPaymentNotification(context, rule, 902)

        // Assert
        val notificationId = "auto_${rule.id}".hashCode()
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertNotNull(notification)
        assertEquals("Recurring Payment Saved", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("A recurring payment was auto-approved. Open Finlight to view it.", contentText(notification))
        assertEquals(NotificationCompat.PRIORITY_LOW, notification.priority)
        assertTransactionDetailContentIntent(notification, 902)
    }

    @Test
    fun `showAutoApprovedPaymentNotification_usesPerTransactionRequestCodes`() {
        // Arrange
        val firstRule = RecurringTransaction(id = 203, description = "Rent", amount = 20000.0, transactionType = TransactionType.EXPENSE, recurrenceInterval = "Monthly", startDate = 0L, accountId = 1, categoryId = 1)
        val secondRule = firstRule.copy(id = 204, description = "Gym")

        // Act
        NotificationHelper.showAutoApprovedPaymentNotification(context, firstRule, 911)
        NotificationHelper.showAutoApprovedPaymentNotification(context, secondRule, 912)

        // Assert
        val first = shadowNotificationManager.getNotification("auto_${firstRule.id}".hashCode())
        val second = shadowNotificationManager.getNotification("auto_${secondRule.id}".hashCode())
        val firstPending = assertTransactionDetailContentIntent(first, 911)
        val secondPending = assertTransactionDetailContentIntent(second, 912)
        assertNotEquals(firstPending.requestCode, secondPending.requestCode)
        assertNotEquals(firstPending.savedIntent.data, secondPending.savedIntent.data)
    }

    /**
     * Asserts the notification opens the transaction detail screen of [transactionId] with the id as request code,
     * and returns the content PendingIntent's shadow for further checks.
     */
    private fun assertTransactionDetailContentIntent(
        notification: Notification?,
        transactionId: Int,
    ): ShadowPendingIntent {
        assertNotNull(notification)
        val contentPending = notification!!.contentIntent
        assertNotNull("Notification must have a contentIntent", contentPending)
        val shadowPending = shadowOf(contentPending)
        assertEquals("app://finlight.pm.io/transaction_detail/$transactionId", shadowPending.savedIntent.data.toString())
        assertEquals(transactionId, shadowPending.requestCode)
        return shadowPending
    }

    @Test
    fun `showSuspiciousAmountNotification_buildsCorrectly`() {
        // Arrange
        val transaction = Transaction(id = 305, description = "Unknown Merchant", amount = 50000.0, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null)
        val expectedUri = "app://finlight.pm.io/transaction_detail/305"

        // Act
        NotificationHelper.showSuspiciousAmountNotification(context, transaction)

        // Assert
        val notification = shadowNotificationManager.getNotification(305)
        assertNotNull(notification)
        assertEquals("⚠️ Suspicious Amount Detected", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("A transaction amount looks unusual. Tap to verify.", contentText(notification))
        assertEquals(
            "⚠️ A captured transaction amount looks unusual.\n\nPlease tap to verify — the transaction has been saved but marked for review.",
            bigText(notification),
        )

        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())

        assertEquals("Review Now", notification.actions[0].title)
    }

    @Test
    fun `showSuspiciousAmountNotification_whenPermissionDenied_doesNotPost`() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val transaction = Transaction(id = 306, description = "Test", amount = 100.0, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null)
        NotificationHelper.showSuspiciousAmountNotification(context, transaction)
        val notification = shadowNotificationManager.getNotification(306)
        assertTrue(notification == null)
    }

    @Test
    fun `showVariableBillAnomalyNotification_whenPermissionDenied_doesNotPost`() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val rule = RecurringTransaction(id = 205, description = "Test", amount = 100.0, transactionType = TransactionType.EXPENSE, recurrenceInterval = "Monthly", startDate = 0L, accountId = 1, categoryId = 1)
        NotificationHelper.showVariableBillAnomalyNotification(context, rule, 907, 150.0, 100.0)
        val notification = shadowNotificationManager.getNotification(205 + 5000)
        assertTrue(notification == null)
    }

    @Test
    fun `showAutoApprovedPaymentNotification_whenPermissionDenied_doesNotPost`() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val rule = RecurringTransaction(id = 206, description = "Test", amount = 100.0, transactionType = TransactionType.EXPENSE, recurrenceInterval = "Monthly", startDate = 0L, accountId = 1, categoryId = 1)
        NotificationHelper.showAutoApprovedPaymentNotification(context, rule, 908)
        val notificationId = "auto_${rule.id}".hashCode()
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertTrue(notification == null)
    }

    private fun assertGoalSurplusContent(expectedBigText: String): Notification {
        val notification = shadowNotificationManager.getNotification("surplus_nudge".hashCode())
        assertNotNull(notification)
        assertEquals("Budget Surplus! 🎉", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("You had a surplus last month. Tap to view.", contentText(notification))
        assertEquals(expectedBigText, bigText(notification))
        return notification
    }

    @Test
    fun `showGoalSurplusNotification_buildsCorrectly`() {
        // GoalWithAccountName: id, name, targetAmount, savedAmount, targetDate, accountId, accountName, notes, iconEmoji, priority
        val topGoal = io.pm.finlight.GoalWithAccountName(1, "Vacation", 1000.0, 500.0, null, 1, "Savings", null, "🌴", 0)
        NotificationHelper.showGoalSurplusNotification(context, topGoal)

        val notification = assertGoalSurplusContent("You had a surplus last month! Want to put some of it towards 'Vacation'?")
        assertNotNull(notification.contentIntent)
    }

    @Test
    fun `showGoalSurplusNotification_buildsCorrectly_noActiveGoals`() {
        NotificationHelper.showGoalSurplusNotification(context, null)

        assertGoalSurplusContent("You had a surplus last month! Great job staying under budget.")
    }

    // --- Goal Milestone Notification Tests ---

    @Test
    fun `showGoalMilestoneNotification_goalReached_postsCorrectNotification`() {
        // Act
        NotificationHelper.showGoalMilestoneNotification(context, "Vacation Fund", 100)

        // Assert
        val notificationId = "milestone_Vacation Fund".hashCode()
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertNotNull(notification)
        assertEquals("Goal Reached! 🥳", notification.extras.getString(Notification.EXTRA_TITLE))
        val text = notification.extras.getString(Notification.EXTRA_TEXT)
        assertTrue(text?.contains("Congratulations") == true)
        assertTrue(text?.contains("Vacation Fund") == true)
    }

    @Test
    fun `showGoalMilestoneNotification_milestoneBelow100_postsCorrectNotification`() {
        // Act
        NotificationHelper.showGoalMilestoneNotification(context, "New Car", 50)

        // Assert
        val notificationId = "milestone_New Car".hashCode()
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertNotNull(notification)
        assertEquals("Milestone Reached! 🚀", notification.extras.getString(Notification.EXTRA_TITLE))
        val text = notification.extras.getString(Notification.EXTRA_TEXT)
        assertTrue(text?.contains("50%") == true)
        assertTrue(text?.contains("New Car") == true)
    }

    @Test
    fun `showGoalMilestoneNotification_whenPermissionDenied_doesNotPost`() {
        // Arrange
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Act
        NotificationHelper.showGoalMilestoneNotification(context, "Emergency Fund", 75)

        // Assert
        val notificationId = "milestone_Emergency Fund".hashCode()
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertTrue(notification == null)
    }

    // --- Auto-Save Confirmation Notification Tests ---

    @Test
    fun `showAutoSaveConfirmationNotification_postsCorrectNotification`() {
        // Arrange
        val txn =
            Transaction(
                id = 42,
                description = "Swiggy",
                amount = 250.0,
                transactionType = TransactionType.EXPENSE,
                date = 0L,
                accountId = 1,
                categoryId = null,
                notes = null,
            )

        // Act
        NotificationHelper.showAutoSaveConfirmationNotification(context, txn)

        // Assert
        val notification = shadowNotificationManager.getNotification(42)
        assertNotNull(notification)
        assertEquals("Transaction Auto-Saved", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Saved a new transaction. Tap to edit or categorize.", contentText(notification))
    }

    @Test
    fun `showAutoSaveConfirmationNotification_whenPermissionDenied_doesNotPost`() {
        // Arrange
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val txn =
            Transaction(
                id = 43,
                description = "Test",
                amount = 100.0,
                transactionType = TransactionType.EXPENSE,
                date = 0L,
                accountId = 1,
                categoryId = null,
                notes = null,
            )

        // Act
        NotificationHelper.showAutoSaveConfirmationNotification(context, txn)

        // Assert
        assertTrue(shadowNotificationManager.getNotification(43) == null)
    }

    // --- Show Transaction Notification Tests ---

    @Test
    fun `showTransactionNotification_postsCorrectNotification`() {
        // Arrange
        val txn =
            Transaction(
                id = 55,
                description = "Amazon",
                amount = 999.0,
                transactionType = TransactionType.EXPENSE,
                date = 0L,
                accountId = 1,
                categoryId = null,
                notes = null,
            )

        // Act
        NotificationHelper.showTransactionNotification(context, txn)

        // Assert
        val notification = shadowNotificationManager.getNotification(55)
        assertNotNull(notification)
        assertEquals("New Transaction Found", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Tap to review a new transaction.", contentText(notification))
        assertEquals("Expense detected. Tap to review and categorize.", bigText(notification))
    }

    @Test
    fun `showTransactionNotification_whenPermissionDenied_doesNotPost`() {
        // Arrange
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val txn =
            Transaction(
                id = 56,
                description = "Zomato",
                amount = 300.0,
                transactionType = TransactionType.EXPENSE,
                date = 0L,
                accountId = 1,
                categoryId = null,
                notes = null,
            )

        // Act
        NotificationHelper.showTransactionNotification(context, txn)

        // Assert
        assertTrue(shadowNotificationManager.getNotification(56) == null)
    }

    // --- NEW: Smart Transaction Merge Notification Tests ---
    private fun postMergeNotification(
        childId: Int = 10,
        parentId: Int = 9,
        isPrivacyMode: Boolean = false,
    ): Notification {
        val childTxn =
            Transaction(
                id = childId,
                description = "Amazon",
                amount = 50.0,
                transactionType = TransactionType.EXPENSE,
                date = 0L,
                accountId = 1,
                categoryId = 1,
                notes = null,
            )
        val parentTxn =
            Transaction(
                id = parentId,
                description = "Amazon",
                amount = 100.0,
                transactionType = TransactionType.EXPENSE,
                date = 0L,
                accountId = 1,
                categoryId = 1,
                notes = null,
            )

        NotificationHelper.showMergeTransactionNotification(context, childTxn, parentTxn, isPrivacyMode)

        val notification = shadowNotificationManager.getNotification(childId + 10000)
        assertNotNull("Expected merge notification for childId=$childId", notification)
        return notification!!
    }

    @Test
    fun `showMergeTransactionNotification_bodyTapTriggersMergeBroadcast`() {
        listOf(false, true).forEach { privacy ->
            val n = postMergeNotification(isPrivacyMode = privacy)
            assertNotNull("Content intent should be set", n.contentIntent)
            val pi = shadowOf(n.contentIntent)
            assertTrue(pi.isBroadcastIntent)
            assertEquals("ACTION_MERGE", pi.savedIntent.action)
            assertEquals("io.pm.finlight.receiver.MergeActionReceiver", pi.savedIntent.component?.className)
            assertEquals(9, pi.savedIntent.getIntExtra("parentTxnId", -1))
            assertEquals(10, pi.savedIntent.getIntExtra("childTxnId", -1))
            assertNull(pi.savedIntent.data)
            assertEquals(n.actions[0].actionIntent, n.contentIntent)
        }
    }

    @Test
    fun `showMergeTransactionNotification_isHiddenFromLockScreen`() {
        listOf(false, true).forEach { privacy ->
            val n = postMergeNotification(isPrivacyMode = privacy)
            assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
            assertNull(n.publicVersion)
        }
    }

    @Test
    fun `showMergeTransactionNotification_buildsCorrectly`() {
        listOf(false, true).forEach { privacy ->
            val notification = postMergeNotification(isPrivacyMode = privacy)
            assertEquals("Merge Transactions?", notification.extras.getString(Notification.EXTRA_TITLE))

            assertEquals(2, notification.actions.size)
            assertEquals("Merge", notification.actions[0].title)
            assertEquals("Dismiss", notification.actions[1].title)

            val mergeShadow = shadowOf(notification.actions[0].actionIntent)
            assertTrue(mergeShadow.isBroadcastIntent)
            assertEquals("ACTION_MERGE", mergeShadow.savedIntent.action)
            assertEquals(100, mergeShadow.requestCode)

            val dismissShadow = shadowOf(notification.actions[1].actionIntent)
            assertTrue(dismissShadow.isBroadcastIntent)
            assertEquals("ACTION_DISMISS", dismissShadow.savedIntent.action)
            assertEquals(101, dismissShadow.requestCode)
        }
    }

    @Test
    fun `showMergeTransactionNotification_masksTotalWhenPrivacyModeEnabled`() {
        val notification = postMergeNotification(isPrivacyMode = true)
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        val bigText = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()

        assertEquals("Merge Transactions?", title)
        assertEquals("Another charge at Amazon. Merge for a total of ₹ ****?", text)
        assertEquals(text, bigText)
        listOf(title, text, bigText).forEach { shown ->
            assertFalse("No amount digits expected in \"$shown\"", shown.any(Char::isDigit))
        }
    }

    @Test
    fun `showMergeTransactionNotification_showsTotalWhenPrivacyModeDisabled`() {
        val notification = postMergeNotification(isPrivacyMode = false)
        val expected = "Another charge at Amazon. Merge for a total of ₹150.00?"

        assertEquals(expected, notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(expected, notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
    }

    private fun assertMergeRefusedReplacesPrompt(
        childId: Int,
        postRefusal: (Int) -> Unit,
        expectedText: String,
    ) {
        postMergeNotification(childId = childId)

        postRefusal(childId)

        val notification = shadowNotificationManager.getNotification(childId + 10000)
        assertNotNull(notification)
        assertEquals(1, shadowNotificationManager.allNotifications.size)
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        assertEquals("Can't merge", title)
        assertEquals(expectedText, contentText(notification))
        assertEquals(expectedText, bigText(notification))
        assertTrue("Refusal notice has no actions", notification.actions.isNullOrEmpty())
        assertNull(notification.contentIntent)
        assertEquals(Notification.VISIBILITY_SECRET, notification.visibility)
        assertEquals(MainApplication.TRANSACTION_CHANNEL_ID, notification.channelId)
        listOf(title, expectedText).forEach { shown ->
            assertFalse("No digits or currency expected in \"$shown\"", shown.any { it.isDigit() || it == '₹' })
        }
    }

    private fun assertMergeRefusedSkippedWithoutPermission(
        childId: Int,
        postRefusal: (Int) -> Unit,
    ) {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        postRefusal(childId)

        assertNull(shadowNotificationManager.getNotification(childId + 10000))
    }

    @Test
    fun `showReimbursedMergeRefusedNotification_replacesMergePrompt`() {
        assertMergeRefusedReplacesPrompt(
            childId = 10,
            postRefusal = { NotificationHelper.showReimbursedMergeRefusedNotification(context, it) },
            expectedText = "This transaction has linked reimbursements. Unlink them first, then merge it from the app.",
        )
    }

    @Test
    fun `showReimbursedMergeRefusedNotification_skipsWhenNotificationsNotAllowed`() {
        assertMergeRefusedSkippedWithoutPermission(11) {
            NotificationHelper.showReimbursedMergeRefusedNotification(context, it)
        }
    }

    @Test
    fun `showLinkedReimbursementMergeRefusedNotification_replacesMergePrompt`() {
        assertMergeRefusedReplacesPrompt(
            childId = 12,
            postRefusal = { NotificationHelper.showLinkedReimbursementMergeRefusedNotification(context, it) },
            expectedText = "This transaction is linked as a reimbursement. Unlink it first, then merge it from the app.",
        )
    }

    @Test
    fun `showLinkedReimbursementMergeRefusedNotification_skipsWhenNotificationsNotAllowed`() {
        assertMergeRefusedSkippedWithoutPermission(13) {
            NotificationHelper.showLinkedReimbursementMergeRefusedNotification(context, it)
        }
    }

    @Test
    fun `showLinkedReimbursementParentMergeRefusedNotification_replacesMergePrompt`() {
        assertMergeRefusedReplacesPrompt(
            childId = 14,
            postRefusal = { NotificationHelper.showLinkedReimbursementParentMergeRefusedNotification(context, it) },
            expectedText = "The earlier transaction is linked as a reimbursement. Unlink it first, then merge them from the app.",
        )
    }

    @Test
    fun `showLinkedReimbursementParentMergeRefusedNotification_skipsWhenNotificationsNotAllowed`() {
        assertMergeRefusedSkippedWithoutPermission(15) {
            NotificationHelper.showLinkedReimbursementParentMergeRefusedNotification(context, it)
        }
    }

    @Test
    fun `showSplitOrPendingMergeRefusedNotification_replacesMergePrompt`() {
        assertMergeRefusedReplacesPrompt(
            childId = 16,
            postRefusal = { NotificationHelper.showSplitOrPendingMergeRefusedNotification(context, it) },
            expectedText = "One of these transactions is split, pending or skipped, so they can't be merged.",
        )
    }

    @Test
    fun `showSplitOrPendingMergeRefusedNotification_skipsWhenNotificationsNotAllowed`() {
        assertMergeRefusedSkippedWithoutPermission(
            childId = 17,
            postRefusal = { NotificationHelper.showSplitOrPendingMergeRefusedNotification(context, it) },
        )
    }

    @Test
    fun `showTransactionNotification_buildsAndPostsCorrectlyForExpenseAndIncome`() {
        val expenseTxn = Transaction(id = 501, description = "Mystery Merchant", amount = 120.0, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null)
        NotificationHelper.showTransactionNotification(context, expenseTxn)

        val expenseNotification = shadowNotificationManager.getNotification(501)
        assertNotNull(expenseNotification)
        assertEquals("New Transaction Found", expenseNotification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Expense detected. Tap to review and categorize.", bigText(expenseNotification))

        val incomeTxn = Transaction(id = 502, description = "Mystery Payer", amount = 2500.0, transactionType = TransactionType.INCOME, date = 0L, accountId = 1, categoryId = 1, notes = null)
        NotificationHelper.showTransactionNotification(context, incomeTxn)

        val incomeNotification = shadowNotificationManager.getNotification(502)
        assertNotNull(incomeNotification)
        assertEquals("New Transaction Found", incomeNotification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Income detected. Tap to review and categorize.", bigText(incomeNotification))
    }

    @Test
    fun `showRichTransactionNotification_withTransferType`() {
        val details =
            TransactionDetails(
                Transaction(id = 601, description = "Transfer to Wallet", amount = 500.0, transactionType = TransactionType.TRANSFER, date = 0L, accountId = 1, categoryId = 1, notes = null),
                emptyList(),
                "Bank",
                "Transfer",
                "icon",
                "color",
                null,
            )
        NotificationHelper.showRichTransactionNotification(context, details, 1)

        val notification = shadowNotificationManager.getNotification(601)
        assertNotNull(notification)
        assertEquals(listOf("This is your first visit here."), inboxLines(notification))
    }

    @Test
    fun `canPostNotifications returns true when POST_NOTIFICATIONS is granted on API 33+`() {
        val shadowApplication = shadowOf(context)
        shadowApplication.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        assertTrue(NotificationHelper.canPostNotifications(context))
        assertTrue(canPostNotifications(context))
    }

    @Test
    fun `canPostNotifications returns false when POST_NOTIFICATIONS is denied on API 33+`() {
        val shadowApplication = shadowOf(context)
        shadowApplication.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        assertFalse(NotificationHelper.canPostNotifications(context))
        assertFalse(canPostNotifications(context))
    }

    private fun assertLockScreenRedacted(
        notificationId: Int,
        sensitiveTerms: List<String> = emptyList(),
    ) {
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertNotNull("Expected notification $notificationId to be posted", notification)
        assertEquals(
            "Notification $notificationId must use VISIBILITY_PRIVATE",
            Notification.VISIBILITY_PRIVATE,
            notification.visibility,
        )
        val publicVersion = notification.publicVersion
        assertNotNull("Notification $notificationId must define a publicVersion", publicVersion)
        val publicTitle = publicVersion.extras.getString(Notification.EXTRA_TITLE)
        val publicText = publicVersion.extras.getString(Notification.EXTRA_TEXT)
        assertEquals("Finlight", publicTitle)
        assertTrue(
            "Public text '$publicText' should be generic",
            publicText == "New financial update" || publicText == "New transaction recorded",
        )
        sensitiveTerms.forEach { term ->
            assertFalse("Public text should not contain '$term'", publicText?.contains(term) == true)
        }
    }

    private val secretTransaction =
        Transaction(
            id = 701,
            description = SECRET_MERCHANT,
            amount = SECRET_AMOUNT,
            transactionType = TransactionType.EXPENSE,
            date = 0L,
            accountId = 1,
            categoryId = 1,
            notes = null,
        )

    private val secretRule =
        RecurringTransaction(
            id = 702,
            description = SECRET_MERCHANT,
            amount = SECRET_AMOUNT,
            transactionType = TransactionType.EXPENSE,
            recurrenceInterval = "Monthly",
            startDate = 0L,
            accountId = 1,
            categoryId = 1,
        )

    /**
     * One entry per public `show*` function of [NotificationHelper]. Every amount parameter is [SECRET_AMOUNT] and
     * every merchant name is [SECRET_MERCHANT], so a leak of any of them is found by the same search terms.
     */
    private fun notificationPosters(): Map<String, () -> Unit> {
        val details =
            TransactionDetails(
                transaction = secretTransaction,
                images = emptyList(),
                accountName = "SecretBank",
                categoryName = "Food",
                categoryIconKey = "restaurant",
                categoryColorKey = "red_light",
                tagNames = null,
            )
        val potentialTxn =
            PotentialTransaction(
                sourceSmsId = 703L,
                smsSender = "BankSender",
                amount = SECRET_AMOUNT,
                transactionType = "expense",
                merchantName = SECRET_MERCHANT,
                originalMessage = SECRET_MERCHANT,
                date = 0L,
            )
        val pattern =
            RecurringPattern(
                smsSignature = "secret_sig",
                description = SECRET_MERCHANT,
                amount = SECRET_AMOUNT,
                transactionType = TransactionType.EXPENSE,
                accountId = 1,
                categoryId = null,
                occurrences = 3,
                firstSeen = 0L,
                lastSeen = 0L,
            )
        val travelSettings = TravelModeSettings(true, "Trip", TripType.INTERNATIONAL, 0L, Long.MAX_VALUE, "USD", 83.0f)
        val categories = listOf(CategorySpending("Food", SECRET_AMOUNT, "red_light", "restaurant"))
        val goal = io.pm.finlight.GoalWithAccountName(1, "SecretGoal", SECRET_AMOUNT, SECRET_AMOUNT, null, 1, "Savings", null, "🎯", 0)

        return mapOf(
            "showAutoBackupNotification" to { NotificationHelper.showAutoBackupNotification(context, 1_700_000_000_000L) },
            "showTravelModeSmsNotification" to {
                NotificationHelper.showTravelModeSmsNotification(context, potentialTxn, travelSettings)
            },
            "showRichTransactionNotification" to {
                NotificationHelper.showRichTransactionNotification(
                    context = context,
                    details = details,
                    visitCount = 2,
                    merchantTotalSpent = SECRET_AMOUNT,
                    isPrivacyMode = false,
                )
            },
            "showRecurringPatternDetectedNotification" to {
                NotificationHelper.showRecurringPatternDetectedNotification(context, pattern)
            },
            "showRecurringTransactionDueNotification" to {
                NotificationHelper.showRecurringTransactionDueNotification(context, secretRule, 704)
            },
            "showVariableBillAnomalyNotification" to {
                NotificationHelper.showVariableBillAnomalyNotification(context, secretRule, 705, SECRET_AMOUNT, SECRET_AMOUNT)
            },
            "showAutoApprovedPaymentNotification" to {
                NotificationHelper.showAutoApprovedPaymentNotification(context, secretRule, 706)
            },
            "showMergeTransactionNotification" to {
                NotificationHelper.showMergeTransactionNotification(context, secretTransaction, secretTransaction.copy(id = 700), isPrivacyMode = false)
            },
            "showReimbursedMergeRefusedNotification" to {
                NotificationHelper.showReimbursedMergeRefusedNotification(context, secretTransaction.id)
            },
            "showLinkedReimbursementMergeRefusedNotification" to {
                NotificationHelper.showLinkedReimbursementMergeRefusedNotification(context, secretTransaction.id)
            },
            "showLinkedReimbursementParentMergeRefusedNotification" to {
                NotificationHelper.showLinkedReimbursementParentMergeRefusedNotification(context, secretTransaction.id)
            },
            "showSplitOrPendingMergeRefusedNotification" to {
                NotificationHelper.showSplitOrPendingMergeRefusedNotification(context, secretTransaction.id)
            },
            "showDailyReportNotification" to {
                NotificationHelper.showDailyReportNotification(context, "Daily Report", SECRET_AMOUNT, categories, 0L)
            },
            "showWeeklySummaryNotification" to {
                NotificationHelper.showWeeklySummaryNotification(context, SECRET_AMOUNT, 10, categories)
            },
            "showMonthlySummaryNotification" to {
                NotificationHelper.showMonthlySummaryNotification(context, java.util.Calendar.getInstance(), SECRET_AMOUNT, -5, categories)
            },
            "showAutoSaveConfirmationNotification" to {
                NotificationHelper.showAutoSaveConfirmationNotification(context, secretTransaction)
            },
            "showTransactionNotification" to { NotificationHelper.showTransactionNotification(context, secretTransaction) },
            "showSuspiciousAmountNotification" to {
                NotificationHelper.showSuspiciousAmountNotification(context, secretTransaction)
            },
            "showGoalSurplusNotification" to { NotificationHelper.showGoalSurplusNotification(context, goal) },
            "showGoalMilestoneNotification" to { NotificationHelper.showGoalMilestoneNotification(context, "SecretGoal", 50) },
        )
    }

    private fun postSingleNotification(post: () -> Unit): Notification {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancelAll()
        post()
        return shadowNotificationManager.allNotifications.single()
    }

    /** Every text the system can render for the private version: all text extras (including inbox lines) and action titles. */
    @Suppress("DEPRECATION")
    private fun renderedTexts(notification: Notification): List<String> {
        val extraTexts =
            notification.extras.keySet().flatMap { key ->
                when (val value = notification.extras.get(key)) {
                    is CharSequence -> listOf(value.toString())
                    is Array<*> -> value.filterIsInstance<CharSequence>().map { it.toString() }
                    else -> emptyList()
                }
            }
        return extraTexts + notification.actions.orEmpty().map { it.title.toString() }
    }

    @Test
    fun `no financial notification exposes amounts or merchant names on a default secure lock screen`() {
        val posters = notificationPosters()
        val publicBuilders =
            NotificationHelper::class.java.declaredMethods
                .filter { java.lang.reflect.Modifier.isPublic(it.modifiers) }
                .map { it.name }
                .filter { it.startsWith("show") && !it.contains('$') }
                .toSet()
        assertEquals("Every public show* function needs an entry in notificationPosters()", publicBuilders, posters.keys)

        val leaks =
            posters.mapValues { (_, post) ->
                val notification = postSingleNotification(post)
                if (notification.visibility == Notification.VISIBILITY_SECRET) {
                    emptyList()
                } else {
                    renderedTexts(notification).filter { text -> SECRET_TERMS.any { it in text } }
                }
            }.filterValues { it.isNotEmpty() }

        assertTrue(
            "${leaks.size} builders leak:\n" + leaks.entries.joinToString("\n") { "${it.key}: ${it.value}" },
            leaks.isEmpty(),
        )
    }

    @Test
    fun `all financial notifications enforce VISIBILITY_PRIVATE and redacted publicVersion`() {
        val expectedIds =
            mapOf(
                "showAutoBackupNotification" to NotificationHelper.BACKUP_NOTIFICATION_ID,
                "showTravelModeSmsNotification" to 703,
                "showRichTransactionNotification" to secretTransaction.id,
                "showRecurringPatternDetectedNotification" to "secret_sig".hashCode(),
                "showRecurringTransactionDueNotification" to 704,
                "showVariableBillAnomalyNotification" to secretRule.id + 5000,
                "showAutoApprovedPaymentNotification" to "auto_${secretRule.id}".hashCode(),
                "showDailyReportNotification" to 2,
                "showWeeklySummaryNotification" to 3,
                "showMonthlySummaryNotification" to 4,
                "showAutoSaveConfirmationNotification" to secretTransaction.id,
                "showTransactionNotification" to secretTransaction.id,
                "showSuspiciousAmountNotification" to secretTransaction.id,
                "showGoalSurplusNotification" to "surplus_nudge".hashCode(),
                "showGoalMilestoneNotification" to "milestone_SecretGoal".hashCode(),
            )
        // The merge prompt and its refusal notices are VISIBILITY_SECRET and have their own tests.
        val privatePosters =
            notificationPosters() -
                "showMergeTransactionNotification" -
                "showReimbursedMergeRefusedNotification" -
                "showLinkedReimbursementMergeRefusedNotification" -
                "showLinkedReimbursementParentMergeRefusedNotification" -
                "showSplitOrPendingMergeRefusedNotification"
        assertEquals(expectedIds.keys, privatePosters.keys)

        privatePosters.forEach { (name, post) ->
            postSingleNotification(post)
            assertLockScreenRedacted(expectedIds.getValue(name), SECRET_TERMS + listOf("SecretBank", "SecretGoal", "USD", "50%"))
        }
    }

    @Test
    fun `showRichTransactionNotification_masksAmountsAndMerchantWhenPrivacyModeEnabled`() {
        val expenseDetails =
            TransactionDetails(
                transaction =
                    Transaction(
                        id = 801,
                        description = "PrivateMerchant",
                        amount = 1450.0,
                        transactionType = TransactionType.EXPENSE,
                        date = 0L,
                        accountId = 1,
                        categoryId = 1,
                        notes = null,
                    ),
                images = emptyList(),
                accountName = "HDFC",
                categoryName = "Dining",
                categoryIconKey = "restaurant",
                categoryColorKey = "red_light",
                tagNames = null,
            )

        NotificationHelper.showRichTransactionNotification(
            context = context,
            details = expenseDetails,
            visitCount = 2,
            merchantTotalSpent = 2900.0,
            isPrivacyMode = true,
        )

        val expenseNotification = shadowNotificationManager.getNotification(801)
        assertNotNull(expenseNotification)
        val contentText = expenseNotification.extras.getString(Notification.EXTRA_TEXT)
        assertNotNull(contentText)
        assertTrue(contentText!!.contains("₹ ****"))
        assertFalse(contentText.contains("1,450"))
        assertFalse(contentText.contains("PrivateMerchant"))

        val inboxLines = expenseNotification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertNotNull(inboxLines)
        assertEquals(3, inboxLines!!.size)
        assertEquals("₹ **** spent this month", inboxLines[0].toString())
        assertEquals("This is your 2nd visit here.", inboxLines[1].toString())
        assertEquals("Total spent here: ₹ ****", inboxLines[2].toString())

        NotificationHelper.showRichTransactionNotification(
            context = context,
            details = expenseDetails,
            visitCount = 2,
            merchantTotalSpent = 0.0,
            isPrivacyMode = true,
        )
        assertEquals(
            "No merchant total line without a merchant total",
            listOf("₹ **** spent this month", "This is your 2nd visit here."),
            inboxLines(shadowNotificationManager.getNotification(801)),
        )

        val incomeDetails =
            expenseDetails.copy(
                transaction =
                    expenseDetails.transaction.copy(
                        id = 802,
                        description = "Employer",
                        amount = 75000.0,
                        transactionType = TransactionType.INCOME,
                    ),
            )
        NotificationHelper.showRichTransactionNotification(
            context = context,
            details = incomeDetails,
            visitCount = 1,
            merchantTotalSpent = 0.0,
            isPrivacyMode = true,
        )
        val incomeNotification = shadowNotificationManager.getNotification(802)
        val incomeLines = incomeNotification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertEquals("₹ **** income this month", incomeLines!![0].toString())
    }

    private companion object {
        const val SECRET_MERCHANT = "SecretMerchant"
        const val SECRET_AMOUNT = 4321.0
        val SECRET_TERMS = listOf(SECRET_MERCHANT, "4321", "4,321")
    }
}
