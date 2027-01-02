// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/RecurringTransactionDao.kt
// REASON: FIX - The `insert` function now returns a `Long` representing the
// row ID of the newly inserted rule. This is required by the
// RecurringPatternWorker to get the ID for the notification deep link and
// resolves the `Unresolved reference 'toInt'` compilation error.
// =================================================================================
package io.pm.finlight

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RecurringTransactionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(recurringTransaction: RecurringTransaction): Long // --- FIX: Added Long return type

    @Update
    suspend fun update(recurringTransaction: RecurringTransaction)

    @Delete
    suspend fun delete(recurringTransaction: RecurringTransaction)

    @Query("SELECT * FROM recurring_transactions ORDER BY startDate DESC")
    fun getAllRulesFlow(): Flow<List<RecurringTransaction>>

    @Query("SELECT * FROM recurring_transactions")
    suspend fun getAllRulesList(): List<RecurringTransaction>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rules: List<RecurringTransaction>)

    @Query("DELETE FROM recurring_transactions")
    suspend fun deleteAll()

    @Query("SELECT * FROM recurring_transactions WHERE id = :id")
    fun getById(id: Int): Flow<RecurringTransaction?>

    @Query("UPDATE recurring_transactions SET lastRunDate = :lastRunDate WHERE id = :id")
    suspend fun updateLastRunDate(
        id: Int,
        lastRunDate: Long,
    )

    // --- NEW: Look up a rule by its linked SMS sender for variable bill auto-matching ---
    @Query("SELECT * FROM recurring_transactions WHERE smsSenderId = :smsSenderId AND isVariableBill = 1 LIMIT 1")
    suspend fun getRuleBySmsSenderId(smsSenderId: String): RecurringTransaction?

    @Query("SELECT * FROM recurring_transactions WHERE id = :id")
    suspend fun getRuleById(id: Int): RecurringTransaction?

    // --- NEW: Update the skip counter after a cycle is missed ---
    @Query("UPDATE recurring_transactions SET skipCount = :skipCount WHERE id = :id")
    suspend fun updateSkipCount(
        id: Int,
        skipCount: Int,
    )

    @Query("UPDATE recurring_transactions SET lastRunDate = :lastRunDate, skipCount = :skipCount WHERE id = :id")
    suspend fun updateLastRunAndSkipCount(
        id: Int,
        lastRunDate: Long,
        skipCount: Int,
    )

    /**
     * Reassigns recurring transactions from source accounts to a destination account.
     */
    @Query("UPDATE recurring_transactions SET accountId = :destinationAccountId WHERE accountId IN (:sourceAccountIds)")
    suspend fun reassignRecurringTransactions(
        sourceAccountIds: List<Int>,
        destinationAccountId: Int,
    )
}
