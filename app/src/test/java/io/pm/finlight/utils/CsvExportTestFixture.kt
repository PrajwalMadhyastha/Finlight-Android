package io.pm.finlight.utils

import android.content.Context
import io.mockk.coEvery
import io.pm.finlight.SplitTransactionDao
import io.pm.finlight.SplitTransactionDetails
import io.pm.finlight.Tag
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.data.DataExportService
import io.pm.finlight.data.db.dao.TransactionQueryDao
import kotlinx.coroutines.flow.flowOf

/** Canonical 11-column header emitted by [DataExportService.exportToCsvString]. */
val FINLIGHT_CSV_HEADER: List<String> =
    listOf("Id", "ParentId", "Date", "Description", "Amount", "Type", "Category", "Account", "Notes", "IsExcluded", "Tags")

/** Builds a [TransactionDetails] for CSV export tests (moved from DataExportServiceTest). */
fun csvDetails(
    id: Int,
    description: String,
    account: String? = "Savings",
    category: String? = "Food",
    notes: String? = null,
    isSplit: Boolean = false,
) = TransactionDetails(
    transaction =
        Transaction(
            id = id,
            description = description,
            amount = 150.0,
            date = 1672531200000L,
            accountId = 1,
            categoryId = 1,
            notes = notes,
            isSplit = isSplit,
            transactionType = TransactionType.EXPENSE,
            isExcluded = false,
        ),
    images = emptyList(),
    accountName = account,
    categoryName = category,
    categoryIconKey = null,
    categoryColorKey = null,
    tagNames = null,
)

/**
 * Stubs the mocked DAOs with [rows], their [tags] and [splits] (keyed by transaction id), then returns the real
 * [DataExportService.exportToCsvString] output. `AppDatabase.getInstance` must already return a db exposing these DAOs,
 * and callers must call `ServiceLocator.reset()` and `unmockkAll()` in `@After` so mocked state does not leak.
 */
suspend fun exportCsvString(
    context: Context,
    transactionQueryDao: TransactionQueryDao,
    splitTransactionDao: SplitTransactionDao,
    vararg rows: TransactionDetails,
    tags: Map<Int, List<String>> = emptyMap(),
    splits: Map<Int, List<SplitTransactionDetails>> = emptyMap(),
): String {
    coEvery { transactionQueryDao.getAllTransactions() } returns flowOf(rows.toList())
    rows.forEach { row ->
        val id = row.transaction.id
        coEvery { transactionQueryDao.getTagsForTransactionSimple(id) } returns
            tags[id].orEmpty().mapIndexed { index, name -> Tag(id = index + 1, name = name) }
        coEvery { splitTransactionDao.getSplitsForParentSimple(id) } returns splits[id].orEmpty()
    }
    return DataExportService.exportToCsvString(context)!!
}
