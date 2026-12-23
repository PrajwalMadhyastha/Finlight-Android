package io.pm.finlight

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.data.financeSettingsDataStore
import kotlinx.coroutines.runBlocking
import androidx.test.rule.GrantPermissionRule
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * A custom JUnit Rule to disable the onboarding screen before a test runs.
 * This rule accesses the app's SettingsRepository and sets the flag to true,
 * ensuring the onboarding flow does not interfere with UI tests.
 */
class DisableOnboardingRule : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement {
        return object : Statement() {
            override fun evaluate() {
                try {
                    val context = InstrumentationRegistry.getInstrumentation().targetContext
                    runBlocking {
                        val settingsRepository = io.pm.finlight.di.ServiceLocator.provideSettingsRepository(context)
                        settingsRepository.setHasSeenOnboarding(true)
                        settingsRepository.setFirstLaunchComplete()
                        settingsRepository.saveAutoBackupEnabled(false)
                    }
                    cleanupSnapshotFile(context)
                    try {
                        androidx.work.WorkManager.getInstance(context).cancelAllWork()
                    } catch (_: Exception) {
                    }
                    base.evaluate()
                } finally {
                    // Cleanup not needed
                }
            }
        }
    }
}

/**
 * A custom JUnit Rule to disable the app lock feature before a test runs.
 * This rule accesses the app's SettingsRepository and sets the app lock flag to false,
 * ensuring the lock screen does not interfere with UI tests.
 */
class DisableAppLockRule : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement {
        return object : Statement() {
            override fun evaluate() {
                try {
                    val context = InstrumentationRegistry.getInstrumentation().targetContext
                    runBlocking {
                        val settingsRepository = io.pm.finlight.di.ServiceLocator.provideSettingsRepository(context)
                        settingsRepository.saveAppLockEnabled(false)
                    }
                    base.evaluate()
                } finally {
                    // Cleanup not needed
                }
            }
        }
    }
}

/**
 * A custom JUnit Rule that clears user-owned transactional data from the live
 * application database before each test runs.
 *
 * ## What is cleared
 * - transactions (cascades to split_transactions, transaction_tag_cross_ref, transaction_images)
 * - budgets
 * - tags (cascades to transaction_tag_cross_ref)
 * - goals
 * - accounts (cascades to transactions)
 *
 * ## What is NOT cleared
 * - categories — the app's DatabaseCallback repopulates them if empty, so wiping
 *   them would cause a race condition on the first open. Tests rely on default
 *   categories already being present, plus any extras seeded by [SeedDatabaseRule].
 * - SMS rules, recurring rules, parse templates — not relevant to UI workflow tests.
 *
 * ## Usage
 * Add to a [org.junit.rules.RuleChain] *before* [SeedDatabaseRule] so the DB is
 * clean before fresh seed data is inserted:
 * ```kotlin
 * val ruleChain = RuleChain
 *     .outerRule(DisableOnboardingRule())
 *     .around(DisableAppLockRule())
 *     .around(ClearDatabaseRule())   // clears first
 *     .around(SeedDatabaseRule())    // then seeds
 *     .around(composeTestRule)
 * ```
 *
 * Only apply this rule to tests where prior data would be noise. Tests that
 * verify "account detail shows transactions" still need the [SeedDatabaseRule]
 * but do NOT need this clear rule.
 */
