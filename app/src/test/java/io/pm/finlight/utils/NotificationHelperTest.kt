// =================================================================================
// FILE: ./app/src/test/java/io/pm/finlight/utils/NotificationHelperTest.kt
//
// REASON: FIX (Test) - Updated the `showAutoBackupNotification` test to pass
// a mock timestamp to the function, aligning it with the new method signature
// and resolving the build error.
// =================================================================================
package io.pm.finlight.utils

import android.Manifest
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
        NotificationHelper.showRichTransactionNotification(context, details, 789.0, 3)

        // Assert
        val notification = shadowNotificationManager.getNotification(transactionId)
        assertNotNull(notification)
        assertEquals("Finlight · Test Account", notification.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT)?.contains("4.56 at Test Coffee") ?: false)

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
        val inboxLines = notification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertNotNull(inboxLines)
        assertEquals(2, inboxLines!!.size)
        assertTrue(inboxLines[0].toString().contains("₹789.00 spent this month"))
        assertTrue(inboxLines[1].toString().contains("This is your 3rd visit here."))
    }

    @Test
    fun `showRichTransactionNotification_withMerchantTotalSpent`() {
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
            monthlyTotal = 12450.0,
            visitCount = 3,
            merchantTotalSpent = 1350.0,
        )

        val notification = shadowNotificationManager.getNotification(transactionId)
        assertNotNull(notification)
        val inboxLines = notification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertNotNull(inboxLines)
        assertEquals(3, inboxLines!!.size)
        assertTrue(inboxLines[0].toString().contains("spent this month"))
        assertTrue(inboxLines[1].toString().contains("This is your 3rd visit here."))
        assertTrue(inboxLines[2].toString().contains("Total spent here:"))
        assertTrue(inboxLines[2].toString().contains("1,350"))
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
        // Arrange
        val potentialTxn =
            PotentialTransaction(789L, "TravelSender", 50.0, "expense", "Uber", "Uber ride", date = System.currentTimeMillis())
        val travelSettings = TravelModeSettings(true, "US Trip", TripType.INTERNATIONAL, 0L, Long.MAX_VALUE, "USD", 83.5f)

        // Act
        NotificationHelper.showTravelModeSmsNotification(context, potentialTxn, travelSettings)

        // Assert
        val notification = shadowNotificationManager.getNotification(potentialTxn.sourceSmsId.toInt())
        assertNotNull(notification)
        assertEquals("Transaction while traveling?", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(2, notification.actions.size)

        // Action 1: Foreign Currency
        val foreignAction = notification.actions.find { it.title == "It was in USD" }
        assertNotNull(foreignAction)
        val foreignPI = foreignAction!!.actionIntent
        val foreignIntent = shadowOf(foreignPI).savedIntent
        val foreignUri = foreignIntent.data.toString()
        assertTrue(foreignUri.startsWith("app://finlight.pm.io/approve_transaction_screen?potentialTxnJson="))
        val foreignJson = URLDecoder.decode(foreignUri.substringAfter("potentialTxnJson="), "UTF-8")
        val foreignTxn = Gson().fromJson(foreignJson, PotentialTransaction::class.java)
        assertEquals(true, foreignTxn.isForeignCurrency)

        // Action 2: Home Currency
        val homeAction = notification.actions.find { it.title == "It was in ₹" }
        assertNotNull(homeAction)
        val homePI = homeAction!!.actionIntent
        val homeIntent = shadowOf(homePI).savedIntent
        val homeUri = homeIntent.data.toString()
        assertTrue(homeUri.startsWith("app://finlight.pm.io/approve_transaction_screen?potentialTxnJson="))
        val homeJson = URLDecoder.decode(homeUri.substringAfter("potentialTxnJson="), "UTF-8")
        val homeTxn = Gson().fromJson(homeJson, PotentialTransaction::class.java)
        assertEquals(false, homeTxn.isForeignCurrency)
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
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT)?.contains("You spent ₹5,000.00 in total.") == true)

        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())

        // Check inbox style lines for categories
        val inboxLines = notification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertNotNull(inboxLines)
        assertTrue(inboxLines!!.any { it.toString().contains("• Food: ₹2,000.00") })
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

        val inboxLines = notification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertNotNull(inboxLines)
        // Should show "No expenses recorded" since topCategories is empty
        assertTrue(inboxLines!!.any { it.toString().contains("No expenses recorded for this period.") })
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
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT)?.contains("Saved Uber Ride (₹150.00)") == true)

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

        val bigText = notification.extras.getString(NotificationCompat.EXTRA_BIG_TEXT)
        assertTrue(bigText?.contains("Income of ₹50000.00 from Salary detected") == true)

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

        // Test visitCount = 1
        NotificationHelper.showRichTransactionNotification(context, baseDetails, 789.0, 1)
        var inboxLines =
            shadowNotificationManager.getNotification(
                transactionId,
            ).extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertTrue(inboxLines!![1].toString().contains("This is your first visit here."))

        // Test visitCount = 2
        NotificationHelper.showRichTransactionNotification(context, baseDetails, 789.0, 2)
        inboxLines = shadowNotificationManager.getNotification(transactionId).extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertTrue(inboxLines!![1].toString().contains("This is your 2nd visit here."))

        // Test visitCount = 5
        NotificationHelper.showRichTransactionNotification(context, baseDetails, 789.0, 5)
        inboxLines = shadowNotificationManager.getNotification(transactionId).extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertTrue(inboxLines!![1].toString().contains("This is your 5th visit here."))

        // Test visitCount = 0 (Should only have 1 line in inbox style)
        NotificationHelper.showRichTransactionNotification(context, baseDetails, 789.0, 0)
        inboxLines = shadowNotificationManager.getNotification(transactionId).extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertEquals(1, inboxLines!!.size)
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
        NotificationHelper.showRichTransactionNotification(context, details, 50000.0, 3)

        // Assert
        val notification = shadowNotificationManager.getNotification(transactionId)
        val inboxLines = notification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertTrue(inboxLines!![0].toString().contains("income this month"))
        assertEquals(1, inboxLines.size) // No visit count line for income even if visitCount > 0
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
        NotificationHelper.showRichTransactionNotification(context, details, 789.0, 0)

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
        val inboxLines = notification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertTrue(inboxLines!!.any { it.toString().contains("No expenses recorded for this period.") })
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
        NotificationHelper.showRichTransactionNotification(context, details, 789.0, 3)

        // Assert
        val notification = shadowNotificationManager.getNotification(transactionId)
        val inboxLines = notification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertTrue(inboxLines!![1].toString().contains("This is your 3rd visit here."))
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
        NotificationHelper.showRichTransactionNotification(context, details, 1.0, 0)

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
        NotificationHelper.showRichTransactionNotification(context, details, 1.0, 0)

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

            NotificationHelper.showRichTransactionNotification(context, details, 1.0, 0)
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
        NotificationHelper.showVariableBillAnomalyNotification(context, rule, 2500.0, 1500.0)

        // Assert
        val notification = shadowNotificationManager.getNotification(201 + 5000)
        assertNotNull(notification)
        assertEquals("Anomaly in Variable Bill", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Electricity Bill charged ₹2500.0 (usually ₹1500.0).", notification.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(NotificationCompat.PRIORITY_HIGH, notification.priority)
    }

    @Test
    fun `showAutoApprovedPaymentNotification_buildsCorrectly`() {
        // Arrange
        val rule = RecurringTransaction(id = 202, description = "Internet", amount = 999.0, transactionType = TransactionType.EXPENSE, recurrenceInterval = "Monthly", startDate = 0L, accountId = 1, categoryId = 1)

        // Act
        NotificationHelper.showAutoApprovedPaymentNotification(context, rule)

        // Assert
        val notificationId = "auto_${rule.id}".hashCode()
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertNotNull(notification)
        assertEquals("Recurring Payment Saved", notification.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT)?.contains("Auto-approved: Internet") == true)
        assertEquals(NotificationCompat.PRIORITY_LOW, notification.priority)
    }

    @Test
    fun `showSuspiciousAmountNotification_buildsCorrectly`() {
        // Arrange
        val transaction = Transaction(id = 305, description = "Unknown Merchant", amount = 50000.0, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null)
        val expectedUri = "app://finlight.pm.io/transaction_detail/305"
        val reason = "Amount is unusually high"

        // Act
        NotificationHelper.showSuspiciousAmountNotification(context, transaction, reason)

        // Assert
        val notification = shadowNotificationManager.getNotification(305)
        assertNotNull(notification)
        assertEquals("⚠️ Suspicious Amount Detected", notification.extras.getString(Notification.EXTRA_TITLE))
        val text = notification.extras.getString(Notification.EXTRA_TEXT).orEmpty()
        val bigText = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        assertTrue("Expected unmasked amount in text: $text", text.contains("50,000"))
        assertTrue("Expected unmasked amount in bigText: $bigText", bigText.contains("50,000"))
        assertTrue("Expected original reason in bigText: $bigText", bigText.contains(reason))

        val contentPI = notification.contentIntent
        val contentIntent = shadowOf(contentPI).savedIntent
        assertEquals(expectedUri, contentIntent.data.toString())

        assertEquals("Review Now", notification.actions[0].title)
    }

    @Test
    fun `showSuspiciousAmountNotification_whenPermissionDenied_doesNotPost`() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val transaction = Transaction(id = 306, description = "Test", amount = 100.0, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null)
        NotificationHelper.showSuspiciousAmountNotification(context, transaction, "reason")
        val notification = shadowNotificationManager.getNotification(306)
        assertTrue(notification == null)
    }

    @Test
    fun `showVariableBillAnomalyNotification_whenPermissionDenied_doesNotPost`() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val rule = RecurringTransaction(id = 205, description = "Test", amount = 100.0, transactionType = TransactionType.EXPENSE, recurrenceInterval = "Monthly", startDate = 0L, accountId = 1, categoryId = 1)
        NotificationHelper.showVariableBillAnomalyNotification(context, rule, 150.0, 100.0)
        val notification = shadowNotificationManager.getNotification(205 + 5000)
        assertTrue(notification == null)
    }

    @Test
    fun `showAutoApprovedPaymentNotification_whenPermissionDenied_doesNotPost`() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val rule = RecurringTransaction(id = 206, description = "Test", amount = 100.0, transactionType = TransactionType.EXPENSE, recurrenceInterval = "Monthly", startDate = 0L, accountId = 1, categoryId = 1)
        NotificationHelper.showAutoApprovedPaymentNotification(context, rule)
        val notificationId = "auto_${rule.id}".hashCode()
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertTrue(notification == null)
    }

    @Test
    fun `showGoalSurplusNotification_buildsCorrectly`() {
        // GoalWithAccountName: id, name, targetAmount, savedAmount, targetDate, accountId, accountName, notes, iconEmoji, priority
        val topGoal = io.pm.finlight.GoalWithAccountName(1, "Vacation", 1000.0, 500.0, null, 1, "Savings", null, "🌴", 0)
        NotificationHelper.showGoalSurplusNotification(context, 200.0, topGoal)

        val notificationId = "surplus_nudge".hashCode()
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertNotNull(notification)
        assertEquals("Budget Surplus! 🎉", notification.extras.getString(Notification.EXTRA_TITLE))
        // Check text and big text contain unmasked amount and goal name
        val text = notification.extras.getString(Notification.EXTRA_TEXT).orEmpty()
        val bigText = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        assertTrue("Expected unmasked amount in text: $text", text.contains("200"))
        assertTrue("Expected unmasked amount in bigText: $bigText", bigText.contains("200"))
        assertTrue(bigText.contains("Vacation"))

        val contentPI = notification.contentIntent
        assertNotNull(contentPI)
    }

    @Test
    fun `showGoalSurplusNotification_buildsCorrectly_noActiveGoals`() {
        NotificationHelper.showGoalSurplusNotification(context, 300.0, null)

        val notificationId = "surplus_nudge".hashCode()
        val notification = shadowNotificationManager.getNotification(notificationId)
        assertNotNull(notification)
        assertEquals("Budget Surplus! 🎉", notification.extras.getString(Notification.EXTRA_TITLE))
        // When no goal, big text should mention "staying under budget" and include unmasked amount
        val text = notification.extras.getString(Notification.EXTRA_TEXT).orEmpty()
        val bigText = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        assertTrue("Expected unmasked amount in text: $text", text.contains("300"))
        assertTrue("Expected unmasked amount in bigText: $bigText", bigText.contains("300"))
        assertTrue(bigText.contains("staying under budget"))
    }

    private fun assertNotificationAmountsMasked(
        notification: Notification,
        forbiddenSubstrings: List<String>,
        checkBigText: Boolean,
    ) {
        val title = notification.extras.getString(Notification.EXTRA_TITLE).orEmpty()
        val text = notification.extras.getString(Notification.EXTRA_TEXT).orEmpty()
        val bigText = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()

        assertTrue("Expected masked currency in text: $text", text.contains("₹ ****"))
        if (checkBigText) {
            assertTrue("Expected masked currency in bigText: $bigText", bigText.contains("₹ ****"))
        }

        val fields = if (checkBigText) listOf(title, text, bigText) else listOf(title, text)
        forbiddenSubstrings.forEach { forbidden ->
            fields.forEach { field ->
                assertFalse("Must not leak '$forbidden' in '$field'", field.contains(forbidden))
            }
        }
    }

    @Test
    fun `showVariableBillAnomalyNotification_masksAmountsWhenPrivacyModeEnabled`() {
        val rule = RecurringTransaction(id = 211, description = "Electricity Bill", amount = 1500.0, transactionType = TransactionType.EXPENSE, recurrenceInterval = "Monthly", startDate = 0L, accountId = 1, categoryId = 1)

        NotificationHelper.showVariableBillAnomalyNotification(context, rule, 2500.0, 1500.0, isPrivacyMode = true)

        val notification = shadowNotificationManager.getNotification(211 + 5000)
        assertNotNull(notification)
        assertNotificationAmountsMasked(
            notification = notification,
            forbiddenSubstrings = listOf("2500", "1500", "2,500", "1,500"),
            checkBigText = false,
        )
        assertEquals("Electricity Bill charged ₹ **** (usually ₹ ****).", notification.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `showSuspiciousAmountNotification_masksAmountWhenPrivacyModeEnabled`() {
        val transaction = Transaction(id = 315, description = "Unknown Merchant", amount = 125000.0, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null)
        val parserReason = "Amount (₹125000.00) exceeds the auto-save threshold of ₹100000."

        NotificationHelper.showSuspiciousAmountNotification(context, transaction, parserReason, isPrivacyMode = true)

        val notification = shadowNotificationManager.getNotification(315)
        assertNotNull(notification)
        assertNotificationAmountsMasked(
            notification = notification,
            forbiddenSubstrings = listOf("125000", "1,25,000", "100000"),
            checkBigText = true,
        )
        val bigText = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        assertTrue("Expected generic review reason in bigText: $bigText", bigText.contains("Amount flagged for review."))
    }

    @Test
    fun `showGoalSurplusNotification_masksAmountWhenPrivacyModeEnabled_withAndWithoutGoal`() {
        val topGoal = io.pm.finlight.GoalWithAccountName(1, "Vacation", 1000.0, 500.0, null, 1, "Savings", null, "🌴", 0)
        val notificationId = "surplus_nudge".hashCode()

        NotificationHelper.showGoalSurplusNotification(context, 4321.0, topGoal, isPrivacyMode = true)
        val withGoal = shadowNotificationManager.getNotification(notificationId)
        assertNotNull(withGoal)
        assertNotificationAmountsMasked(
            notification = withGoal,
            forbiddenSubstrings = listOf("4,321", "4321"),
            checkBigText = true,
        )

        NotificationHelper.showGoalSurplusNotification(context, 4321.0, null, isPrivacyMode = true)
        val withoutGoal = shadowNotificationManager.getNotification(notificationId)
        assertNotNull(withoutGoal)
        assertNotificationAmountsMasked(
            notification = withoutGoal,
            forbiddenSubstrings = listOf("4,321", "4321"),
            checkBigText = true,
        )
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
        val text = notification.extras.getString(Notification.EXTRA_TEXT)
        assertTrue(text?.contains("Swiggy") == true)
        assertTrue(text?.contains("250.00") == true)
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
        val bigText = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        assertTrue(bigText?.contains("Amazon") == true)
        assertTrue(bigText?.contains("999.00") == true)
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

        NotificationHelper.showMergeTransactionNotification(context, childTxn, parentTxn)

        val notification = shadowNotificationManager.getNotification(childId + 10000)
        assertNotNull("Expected merge notification for childId=$childId", notification)
        return notification!!
    }

    @Test
    fun `showMergeTransactionNotification_bodyTapTriggersMergeBroadcast`() {
        val n = postMergeNotification()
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

    @Test
    fun `showMergeTransactionNotification_isHiddenFromLockScreen`() {
        val n = postMergeNotification()
        assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
        assertNull(n.publicVersion)
    }

    @Test
    fun `showMergeTransactionNotification_buildsCorrectly`() {
        val notification = postMergeNotification()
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

    @Test
    fun `showTransactionNotification_buildsAndPostsCorrectlyForExpenseAndIncome`() {
        val expenseTxn = Transaction(id = 501, description = "Mystery Merchant", amount = 120.0, transactionType = TransactionType.EXPENSE, date = 0L, accountId = 1, categoryId = 1, notes = null)
        NotificationHelper.showTransactionNotification(context, expenseTxn)

        val expenseNotification = shadowNotificationManager.getNotification(501)
        assertNotNull(expenseNotification)
        assertEquals("New Transaction Found", expenseNotification.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(expenseNotification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().contains("Expense of ₹120.00 from Mystery Merchant detected"))

        val incomeTxn = Transaction(id = 502, description = "Mystery Payer", amount = 2500.0, transactionType = TransactionType.INCOME, date = 0L, accountId = 1, categoryId = 1, notes = null)
        NotificationHelper.showTransactionNotification(context, incomeTxn)

        val incomeNotification = shadowNotificationManager.getNotification(502)
        assertNotNull(incomeNotification)
        assertEquals("New Transaction Found", incomeNotification.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(incomeNotification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().contains("Income of ₹2500.00 from Mystery Payer detected"))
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
        NotificationHelper.showRichTransactionNotification(context, details, 1500.0, 1)

        val notification = shadowNotificationManager.getNotification(601)
        assertNotNull(notification)
        val lines = notification.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        assertNotNull(lines)
        assertTrue(lines!!.any { it.contains("spent this month") })
        assertTrue(lines.any { it.contains("first visit here") })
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

    @Test
    fun `all financial notifications enforce VISIBILITY_PRIVATE and redacted publicVersion`() {
        val txn =
            Transaction(
                id = 701,
                description = "SecretMerchant",
                amount = 4321.0,
                transactionType = TransactionType.EXPENSE,
                date = 0L,
                accountId = 1,
                categoryId = 1,
                notes = null,
            )
        val details =
            TransactionDetails(
                transaction = txn,
                images = emptyList(),
                accountName = "SecretBank",
                categoryName = "Food",
                categoryIconKey = "restaurant",
                categoryColorKey = "red_light",
                tagNames = null,
            )
        val rule =
            RecurringTransaction(
                id = 702,
                description = "SecretSubscription",
                amount = 899.0,
                transactionType = TransactionType.EXPENSE,
                recurrenceInterval = "Monthly",
                startDate = 0L,
                accountId = 1,
                categoryId = 1,
            )
        val potentialTxn =
            PotentialTransaction(
                sourceSmsId = 703L,
                smsSender = "BankSender",
                amount = 150.0,
                transactionType = "expense",
                merchantName = "SecretCafe",
                originalMessage = "SecretCafe",
                date = 0L,
            )
        val pattern =
            RecurringPattern(
                smsSignature = "secret_sig",
                description = "SecretGym",
                amount = 2000.0,
                transactionType = TransactionType.EXPENSE,
                accountId = 1,
                categoryId = null,
                occurrences = 3,
                firstSeen = 0L,
                lastSeen = 0L,
            )
        val calendar = java.util.Calendar.getInstance()
        val goal = io.pm.finlight.GoalWithAccountName(1, "SecretGoal", 5000.0, 1000.0, null, 1, "Savings", null, "🎯", 0)

        NotificationHelper.showAutoBackupNotification(context, 1_700_000_000_000L)
        assertLockScreenRedacted(NotificationHelper.BACKUP_NOTIFICATION_ID)

        NotificationHelper.showTravelModeSmsNotification(
            context,
            potentialTxn,
            TravelModeSettings(true, "Trip", TripType.INTERNATIONAL, 0L, Long.MAX_VALUE, "USD", 83.0f),
        )
        assertLockScreenRedacted(703, listOf("USD", "SecretCafe"))

        NotificationHelper.showRichTransactionNotification(context, details, 9876.0, 2, 4321.0)
        assertLockScreenRedacted(701, listOf("SecretMerchant", "4,321", "SecretBank"))

        NotificationHelper.showRecurringPatternDetectedNotification(context, pattern)
        assertLockScreenRedacted("secret_sig".hashCode(), listOf("SecretGym"))

        NotificationHelper.showRecurringTransactionDueNotification(context, rule, 704)
        assertLockScreenRedacted(704, listOf("SecretSubscription", "899"))

        NotificationHelper.showVariableBillAnomalyNotification(context, rule, 1999.0, 899.0)
        assertLockScreenRedacted(rule.id + 5000, listOf("SecretSubscription", "1999"))

        NotificationHelper.showAutoApprovedPaymentNotification(context, rule)
        assertLockScreenRedacted("auto_${rule.id}".hashCode(), listOf("SecretSubscription", "899"))

        NotificationHelper.showDailyReportNotification(context, "Daily Report", 555.0, emptyList(), 0L)
        assertLockScreenRedacted(2, listOf("555"))

        NotificationHelper.showWeeklySummaryNotification(context, 777.0, 10, emptyList())
        assertLockScreenRedacted(3, listOf("777"))

        NotificationHelper.showMonthlySummaryNotification(context, calendar, 888.0, -5, emptyList())
        assertLockScreenRedacted(4, listOf("888"))

        NotificationHelper.showAutoSaveConfirmationNotification(context, txn)
        assertLockScreenRedacted(701, listOf("SecretMerchant", "4321"))

        NotificationHelper.showTransactionNotification(context, txn)
        assertLockScreenRedacted(701, listOf("SecretMerchant", "4321"))

        NotificationHelper.showSuspiciousAmountNotification(context, txn, "Too high")
        assertLockScreenRedacted(701, listOf("SecretMerchant", "4,321"))

        NotificationHelper.showGoalSurplusNotification(context, 1234.0, goal)
        assertLockScreenRedacted("surplus_nudge".hashCode(), listOf("1,234", "SecretGoal"))

        NotificationHelper.showGoalMilestoneNotification(context, "SecretGoal", 50)
        assertLockScreenRedacted("milestone_SecretGoal".hashCode(), listOf("SecretGoal", "50%"))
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
            monthlyTotal = 9500.0,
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
            monthlyTotal = 75000.0,
            visitCount = 1,
            merchantTotalSpent = 0.0,
            isPrivacyMode = true,
        )
        val incomeNotification = shadowNotificationManager.getNotification(802)
        val incomeLines = incomeNotification.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)
        assertEquals("₹ **** income this month", incomeLines!![0].toString())
    }
}
