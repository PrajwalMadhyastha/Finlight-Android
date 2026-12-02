// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/data/db/dao/AccountDao.kt
// REASON: Synchronous `getAccountByIdSync` and `getAllAccountsSnapshot` functions.
// Required for snapshot lookups and transactional merge logic without Room Flow observer churn.
// =================================================================================
package io.pm.finlight.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import io.pm.finlight.Account
import io.pm.finlight.AccountWithBalance
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Transaction
    @Query(
        """
        SELECT
            A.id,
            IFNULL(A.name, 'Unnamed Account') AS name,
            IFNULL(A.type, 'General') AS type,
            A.creditLimit,
            A.billingCycleDay,
            IFNULL(A.displayOrder, 0) AS displayOrder,
            IFNULL(TxSums.balance, 0.0) AS balance
        FROM
            accounts AS A
        LEFT JOIN
            (SELECT
                accountId,
                SUM(CASE WHEN transactionType = $SQL_INCOME THEN amount ELSE -amount END) AS balance
             FROM transactions
             WHERE isExcluded = 0 -- This is correct for a balance calculation
             GROUP BY accountId) AS TxSums
        ON A.id = TxSums.accountId
        ORDER BY
            A.displayOrder ASC,
            A.name ASC
    """,
    )
    fun getAccountsWithBalance(): Flow<List<AccountWithBalance>>

    @Query("SELECT id, IFNULL(name, 'Unnamed Account') AS name, IFNULL(type, 'General') AS type, creditLimit, billingCycleDay, IFNULL(displayOrder, 0) AS displayOrder FROM accounts ORDER BY displayOrder ASC, name ASC")
    fun getAllAccounts(): Flow<List<Account>>

    @Query("SELECT id, IFNULL(name, 'Unnamed Account') AS name, IFNULL(type, 'General') AS type, creditLimit, billingCycleDay, IFNULL(displayOrder, 0) AS displayOrder FROM accounts ORDER BY displayOrder ASC, name ASC")
    suspend fun getAllAccountsSnapshot(): List<Account>

    @Query("SELECT id, IFNULL(name, 'Unnamed Account') AS name, IFNULL(type, 'General') AS type, creditLimit, billingCycleDay, IFNULL(displayOrder, 0) AS displayOrder FROM accounts WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findByName(name: String): Account?

    @Query("SELECT id, IFNULL(name, 'Unnamed Account') AS name, IFNULL(type, 'General') AS type, creditLimit, billingCycleDay, IFNULL(displayOrder, 0) AS displayOrder FROM accounts WHERE id = :accountId")
    fun getAccountById(accountId: Int): Flow<Account?>

    @Query("SELECT id, IFNULL(name, 'Unnamed Account') AS name, IFNULL(type, 'General') AS type, creditLimit, billingCycleDay, IFNULL(displayOrder, 0) AS displayOrder FROM accounts WHERE id = :accountId")
    suspend fun getAccountByIdSync(accountId: Int): Account?

    @Query("SELECT COALESCE(MAX(displayOrder), -1) FROM accounts")
    suspend fun getMaxDisplayOrder(): Int

    @Query("UPDATE accounts SET displayOrder = :displayOrder WHERE id = :accountId")
    suspend fun updateDisplayOrder(
        accountId: Int,
        displayOrder: Int,
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(accounts: List<Account>)

    @Query("DELETE FROM accounts")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(account: Account): Long

    @Update
    suspend fun update(account: Account)

    @Delete
    suspend fun delete(account: Account)

    @Query("DELETE FROM accounts WHERE id IN (:accountIds)")
    suspend fun deleteByIds(accountIds: List<Int>)
}
