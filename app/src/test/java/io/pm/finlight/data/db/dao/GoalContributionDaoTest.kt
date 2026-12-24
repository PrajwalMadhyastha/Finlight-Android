package io.pm.finlight.data.db.dao

import android.database.sqlite.SQLiteConstraintException
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.Account
import io.pm.finlight.Goal
import io.pm.finlight.TestApplication
import io.pm.finlight.data.db.entity.GoalContribution
import io.pm.finlight.util.DatabaseTestRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Real-Room coverage (foreign keys on) for the backup/restore methods of [GoalContributionDao] (issue #520). */
@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class GoalContributionDaoTest {
    @get:Rule
    val dbRule = DatabaseTestRule()

    private lateinit var contributionDao: GoalContributionDao

    private val goal = Goal(id = 1, name = "Bike", targetAmount = 500.0, targetDate = null, accountId = 1)

    @Before
    fun setup() =
        runTest {
            contributionDao = dbRule.db.goalContributionDao()
            dbRule.db.accountDao().insert(Account(id = 1, name = "Savings", type = "Bank"))
            dbRule.db.goalDao().insert(goal)
        }

    private fun contribution(
        id: Int,
        goalId: Int = goal.id,
    ) = GoalContribution(id = id, goalId = goalId, amount = id * 10.0, date = id * 1_000L, description = "Deposit $id")

    @Test
    fun `insertAll stores every contribution and getAll returns them`() =
        runTest {
            val contributions = listOf(contribution(1), contribution(2))

            contributionDao.insertAll(contributions)

            assertEquals(contributions, contributionDao.getAll().sortedBy { it.id })
        }

    @Test
    fun `deleteAll removes every contribution and keeps the goal`() =
        runTest {
            contributionDao.insertAll(listOf(contribution(1), contribution(2)))

            contributionDao.deleteAll()

            assertTrue(contributionDao.getAll().isEmpty())
            assertEquals(listOf(goal), dbRule.db.goalDao().getAll())
        }

    @Test
    fun `insertAll rejects a contribution whose goal does not exist`() =
        runTest {
            assertFailsWith<SQLiteConstraintException> {
                contributionDao.insertAll(listOf(contribution(1, goalId = 999)))
            }
            assertTrue(contributionDao.getAll().isEmpty())
        }
}
