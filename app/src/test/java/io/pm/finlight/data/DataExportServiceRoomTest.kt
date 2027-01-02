package io.pm.finlight.data

import android.app.Application
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.Account
import io.pm.finlight.Category
import io.pm.finlight.Tag
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionRepository
import io.pm.finlight.TransactionTagCrossRef
import io.pm.finlight.data.db.AppDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Issue #519 F1: [DataExportService.buildBackupData] reads every table inside one Room transaction.
 * This guard runs against a real in-memory database (DataExportServiceTest mocks AppDatabase and
 * withTransaction), on wall-clock time, so a deadlock between the transaction and the DAO flow reads
 * would fail the timeout instead of hanging silently.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class DataExportServiceRoomTest {
    private lateinit var context: Application
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db =
            Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        AppDatabase.setTestInstance(db)
    }

    @After
    fun tearDown() {
        // Like the other Room-backed tests, leave the test instance installed: some later test classes
        // resolve AppDatabase through ServiceLocator and must not fall back to the Keystore-backed build.
        db.close()
    }

    @Test
    fun `buildBackupData on real Room completes inside its transaction and exports parent and child rows consistently`() =
        runBlocking {
            db.accountDao().insert(Account(id = 1, name = "Wallet", type = "Wallet"))
            db.categoryDao().insert(Category(id = 1, name = "Food", iconKey = "food", colorKey = "red"))
            val tag = Tag(id = db.tagDao().insert(Tag(name = "Work")).toInt(), name = "Work")
            val repository =
                TransactionRepository(
                    transactionWriteDao = db.transactionWriteDao(),
                    transactionQueryDao = db.transactionQueryDao(),
                    transactionAnalyticsDao = db.transactionAnalyticsDao(),
                    transactionReimbursementDao = db.transactionReimbursementDao(),
                    db = db,
                )
            val transactionId =
                repository.insertTransactionWithTagsAndImages(
                    Transaction(description = "Lunch", amount = 12.0, date = 1L, accountId = 1, categoryId = 1, notes = null),
                    setOf(tag),
                    listOf("attachments/receipt.jpg"),
                ).toInt()

            val backup = withTimeout(10_000) { DataExportService.buildBackupData(context) }

            assertEquals(listOf(transactionId), backup.transactions.map { it.id })
            assertEquals(listOf(TransactionTagCrossRef(transactionId = transactionId, tagId = tag.id)), backup.transactionTagCrossRefs)
            assertEquals(listOf(tag.id), backup.tags.map { it.id })
            assertEquals(listOf(transactionId), backup.transactionImages.map { it.transactionId })
            assertEquals(listOf("attachments/receipt.jpg"), backup.transactionImages.map { it.imageUri })
        }
}