class ClearDatabaseRule : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement {
        return object : Statement() {
            override fun evaluate() {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val db = AppDatabase.getInstance(context)

                // Delete any residual backup snapshot file to prevent splash screen auto-restore
                cleanupSnapshotFile(context)

                // Clear any stored budgets from DataStore to avoid cross-test contamination
                runBlocking {
                    context.financeSettingsDataStore.edit { prefs ->
                        val keysToRemove = prefs.asMap().keys.filter { it.name.startsWith("overall_budget_") }
                        keysToRemove.forEach { prefs.remove(it) }
                    }
                }

                runBlocking {
                    // Use a raw transaction to clear all tables in correct dependency order,
                    // guaranteeing no foreign key constraint failures or orphan rows.
                    val writableDb = db.openHelper.writableDatabase
                    writableDb.beginTransaction()
                    try {
                        writableDb.execSQL("DELETE FROM transaction_images")
                        writableDb.execSQL("DELETE FROM transaction_tag_cross_ref")
                        writableDb.execSQL("DELETE FROM split_transactions")
                        writableDb.execSQL("DELETE FROM transactions")
                        writableDb.execSQL("DELETE FROM trips")
                        writableDb.execSQL("DELETE FROM tags")
                        writableDb.execSQL("DELETE FROM goals")
                        writableDb.execSQL("DELETE FROM recurring_transactions")
                        writableDb.execSQL("DELETE FROM accounts")
                        writableDb.execSQL("DELETE FROM budgets")
                        writableDb.execSQL("DELETE FROM custom_sms_rules")
                        writableDb.execSQL("DELETE FROM merchant_rename_rules")
                        writableDb.execSQL("DELETE FROM merchant_category_mapping")
                        writableDb.execSQL("DELETE FROM merchant_mappings")
                        writableDb.execSQL("DELETE FROM sms_parse_templates")
                        writableDb.execSQL("DELETE FROM account_aliases")
                        writableDb.execSQL("DELETE FROM deleted_sms_hashes")
                        writableDb.execSQL("DELETE FROM merge_records")
                        writableDb.execSQL("DELETE FROM recurring_patterns")
                        writableDb.execSQL("DELETE FROM goal_transaction_links")
                        writableDb.execSQL("DELETE FROM goal_contributions")
                        writableDb.setTransactionSuccessful()
                    } finally {
                        writableDb.endTransaction()
                    }
                }
                base.evaluate()
            }
        }
    }
}

/**
 * A custom JUnit Rule that seeds a canonical, deterministic dataset into the
 * live application database *before* each test runs.
 *
 * This rule depends on [TestDataSeeder] which is the single source of truth for
 * all test data. All new UI tests should reference constants from [TestDataSeeder]
 * (e.g., [TestDataSeeder.ACCOUNT_BANK_NAME]) instead of using magic strings.
 *
 * ## Usage
 * Chain after [ClearDatabaseRule] when you need a clean slate, or use alone
 * when the test merely needs data to exist (not a fresh DB):
 * ```kotlin
 * val ruleChain = RuleChain
 *     .outerRule(DisableOnboardingRule())
 *     .around(DisableAppLockRule())
 *     .around(ClearDatabaseRule())   // optional — only if prior data is noise
 *     .around(SeedDatabaseRule())    // always seed known data
 *     .around(composeTestRule)
 * ```
 */
class SeedDatabaseRule : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement {
        return object : Statement() {
            override fun evaluate() {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val db = AppDatabase.getInstance(context)
                TestDataSeeder.seed(db)
                base.evaluate()
            }
        }
    }
}

/**
 * Standard rule chain for tests that launch [MainActivity] themselves (for example with
 * `createEmptyComposeRule()` plus `startActivitySync`): onboarding and App Lock off, optional
 * [ClearDatabaseRule], [SeedDatabaseRule], then the SMS and notification permissions.
 */
internal fun mainActivityTestRuleChain(clearDatabase: Boolean = false): RuleChain {
    var chain =
        RuleChain
            .outerRule(DisableOnboardingRule())
            .around(DisableAppLockRule())
    if (clearDatabase) {
        chain = chain.around(ClearDatabaseRule())
    }
    return chain
        .around(SeedDatabaseRule())
        .around(
            GrantPermissionRule.grant(
                android.Manifest.permission.READ_SMS,
                android.Manifest.permission.RECEIVE_SMS,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ),
        )
}

/**
 * Deletes any residual backup snapshot file to prevent splash screen auto-restore during tests.
 */
internal fun cleanupSnapshotFile(context: Context) {
    val snapshotFile = io.pm.finlight.data.DataExportService.getSnapshotFile(context)
    if (snapshotFile.exists()) {
        snapshotFile.delete()
    }
}
