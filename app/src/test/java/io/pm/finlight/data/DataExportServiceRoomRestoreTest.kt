package io.pm.finlight.data

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.Account
import io.pm.finlight.Category
import io.pm.finlight.Goal
import io.pm.finlight.RecurringTransaction
import io.pm.finlight.SplitTransaction
import io.pm.finlight.Tag
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionImage
import io.pm.finlight.TransactionTagCrossRef
import io.pm.finlight.TripType
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.data.db.entity.AccountAlias
import io.pm.finlight.data.db.entity.GoalContribution
import io.pm.finlight.data.db.entity.GoalTransactionLink
import io.pm.finlight.data.db.entity.MergeRecord
import io.pm.finlight.data.db.entity.Trip
import io.pm.finlight.data.model.AppDataBackup
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.util.DatabaseTestRule
import io.pm.finlight.utils.DefaultDispatcherProvider
import io.pm.finlight.utils.DispatcherProvider
import io.pm.finlight.utils.clearPendingRestore
import io.pm.finlight.utils.stubFirstLaunchState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.GZIPOutputStream

/**
 * Issue #520: runs the real export -> clear -> restore path of [DataExportService] against an in-memory Room
 * database with foreign keys enforced. DataExportServiceTest mocks every DAO and withTransaction, so it cannot
 * notice a child table being inserted before its parent in insertBackupEntities; this test can, because every
 * FK child table is seeded and SQLite rejects the orphan insert, which rolls the whole restore back.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class DataExportServiceRoomRestoreTest {
    @get:Rule
    val dbRule = DatabaseTestRule()

    private lateinit var context: Application
    private lateinit var db: AppDatabase
    private lateinit var savedDispatcherProvider: DispatcherProvider
    private lateinit var attachment: File

    private val account = Account(id = 1, name = "Wallet", type = "Wallet")
    private val category = Category(id = 1, name = "Food", iconKey = "food", colorKey = "red")
    private val tag = Tag(id = 1, name = "Holiday")
    private val goal = Goal(id = 1, name = "Bike", targetAmount = 500.0, targetDate = 2_000L, accountId = 1)
    private val contribution = GoalContribution(id = 1, goalId = 1, amount = 50.0, date = 1_500L, description = "First")
    private val rule =
        RecurringTransaction(
            id = 1,
            description = "Rent",
            amount = 900.0,
            recurrenceInterval = "Monthly",
            startDate = 1_000L,
            accountId = 1,
            categoryId = 1,
        )
    private val transaction =
        Transaction(id = 1, description = "Lunch", categoryId = 1, amount = 12.0, date = 1_200L, accountId = 1, notes = "Team")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = dbRule.db
        // Leave the test instance installed afterwards (see DataExportServiceRoomTest.tearDown); the rule closes it.
        AppDatabase.setTestInstance(db)
        savedDispatcherProvider = ServiceLocator.provideDispatcherProvider()
        ServiceLocator.setDispatcherProvider(DefaultDispatcherProvider())
        stubFirstLaunchState(complete = true)
        attachment = File(File(context.filesDir, "attachments").apply { mkdirs() }, "receipt-520.jpg")
        attachment.writeBytes(byteArrayOf(1, 2, 3))
    }

    @After
    fun tearDown() {
        clearPendingRestore(context)
        attachment.delete()
        ServiceLocator.setDispatcherProvider(savedDispatcherProvider)
    }

    @Test
    fun `export then restore on real Room brings back every row of every FK-linked table`() =
        runBlocking {
            val image = seedFkGraph()
            val before = backupTables()
            assertEquals("every FK-linked table must be seeded", SEEDED_TABLE_COUNT, before.count { it.isNotEmpty() })

            assertTrue("snapshot", withTimeout(TIMEOUT_MS) { DataExportService.createBackupSnapshot(context) })
            db.accountDao().insertAll(listOf(Account(id = 2, name = "Stray", type = "Bank")))
            db.transactionWriteDao().insertAll(listOf(transaction.copy(id = 2, accountId = 2)))
            assertTrue("restore", withTimeout(TIMEOUT_MS) { DataExportService.restoreFromBackupSnapshot(context) })

            assertEquals(before, backupTables())
            assertEquals(listOf(account), db.accountDao().getAllAccountsSnapshot())
            assertEquals(listOf(category), db.categoryDao().getAllCategoriesSnapshot())
            assertEquals(listOf(goal), db.goalDao().getAll())
            assertEquals(listOf(contribution), db.goalContributionDao().getAll())
            assertEquals(listOf(rule), db.recurringTransactionDao().getAllRulesList())
            assertEquals(listOf(transaction), db.transactionQueryDao().getAllTransactionsSimple().first())
            assertEquals(listOf(image), db.transactionQueryDao().getAllImages())
        }

    @Test
    fun `restore rolls back and keeps existing rows when a child row references a missing parent`() =
        runBlocking {
            seedFkGraph()
            val backup = DataExportService.buildBackupData(context)
            val before = backup.entityTables()
            writeSnapshot(backup.copy(goalContributions = listOf(contribution.copy(goalId = MISSING_GOAL_ID))))

            assertFalse(withTimeout(TIMEOUT_MS) { DataExportService.restoreFromBackupSnapshot(context) })

            assertEquals(before, backupTables())
            // Parse and unexpected-exception failures delete the snapshot; only a failed data import keeps it,
            // so the surviving file proves the FK check inside the transaction rejected the restore.
            assertTrue(DataExportService.getSnapshotFile(context).exists())
        }

    @Test
    fun `restore of a hand-written snapshot with consistent parents succeeds and consumes the file`() =
        runBlocking {
            seedFkGraph()
            val backup = DataExportService.buildBackupData(context)
            writeSnapshot(backup)
            db.transactionWriteDao().deleteAll()

            assertTrue(withTimeout(TIMEOUT_MS) { DataExportService.restoreFromBackupSnapshot(context) })

            assertEquals(backup.entityTables(), backupTables())
            assertFalse(DataExportService.getSnapshotFile(context).exists())
        }

    /** Seeds one row in every table insertBackupEntities writes that has, or is the parent of, a foreign key. */
    private suspend fun seedFkGraph(): TransactionImage {
        val image = TransactionImage(id = 1, transactionId = 1, imageUri = attachment.absolutePath)
        db.accountDao().insertAll(listOf(account))
        db.categoryDao().insertAll(listOf(category))
        db.tagDao().insertAll(listOf(tag))
        db.accountAliasDao().insertAll(listOf(AccountAlias(aliasName = "Purse", destinationAccountId = 1)))
        db.recurringTransactionDao().insertAll(listOf(rule))
        db.goalDao().insertAll(listOf(goal))
        db.goalContributionDao().insertAll(listOf(contribution))
        db.tripDao().insertAll(
            listOf(
                Trip(
                    id = 1,
                    name = "Goa",
                    startDate = 1_000L,
                    endDate = 3_000L,
                    tagId = 1,
                    tripType = TripType.DOMESTIC,
                    currencyCode = null,
                    conversionRate = null,
                ),
            ),
        )
        db.transactionWriteDao().insertAll(listOf(transaction))
        db.splitTransactionDao().insertAll(
            listOf(SplitTransaction(id = 1, parentTransactionId = 1, amount = 6.0, categoryId = 1, notes = "Half")),
        )
        db.transactionWriteDao().addTagsToTransaction(listOf(TransactionTagCrossRef(transactionId = 1, tagId = 1)))
        db.transactionWriteDao().insertAllImages(listOf(image))
        db.goalTransactionLinkDao().insertAll(listOf(GoalTransactionLink(goalId = 1, transactionId = 1, linkedAt = 1_300L)))
        db.mergeRecordDao().insertAll(
            listOf(
                MergeRecord(
                    id = 1,
                    parentTxnId = 1,
                    mergedAt = 1_400L,
                    originalParentAmount = 12.0,
                    originalParentDate = 1_200L,
                    originalParentNotes = null,
                    childDescription = "Lunch SMS",
                    childAmount = 12.0,
                    childDate = 1_210L,
                    childAccountId = 1,
                    childCategoryId = 1,
                ),
            ),
        )
        return image
    }

    private suspend fun backupTables(): List<List<Any>> = withTimeout(TIMEOUT_MS) { DataExportService.buildBackupData(context) }.entityTables()

    /** Writes [backup] as backup_snapshot.gz in the same gzip + JSON form createBackupSnapshot produces. */
    private fun writeSnapshot(backup: AppDataBackup) {
        GZIPOutputStream(DataExportService.getSnapshotFile(context).outputStream()).use { gzip ->
            gzip.write(Json.encodeToString(AppDataBackup.serializer(), backup).toByteArray())
        }
    }

    /**
     * Every backed-up entity table, compared as lists: the preferences in the backup come from the shared DataStore,
     * which other test classes in the same sandbox may leave populated.
     */
    private fun AppDataBackup.entityTables(): List<List<Any>> =
        listOf(
            accounts,
            categories,
            tags,
            budgets,
            merchantMappings,
            accountAliases,
            recurringTransactions,
            goals,
            goalContributions,
            trips,
            transactions,
            splitTransactions,
            transactionTagCrossRefs,
            transactionImages.sortedBy { it.id },
            goalTransactionLinks,
            mergeRecords,
            customSmsRules,
            merchantRenameRules,
            merchantCategoryMappings,
            ignoreRules,
            smsParseTemplates,
            recurringPatterns,
            deletedSmsHashes,
        )

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val MISSING_GOAL_ID = 999

        /** accounts, categories, tags and the 11 FK child tables seedFkGraph fills. */
        const val SEEDED_TABLE_COUNT = 14
    }
}
