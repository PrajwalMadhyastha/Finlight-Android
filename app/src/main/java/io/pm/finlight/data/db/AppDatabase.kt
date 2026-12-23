// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/data/db/AppDatabase.kt
// REASON: FIX (Rules Sync) - Updated the checksum calculation logic in
// `DatabaseCallback` to include the `RuleType`. Previously, it only hashed the
// pattern string. This prevents silent failures when a rule type is corrected
// (e.g., Body -> Sender) but the pattern text remains the same.
// =================================================================================
package io.pm.finlight.data.db

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.pm.finlight.*
import io.pm.finlight.data.db.dao.*
import io.pm.finlight.data.db.entity.AccountAlias
import io.pm.finlight.data.db.entity.DeletedSmsHash
import io.pm.finlight.data.db.entity.GoalContribution
import io.pm.finlight.data.db.entity.GoalTransactionLink
import io.pm.finlight.data.db.entity.MergeRecord
import io.pm.finlight.data.db.entity.Trip
import io.pm.finlight.security.SecurityManager
import io.pm.finlight.security.SqlCipherLibraryLoader
import io.pm.finlight.utils.CategoryIconHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        Transaction::class,
        Account::class,
        Category::class,
        Budget::class,
        MerchantMapping::class,
        RecurringTransaction::class,
        Tag::class,
        TransactionTagCrossRef::class,
        TransactionImage::class,
        CustomSmsRule::class,
        MerchantRenameRule::class,
        MerchantCategoryMapping::class,
        IgnoreRule::class,
        Goal::class,
        RecurringPattern::class,
        SplitTransaction::class,
        SmsParseTemplate::class,
        Trip::class,
        AccountAlias::class,
        DeletedSmsHash::class,
        GoalTransactionLink::class,
        GoalContribution::class,
        MergeRecord::class,
    ],
    version = 60,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao

    abstract fun transactionWriteDao(): TransactionWriteDao

    abstract fun transactionQueryDao(): TransactionQueryDao

    abstract fun transactionAnalyticsDao(): TransactionAnalyticsDao

    abstract fun transactionReimbursementDao(): TransactionReimbursementDao

    abstract fun accountDao(): AccountDao

    abstract fun categoryDao(): CategoryDao

    abstract fun budgetDao(): BudgetDao

    abstract fun merchantMappingDao(): MerchantMappingDao

    abstract fun recurringTransactionDao(): RecurringTransactionDao

    abstract fun tagDao(): TagDao

    abstract fun customSmsRuleDao(): CustomSmsRuleDao

    abstract fun merchantRenameRuleDao(): MerchantRenameRuleDao

    abstract fun merchantCategoryMappingDao(): MerchantCategoryMappingDao

    abstract fun ignoreRuleDao(): IgnoreRuleDao

    abstract fun goalDao(): GoalDao

    abstract fun recurringPatternDao(): RecurringPatternDao

    abstract fun splitTransactionDao(): SplitTransactionDao

    abstract fun smsParseTemplateDao(): SmsParseTemplateDao

    abstract fun tripDao(): TripDao

    abstract fun accountAliasDao(): AccountAliasDao

    abstract fun deletedSmsHashDao(): DeletedSmsHashDao

    abstract fun goalTransactionLinkDao(): GoalTransactionLinkDao

    abstract fun goalContributionDao(): GoalContributionDao

    abstract fun mergeRecordDao(): MergeRecordDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        // --- All existing migrations (1-2 through 41-42) remain here ---
        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE transactions ADD COLUMN transactionType TEXT NOT NULL DEFAULT 'expense'")
                    db.execSQL("UPDATE transactions SET transactionType = 'income' WHERE amount > 0")
                    db.execSQL("UPDATE transactions SET amount = ABS(amount)")
                }
            }
        val MIGRATION_2_3 =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `merchant_mappings` (`smsSender` TEXT NOT NULL, `merchantName` TEXT NOT NULL, PRIMARY KEY(`smsSender`))",
                    )
                }
            }
        val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE transactions ADD COLUMN sourceSmsId INTEGER")
                }
            }
        val MIGRATION_4_5 =
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `recurring_transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `description` TEXT NOT NULL, `amount` REAL NOT NULL, `transactionType` TEXT NOT NULL, `recurrenceInterval` TEXT NOT NULL, `startDate` INTEGER NOT NULL, `accountId` INTEGER NOT NULL, `categoryId` INTEGER, FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`categoryId`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_recurring_transactions_accountId` ON `recurring_transactions` (`accountId`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_recurring_transactions_categoryId` ON `recurring_transactions` (`categoryId`)",
                    )
                }
            }
        val MIGRATION_5_6 =
            object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `tags` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tags_name` ON `tags` (`name`)")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `transaction_tag_cross_ref` (`transactionId` INTEGER NOT NULL, `tagId` INTEGER NOT NULL, PRIMARY KEY(`transactionId`, `tagId`), FOREIGN KEY(`transactionId`) REFERENCES `transactions`(`id`) ON DELETE CASCADE, FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) ON DELETE CASCADE)",
                    )
                }
            }
        val MIGRATION_6_7 =
            object : Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE transactions ADD COLUMN sourceSmsHash TEXT")
                }
            }
        val MIGRATION_7_8 =
            object : Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE transactions ADD COLUMN source TEXT NOT NULL DEFAULT 'Manual Entry'")
                    db.execSQL("UPDATE transactions SET source = 'Reviewed Import' WHERE sourceSmsId IS NOT NULL")
                }
            }
        val MIGRATION_8_9 =
            object : Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE categories ADD COLUMN iconKey TEXT NOT NULL DEFAULT 'category'")
                }
            }
        val MIGRATION_9_10 =
            object : Migration(9, 10) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE categories ADD COLUMN colorKey TEXT NOT NULL DEFAULT 'gray_light'")
                }
            }
        val MIGRATION_10_11 =
            object : Migration(10, 11) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE IF NOT EXISTS `transaction_images` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `transactionId` INTEGER NOT NULL,
                        `imageUri` TEXT NOT NULL,
                        FOREIGN KEY(`transactionId`) REFERENCES `transactions`(`id`) ON DELETE CASCADE
                    )
                """,
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_transaction_images_transactionId` ON `transaction_images` (`transactionId`)",
                    )
                }
            }
        val MIGRATION_11_12 =
            object : Migration(11, 12) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE IF NOT EXISTS `custom_sms_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `smsSender` TEXT NOT NULL,
                        `ruleType` TEXT NOT NULL,
                        `regexPattern` TEXT NOT NULL,
                        `priority` INTEGER NOT NULL
                    )
                """,
                    )
                }
            }
        val MIGRATION_12_13 =
            object : Migration(12, 13) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("DROP TABLE IF EXISTS `custom_sms_rules`")
                    db.execSQL(
                        """
                    CREATE TABLE IF NOT EXISTS `custom_sms_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `triggerPhrase` TEXT NOT NULL,
                        `merchantRegex` TEXT,
                        `amountRegex` TEXT,
                        `priority` INTEGER NOT NULL
                    )
                """,
                    )
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_sms_rules_triggerPhrase` ON `custom_sms_rules` (`triggerPhrase`)",
                    )
                }
            }
        val MIGRATION_13_14 =
            object : Migration(13, 14) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `custom_sms_rules` ADD COLUMN `merchantNameExample` TEXT")
                    db.execSQL("ALTER TABLE `custom_sms_rules` ADD COLUMN `amountExample` TEXT")
                }
            }
        val MIGRATION_14_15 =
            object : Migration(14, 15) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `custom_sms_rules` ADD COLUMN `accountRegex` TEXT")
                    db.execSQL("ALTER TABLE `custom_sms_rules` ADD COLUMN `accountNameExample` TEXT")
                }
            }
        val MIGRATION_15_16 =
            object : Migration(15, 16) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE transactions ADD COLUMN originalDescription TEXT")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `merchant_rename_rules` (`originalName` TEXT NOT NULL, `newName` TEXT NOT NULL, PRIMARY KEY(`originalName`))",
                    )
                }
            }
        val MIGRATION_16_17 =
            object : Migration(16, 17) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE transactions ADD COLUMN isExcluded INTEGER NOT NULL DEFAULT 0")
                }
            }
        val MIGRATION_17_18 =
            object : Migration(17, 18) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `merchant_category_mapping` (`parsedName` TEXT NOT NULL, `categoryId` INTEGER NOT NULL, PRIMARY KEY(`parsedName`))",
                    )
                }
            }
        val MIGRATION_18_19 =
            object : Migration(18, 19) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `ignore_rules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `phrase` TEXT NOT NULL)",
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ignore_rules_phrase` ON `ignore_rules` (`phrase`)")
                }
            }
        val MIGRATION_19_20 =
            object : Migration(19, 20) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `ignore_rules` ADD COLUMN `isEnabled` INTEGER NOT NULL DEFAULT 1")
                    db.execSQL("ALTER TABLE `ignore_rules` ADD COLUMN `isDefault` INTEGER NOT NULL DEFAULT 0")
                }
            }
        val MIGRATION_20_21 =
            object : Migration(20, 21) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `custom_sms_rules` ADD COLUMN `sourceSmsBody` TEXT NOT NULL DEFAULT ''")
                }
            }
        val MIGRATION_21_22 =
            object : Migration(21, 22) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (16, 'Bike', 'two_wheeler', 'red_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (17, 'Car', 'directions_car', 'blue_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (18, 'Debt', 'credit_score', 'brown_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (19, 'Family', 'people', 'pink_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (20, 'Friends', 'group', 'cyan_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (21, 'Gift', 'card_giftcard', 'purple_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (22, 'Fitness', 'fitness_center', 'green_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (23, 'Home Maintenance', 'home', 'teal_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (24, 'Insurance', 'shield', 'indigo_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (25, 'Learning & Education', 'school', 'orange_light')",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO categories (id, name, iconKey, colorKey) VALUES (26, 'Rent', 'house', 'deep_purple_light')",
                    )
                }
            }
        val MIGRATION_22_23 =
            object : Migration(22, 23) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `recurring_transactions` ADD COLUMN `lastRunDate` INTEGER")
                }
            }
        val MIGRATION_23_24 =
            object : Migration(23, 24) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE IF NOT EXISTS `goals` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, 
                        `name` TEXT NOT NULL, 
                        `targetAmount` REAL NOT NULL, 
                        `savedAmount` REAL NOT NULL, 
                        `targetDate` INTEGER, 
                        `accountId` INTEGER NOT NULL, 
                        FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON DELETE CASCADE
                    )
                """,
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_goals_accountId` ON `goals` (`accountId`)")
                }
            }
        val MIGRATION_24_25 =
            object : Migration(24, 25) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE `accounts_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, 
                        `name` TEXT NOT NULL COLLATE NOCASE, 
                        `type` TEXT NOT NULL
                    )
                """,
                    )
                    db.execSQL("CREATE UNIQUE INDEX `index_accounts_name_nocase` ON `accounts_new` (`name`)")
                    db.execSQL("INSERT INTO `accounts_new` (id, name, type) SELECT id, name, type FROM accounts")
                    db.execSQL("DROP TABLE `accounts`")
                    db.execSQL("ALTER TABLE `accounts_new` RENAME TO `accounts`")

                    db.execSQL(
                        """
                    CREATE TABLE `categories_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, 
                        `name` TEXT NOT NULL COLLATE NOCASE, 
                        `iconKey` TEXT NOT NULL, 
                        `colorKey` TEXT NOT NULL
                    )
                """,
                    )
                    db.execSQL("CREATE UNIQUE INDEX `index_categories_name_nocase` ON `categories_new` (`name`)")
                    db.execSQL(
                        "INSERT INTO `categories_new` (id, name, iconKey, colorKey) SELECT id, name, iconKey, colorKey FROM categories",
                    )
                    db.execSQL("DROP TABLE `categories`")
                    db.execSQL("ALTER TABLE `categories_new` RENAME TO `categories`")

                    db.execSQL(
                        """
                    CREATE TABLE `merchant_rename_rules_new` (
                        `originalName` TEXT NOT NULL COLLATE NOCASE, 
                        `newName` TEXT NOT NULL, 
                        PRIMARY KEY(`originalName`)
                    )
                """,
                    )
                    db.execSQL(
                        "INSERT INTO `merchant_rename_rules_new` (originalName, newName) SELECT originalName, newName FROM merchant_rename_rules",
                    )
                    db.execSQL("DROP TABLE `merchant_rename_rules`")
                    db.execSQL("ALTER TABLE `merchant_rename_rules_new` RENAME TO `merchant_rename_rules`")
                }
            }
        val MIGRATION_25_26 =
            object : Migration(25, 26) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE IF NOT EXISTS `recurring_patterns` (
                        `smsSignature` TEXT NOT NULL, 
                        `description` TEXT NOT NULL, 
                        `amount` REAL NOT NULL, 
                        `transactionType` TEXT NOT NULL, 
                        `accountId` INTEGER NOT NULL, 
                        `categoryId` INTEGER, 
                        `occurrences` INTEGER NOT NULL, 
                        `firstSeen` INTEGER NOT NULL, 
                        `lastSeen` INTEGER NOT NULL, 
                        PRIMARY KEY(`smsSignature`)
                    )
                """,
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_patterns_lastSeen` ON `recurring_patterns` (`lastSeen`)")
                }
            }
        val MIGRATION_26_27 =
            object : Migration(26, 27) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `smsSignature` TEXT")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_smsSignature` ON `transactions` (`smsSignature`)")
                }
            }
        val MIGRATION_27_28 =
            object : Migration(27, 28) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `originalAmount` REAL")
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `currencyCode` TEXT")
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `conversionRate` REAL")
                }
            }
        val MIGRATION_28_29 =
            object : Migration(28, 29) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `isSplit` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL(
                        """
                    CREATE TABLE IF NOT EXISTS `split_transactions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, 
                        `parentTransactionId` INTEGER NOT NULL, 
                        `amount` REAL NOT NULL, 
                        `categoryId` INTEGER, 
                        `notes` TEXT, 
                        FOREIGN KEY(`parentTransactionId`) REFERENCES `transactions`(`id`) ON DELETE CASCADE, 
                        FOREIGN KEY(`categoryId`) REFERENCES `categories`(`id`) ON DELETE SET NULL
                    )
                """,
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_split_transactions_parentTransactionId` ON `split_transactions` (`parentTransactionId`)",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_split_transactions_categoryId` ON `split_transactions` (`categoryId`)")
                }
            }
        val MIGRATION_29_30 =
            object : Migration(29, 30) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `split_transactions` ADD COLUMN `originalAmount` REAL")
                }
            }
        val MIGRATION_30_31 =
            object : Migration(30, 31) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("INSERT OR IGNORE INTO ignore_rules (phrase, isEnabled, isDefault) VALUES ('We have received', 1, 1)")
                    db.execSQL("INSERT OR IGNORE INTO ignore_rules (phrase, isEnabled, isDefault) VALUES ('has been initiated', 1, 1)")
                    db.execSQL("INSERT OR IGNORE INTO ignore_rules (phrase, isEnabled, isDefault) VALUES ('redemption', 1, 1)")
                    db.execSQL(
                        "INSERT OR IGNORE INTO ignore_rules (phrase, isEnabled, isDefault) VALUES ('requested money from you', 1, 1)",
                    )
                }
            }
        val MIGRATION_31_32 =
            object : Migration(31, 32) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE `ignore_rules_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, 
                        `type` TEXT NOT NULL DEFAULT 'BODY_PHRASE', 
                        `pattern` TEXT NOT NULL, 
                        `isEnabled` INTEGER NOT NULL DEFAULT 1, 
                        `isDefault` INTEGER NOT NULL DEFAULT 0
                    )
                """,
                    )
                    db.execSQL(
                        """
                    INSERT INTO `ignore_rules_new` (id, pattern, isEnabled, isDefault)
                    SELECT id, phrase, isEnabled, isDefault FROM `ignore_rules`
                """,
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ignore_rules_pattern` ON `ignore_rules_new` (`pattern`)")
                    db.execSQL("DROP TABLE `ignore_rules`")
                    db.execSQL("ALTER TABLE `ignore_rules_new` RENAME TO `ignore_rules`")
                }
            }
        val MIGRATION_32_33 =
            object : Migration(32, 33) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE `ignore_rules_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, 
                        `type` TEXT NOT NULL DEFAULT 'BODY_PHRASE', 
                        `pattern` TEXT NOT NULL COLLATE NOCASE, 
                        `isEnabled` INTEGER NOT NULL DEFAULT 1, 
                        `isDefault` INTEGER NOT NULL DEFAULT 0
                    )
                """,
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ignore_rules_pattern_nocase` ON `ignore_rules_new` (`pattern`)")
                    db.execSQL(
                        """
                    INSERT OR IGNORE INTO `ignore_rules_new` (id, type, pattern, isEnabled, isDefault)
                    SELECT id, type, pattern, isEnabled, isDefault FROM `ignore_rules`
                """,
                    )
                    db.execSQL("DROP TABLE `ignore_rules`")
                    db.execSQL("ALTER TABLE `ignore_rules_new` RENAME TO `ignore_rules`")
                }
            }
        val MIGRATION_33_34 =
            object : Migration(33, 34) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE IF NOT EXISTS `sms_parse_templates` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, 
                        `templateSignature` TEXT NOT NULL, 
                        `originalSmsBody` TEXT NOT NULL, 
                        `originalMerchantStartIndex` INTEGER NOT NULL, 
                        `originalMerchantEndIndex` INTEGER NOT NULL, 
                        `originalAmountStartIndex` INTEGER NOT NULL, 
                        `originalAmountEndIndex` INTEGER NOT NULL
                    )
                """,
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_sms_parse_templates_templateSignature` ON `sms_parse_templates` (`templateSignature`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_transaction_tag_cross_ref_tagId` ON `transaction_tag_cross_ref` (`tagId`)",
                    )
                }
            }
        val MIGRATION_34_35 =
            object : Migration(34, 35) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE `tags_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL COLLATE NOCASE
                    )
                """,
                    )
                    db.execSQL("CREATE UNIQUE INDEX `index_tags_name_nocase` ON `tags_new` (`name`)")
                    db.execSQL("INSERT INTO `tags_new` (id, name) SELECT id, name FROM tags")
                    db.execSQL("DROP TABLE `tags`")
                    db.execSQL("ALTER TABLE `tags_new` RENAME TO `tags`")
                }
            }
        val MIGRATION_35_36 =
            object : Migration(35, 36) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE IF NOT EXISTS `trips` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, 
                        `name` TEXT NOT NULL, 
                        `startDate` INTEGER NOT NULL, 
                        `endDate` INTEGER NOT NULL, 
                        `tagId` INTEGER NOT NULL, 
                        FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE 
                    )
                """,
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_trips_tagId` ON `trips` (`tagId`)")
                }
            }
        val MIGRATION_36_37 =
            object : Migration(36, 37) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    try {
                        db.execSQL("ALTER TABLE `trips` ADD COLUMN `tripType` TEXT NOT NULL DEFAULT 'DOMESTIC'")
                    } catch (e: Exception) {
                        Log.e("Migration_36_37", "Failed to add tripType column, likely already exists.", e)
                    }
                    try {
                        db.execSQL("ALTER TABLE `trips` ADD COLUMN `currencyCode` TEXT")
                    } catch (e: Exception) {
                        Log.e("Migration_36_37", "Failed to add currencyCode column, likely already exists.", e)
                    }
                    try {
                        db.execSQL("ALTER TABLE `trips` ADD COLUMN `conversionRate` REAL")
                    } catch (e: Exception) {
                        Log.e("Migration_36_37", "Failed to add conversionRate column, likely already exists.", e)
                    }
                }
            }
        val MIGRATION_37_38 =
            object : Migration(37, 38) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("DROP INDEX IF EXISTS `index_trips_tagId`")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_trips_tagId` ON `trips` (`tagId`)")
                }
            }
        val MIGRATION_38_39 =
            object : Migration(38, 39) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                    CREATE TABLE IF NOT EXISTS `account_aliases` (
                        `aliasName` TEXT NOT NULL, 
                        `destinationAccountId` INTEGER NOT NULL, 
                        PRIMARY KEY(`aliasName`), 
                        FOREIGN KEY(`destinationAccountId`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE 
                    )
                """,
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_account_aliases_destinationAccountId` ON `account_aliases` (`destinationAccountId`)",
                    )
                }
            }
        val MIGRATION_39_40 =
            object : Migration(39, 40) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_date` ON `transactions` (`date`)")
                }
            }
        val MIGRATION_40_41 =
            object : Migration(40, 41) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "DELETE FROM sms_parse_templates WHERE id NOT IN (SELECT MIN(id) FROM sms_parse_templates GROUP BY templateSignature)",
                    )
                    db.execSQL("DROP INDEX IF EXISTS `index_sms_parse_templates_templateSignature`")
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_sms_parse_templates_templateSignature` ON `sms_parse_templates` (`templateSignature`)",
                    )
                }
            }
        val MIGRATION_40_42 =
            object : Migration(40, 42) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("DROP TABLE IF EXISTS `sms_parse_templates`")
                    db.execSQL(
                        """
                    CREATE TABLE `sms_parse_templates` (
                        `templateSignature` TEXT NOT NULL COLLATE NOCASE, 
                        `correctedMerchantName` TEXT NOT NULL COLLATE NOCASE, 
                        `originalSmsBody` TEXT NOT NULL, 
                        `originalAmountStartIndex` INTEGER NOT NULL, 
                        `originalAmountEndIndex` INTEGER NOT NULL,
                        `originalMerchantStartIndex` INTEGER NOT NULL,
                        `originalMerchantEndIndex` INTEGER NOT NULL,
                        PRIMARY KEY(`templateSignature`, `correctedMerchantName`)
                    )
                """,
                    )
                }
            }
        val MIGRATION_41_42 =
            object : Migration(41, 42) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("DROP TABLE IF EXISTS `sms_parse_templates`")
                    db.execSQL(
                        """
                    CREATE TABLE `sms_parse_templates` (
                        `templateSignature` TEXT NOT NULL COLLATE NOCASE, 
                        `correctedMerchantName` TEXT NOT NULL COLLATE NOCASE, 
                        `originalSmsBody` TEXT NOT NULL, 
                        `originalAmountStartIndex` INTEGER NOT NULL, 
                        `originalAmountEndIndex` INTEGER NOT NULL,
                        `originalMerchantStartIndex` INTEGER NOT NULL,
                        `originalMerchantEndIndex` INTEGER NOT NULL,
                        PRIMARY KEY(`templateSignature`, `correctedMerchantName`)
                    )
                """,
                    )
                }
            }

        // --- NEW: Migration for version 43 ---
        val MIGRATION_42_43 =
            object : Migration(42, 43) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `custom_sms_rules` ADD COLUMN `transactionType` TEXT")
                }
            }

        // --- Migration 43→44: Add needsReview flag ---
        val MIGRATION_43_44 =
            object : Migration(43, 44) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `needsReview` INTEGER NOT NULL DEFAULT 0")
                }
            }

        // --- Migration 44→45: Add deleted_sms_hashes deny-list table ---
        val MIGRATION_44_45 =
            object : Migration(44, 45) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `deleted_sms_hashes` (`smsHash` TEXT NOT NULL, PRIMARY KEY(`smsHash`))",
                    )
                }
            }

        // --- Migration 45→46: Recurring rules rework & draft transactions ---
        val MIGRATION_45_46 =
            object : Migration(45, 46) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // transactions: status column for draft/confirm/skip lifecycle
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `status` TEXT NOT NULL DEFAULT 'CONFIRMED'")
                    // transactions: link a PENDING draft back to its originating rule
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `recurringRuleId` INTEGER")
                    // recurring_transactions: SMS sender ID for variable bill matching
                    db.execSQL("ALTER TABLE `recurring_transactions` ADD COLUMN `smsSenderId` TEXT")
                    // recurring_transactions: flag for variable bills
                    db.execSQL("ALTER TABLE `recurring_transactions` ADD COLUMN `isVariableBill` INTEGER NOT NULL DEFAULT 0")
                    // recurring_transactions: flag for zero-tap auto-approval
                    db.execSQL("ALTER TABLE `recurring_transactions` ADD COLUMN `autoApprove` INTEGER NOT NULL DEFAULT 0")
                    // recurring_transactions: optional end date for free trial tracking
                    db.execSQL("ALTER TABLE `recurring_transactions` ADD COLUMN `endDate` INTEGER")
                    // recurring_transactions: consecutive skips counter
                    db.execSQL("ALTER TABLE `recurring_transactions` ADD COLUMN `skipCount` INTEGER NOT NULL DEFAULT 0")
                    // recurring_patterns: dismissed flag for surface-once suggestions
                    db.execSQL("ALTER TABLE `recurring_patterns` ADD COLUMN `isDismissed` INTEGER NOT NULL DEFAULT 0")
                }
            }

        // --- Migration 46→47: Savings Goals rework (Issue #104) ---
        val MIGRATION_46_47 =
            object : Migration(46, 47) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // Add new columns to goals table
                    db.execSQL("ALTER TABLE `goals` ADD COLUMN `notes` TEXT")
                    db.execSQL("ALTER TABLE `goals` ADD COLUMN `iconEmoji` TEXT")
                    db.execSQL("ALTER TABLE `goals` ADD COLUMN `priority` INTEGER NOT NULL DEFAULT 0")

                    // Create the goal-transaction junction table
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `goal_transaction_links` (
                            `goalId` INTEGER NOT NULL, 
                            `transactionId` INTEGER NOT NULL, 
                            `linkedAt` INTEGER NOT NULL, 
                            PRIMARY KEY(`goalId`, `transactionId`), 
                            FOREIGN KEY(`goalId`) REFERENCES `goals`(`id`) ON DELETE CASCADE, 
                            FOREIGN KEY(`transactionId`) REFERENCES `transactions`(`id`) ON DELETE CASCADE
                        )
                    """,
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_goal_transaction_links_goalId` ON `goal_transaction_links` (`goalId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_goal_transaction_links_transactionId` ON `goal_transaction_links` (`transactionId`)")
                }
            }

        // --- Migration 47→48: Goal Contribution History ---
        val MIGRATION_47_48 =
            object : Migration(47, 48) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `goal_contributions` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, 
                            `goalId` INTEGER NOT NULL, 
                            `amount` REAL NOT NULL, 
                            `date` INTEGER NOT NULL, 
                            `description` TEXT NOT NULL,
                            FOREIGN KEY(`goalId`) REFERENCES `goals`(`id`) ON DELETE CASCADE
                        )
                    """
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_goal_contributions_goalId` ON `goal_contributions` (`goalId`)")
                }
            }

        // --- Migration 48→49: Add mergeDismissed flag ---
        val MIGRATION_48_49 =
            object : Migration(48, 49) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `mergeDismissed` INTEGER NOT NULL DEFAULT 0")
                }
            }

        val MIGRATION_49_50 =
            object : Migration(49, 50) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // From reimbursement tracking feature
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `parentReimbursementId` INTEGER")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_parentReimbursementId` ON `transactions` (`parentReimbursementId`)")
                }
            }

        // --- Migration 50→51: Smart Transaction Unmerge — add merge_records table ---
        val MIGRATION_50_51 =
            object : Migration(50, 51) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `merge_records` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `parentTxnId` INTEGER NOT NULL,
                            `mergedAt` INTEGER NOT NULL,
                            `originalParentAmount` REAL NOT NULL,
                            `originalParentDate` INTEGER NOT NULL,
                            `originalParentNotes` TEXT,
                            `childDescription` TEXT NOT NULL,
                            `childAmount` REAL NOT NULL,
                            `childDate` INTEGER NOT NULL,
                            `childAccountId` INTEGER NOT NULL,
                            `childCategoryId` INTEGER,
                            `childTransactionType` TEXT NOT NULL,
                            `childSource` TEXT NOT NULL,
                            `childNotes` TEXT,
                            `childSourceSmsId` INTEGER,
                            `childSourceSmsHash` TEXT,
                            `childSmsSignature` TEXT,
                            `childOriginalDescription` TEXT,
                            `childOriginalAmount` REAL,
                            `childCurrencyCode` TEXT,
                            `childConversionRate` REAL,
                            FOREIGN KEY(`parentTxnId`) REFERENCES `transactions`(`id`) ON DELETE CASCADE
                        )
                        """
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_merge_records_parentTxnId` ON `merge_records` (`parentTxnId`)"
                    )
                }
            }

        // --- Migration 51→52: Manual Merge — add mergeGroupId and mergeType columns ---
        val MIGRATION_51_52 =
            object : Migration(51, 52) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `merge_records` ADD COLUMN `mergeGroupId` TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE `merge_records` ADD COLUMN `mergeType` TEXT NOT NULL DEFAULT 'AUTO'")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_merge_records_mergeGroupId` ON `merge_records` (`mergeGroupId`)"
                    )
                }
            }

        // --- Migration 52→53: Self Transfer Detection ---
        val MIGRATION_52_53 =
            object : Migration(52, 53) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `linkedTransferId` INTEGER")
                }
            }

        // --- Migration 53→54: Heal transactions corrupted by old coerceAtLeast(0.0) or unmerge logic ---
        val MIGRATION_53_54 =
            object : Migration(53, 54) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    val cursor = db.query("SELECT id, amount, originalAmount, transactionType FROM transactions")
                    while (cursor.moveToNext()) {
                        val id = cursor.getInt(0)
                        val currentAmount = cursor.getDouble(1)
                        val hasOriginal = !cursor.isNull(2)
                        val originalAmount = if (hasOriginal) cursor.getDouble(2) else null
                        val type = cursor.getString(3) ?: TransactionType.DB_EXPENSE

                        // Calculate sum of reimbursements
                        var sumReimbursements = 0.0
                        val rCursor = db.query("SELECT amount FROM transactions WHERE parentReimbursementId = ?", arrayOf(id))
                        while (rCursor.moveToNext()) {
                            sumReimbursements += rCursor.getDouble(0)
                        }
                        rCursor.close()

                        // Calculate sum of merged children and check for MergeRecords
                        var hasMergeRecords = false
                        var sumChildren = 0.0
                        var mergeBaseAmount = 0.0

                        val mCursor = db.query("SELECT originalParentAmount, childAmount, childTransactionType FROM merge_records WHERE parentTxnId = ? ORDER BY id ASC", arrayOf(id))
                        var isFirst = true
                        while (mCursor.moveToNext()) {
                            hasMergeRecords = true
                            if (isFirst) {
                                mergeBaseAmount = mCursor.getDouble(0)
                                isFirst = false
                            }
                            val childAmount = mCursor.getDouble(1)
                            val childType = mCursor.getString(2)
                            val signedChild = if (childType == TransactionType.DB_INCOME) childAmount else -childAmount
                            sumChildren += signedChild
                        }
                        mCursor.close()

                        // Fast path: no reimbursements and no merge records means this
                        // transaction cannot have been corrupted by the old bugs. Skip it.
                        if (sumReimbursements == 0.0 && !hasMergeRecords) continue

                        val baseAmount =
                            if (hasMergeRecords) {
                                mergeBaseAmount
                            } else if (hasOriginal && sumReimbursements > 0.0 && (currentAmount == 0.0 || Math.abs(currentAmount - originalAmount!!) < 0.001)) {
                                originalAmount!!
                            } else {
                                // Either it has no reimbursements/merges (safe), or it was manually
                                // edited by the user (currentAmount != originalAmount), or we don't have
                                // an original amount to heal it with. In all these cases, we leave it untouched.
                                null
                            }

                        if (baseAmount != null) {
                            val signedBase = if (type == TransactionType.DB_INCOME) baseAmount else -baseAmount
                            val netSigned = signedBase + sumChildren
                            val finalSigned = netSigned + sumReimbursements

                            val finalType =
                                if (sumReimbursements > 0) {
                                    TransactionType.DB_EXPENSE
                                } else if (finalSigned > 0) {
                                    TransactionType.DB_INCOME
                                } else if (finalSigned < 0) {
                                    TransactionType.DB_EXPENSE
                                } else {
                                    type
                                }

                            val finalAmount = if (finalType == TransactionType.DB_EXPENSE) -finalSigned else finalSigned

                            if (Math.abs(finalAmount - currentAmount) > 0.001) {
                                db.execSQL("UPDATE transactions SET amount = ?, transactionType = ? WHERE id = ?", arrayOf(finalAmount, finalType, id))
                            }
                        }
                    }
                    cursor.close()
                }
            }

        // --- Migration 54→55: Heal transactions whose originalDescription was incorrectly
        //     saved as the post-rename display name instead of the true raw SMS name.
        //     This happens because SmsParser.enrichTransaction overwrites merchantName with
        //     the renamed value, and all savers were using merchantName for originalDescription.
        //     We identify corrupted rows by checking if originalDescription matches a known
        //     MerchantRenameRule's newName — that's a definitive sign it was saved wrong.
        //     We restore the true raw name by using the rule's originalName. ---
        val MIGRATION_54_55 =
            object : Migration(54, 55) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        UPDATE transactions
                        SET originalDescription = (
                            SELECT r.originalName
                            FROM merchant_rename_rules r
                            WHERE LOWER(r.newName) = LOWER(transactions.originalDescription)
                            ORDER BY r.originalName
                            LIMIT 1
                        )
                        WHERE originalDescription IS NOT NULL
                          AND EXISTS (
                            SELECT 1 FROM merchant_rename_rules r
                            WHERE LOWER(r.newName) = LOWER(transactions.originalDescription)
                          )
                        """
                    )
                    Log.i("Migration_54_55", "Healed originalDescription pollution for renamed merchant transactions.")
                }
            }

        // --- Migration 55→56: Add linkedSurplusTxnId and heal over-repaid negative expenses ---
        val MIGRATION_55_56 =
            object : Migration(55, 56) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `linkedSurplusTxnId` INTEGER")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_linkedSurplusTxnId` ON `transactions` (`linkedSurplusTxnId`)")

                    val cursor = db.query("SELECT id, amount, date, accountId, categoryId, description FROM transactions WHERE transactionType = '${TransactionType.DB_EXPENSE}' AND amount < 0")
                    while (cursor.moveToNext()) {
                        val expenseId = cursor.getInt(0)
                        val negativeAmount = cursor.getDouble(1)
                        val date = cursor.getLong(2)
                        val accountId = cursor.getInt(3)
                        val categoryId = if (!cursor.isNull(4)) cursor.getInt(4) else null
                        val desc = cursor.getString(5) ?: "Expense"
                        val surplus = kotlin.math.abs(negativeAmount)

                        // 1. Reset expense amount to 0.0
                        db.execSQL("UPDATE transactions SET amount = 0.0 WHERE id = ?", arrayOf(expenseId))

                        // 2. Check for linked reimbursement child
                        val rCursor = db.query("SELECT id, description, accountId, categoryId, date FROM transactions WHERE parentReimbursementId = ? LIMIT 1", arrayOf(expenseId))
                        val childId = if (rCursor.moveToNext()) rCursor.getInt(0) else null
                        val childDesc = if (childId != null) rCursor.getString(1) ?: desc else desc
                        val childAccId = if (childId != null) rCursor.getInt(2) else accountId
                        val childCatId = if (childId != null && !rCursor.isNull(3)) rCursor.getInt(3) else categoryId
                        val childDate = if (childId != null) rCursor.getLong(4) else date
                        rCursor.close()

                        // 3. Insert surplus active income transaction
                        db.execSQL(
                            """
                            INSERT INTO transactions (description, amount, date, accountId, categoryId, transactionType, source, isExcluded, isSplit, needsReview, mergeDismissed, status, notes)
                            VALUES (?, ?, ?, ?, ?, '${TransactionType.DB_INCOME}', 'Surplus Allocation', 0, 0, 0, 0, 'CONFIRMED', ?)
                            """,
                            arrayOf(
                                "$childDesc (Surplus)",
                                surplus,
                                childDate,
                                childAccId,
                                childCatId,
                                "Surplus from repayment for $desc",
                            ),
                        )

                        val sCursor = db.query("SELECT last_insert_rowid()")
                        if (sCursor.moveToNext()) {
                            val surplusTxnId = sCursor.getInt(0)
                            if (childId != null) {
                                db.execSQL("UPDATE transactions SET linkedSurplusTxnId = ? WHERE id = ?", arrayOf(surplusTxnId, childId))
                            }
                        }
                        sCursor.close()
                    }
                    cursor.close()
                    Log.i("Migration_55_56", "Added linkedSurplusTxnId and healed over-repaid expenses.")
                }
            }

        // --- Migration 56→57: Eliminate Duplicate SMS Capture with UNIQUE index on sourceSmsHash ---
        val MIGRATION_56_57 =
            object : Migration(56, 57) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // Heal existing duplicate sourceSmsHash rows before index creation
                    db.execSQL(
                        """
                        UPDATE transactions 
                        SET sourceSmsHash = NULL 
                        WHERE id NOT IN (
                            SELECT MIN(id) 
                            FROM transactions 
                            WHERE sourceSmsHash IS NOT NULL 
                            GROUP BY sourceSmsHash
                        ) AND sourceSmsHash IS NOT NULL
                        """,
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_sourceSmsHash` ON `transactions` (`sourceSmsHash`)")
                    Log.i("Migration_56_57", "Created UNIQUE index on sourceSmsHash after healing existing duplicate rows.")
                }
            }

        // --- Migration 57→58: Synchronize transaction descriptions with merchant_rename_rules ---
        val MIGRATION_57_58 =
            object : Migration(57, 58) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        UPDATE transactions
                        SET description = (
                            SELECT r.newName FROM merchant_rename_rules r
                            WHERE LOWER(r.originalName) = LOWER(transactions.originalDescription)
                            LIMIT 1
                        )
                        WHERE originalDescription IS NOT NULL
                          AND description = originalDescription
                          AND EXISTS (
                              SELECT 1 FROM merchant_rename_rules r
                              WHERE LOWER(r.originalName) = LOWER(transactions.originalDescription)
                          )
                        """
                    )
                    Log.i("Migration_57_58", "Synchronized transaction descriptions with merchant rename rules.")
                }
            }

        // --- Migration 58→59: Add creditLimit and billingCycleDay to accounts table ---
        val MIGRATION_58_59 =
            object : Migration(58, 59) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE accounts ADD COLUMN creditLimit REAL DEFAULT NULL")
                    db.execSQL("ALTER TABLE accounts ADD COLUMN billingCycleDay INTEGER DEFAULT NULL")
                    Log.i("Migration_58_59", "Added creditLimit and billingCycleDay columns to accounts table.")
                }
            }

        // --- Migration 59→60: Add displayOrder to accounts table for custom account ordering ---
        val MIGRATION_59_60 =
            object : Migration(59, 60) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE accounts ADD COLUMN displayOrder INTEGER NOT NULL DEFAULT 0")
                    Log.i("Migration_59_60", "Added displayOrder column to accounts table.")
                }
            }

        /** Every Room migration, in order. The single source for getInstance() and the migration tests. */
        internal val ALL_MIGRATIONS: Array<Migration> =
            arrayOf(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
                MIGRATION_13_14,
                MIGRATION_14_15,
                MIGRATION_15_16,
                MIGRATION_16_17,
                MIGRATION_17_18,
                MIGRATION_18_19,
                MIGRATION_19_20,
                MIGRATION_20_21,
                MIGRATION_21_22,
                MIGRATION_22_23,
                MIGRATION_23_24,
                MIGRATION_24_25,
                MIGRATION_25_26,
                MIGRATION_26_27,
                MIGRATION_27_28,
                MIGRATION_28_29,
                MIGRATION_29_30,
                MIGRATION_30_31,
                MIGRATION_31_32,
                MIGRATION_32_33,
                MIGRATION_33_34,
                MIGRATION_34_35,
                MIGRATION_35_36,
                MIGRATION_36_37,
                MIGRATION_37_38,
                MIGRATION_38_39,
                MIGRATION_39_40,
                MIGRATION_40_41,
                MIGRATION_40_42,
                MIGRATION_41_42,
                MIGRATION_42_43,
                MIGRATION_43_44,
                MIGRATION_44_45,
                MIGRATION_45_46,
                MIGRATION_46_47,
                MIGRATION_47_48,
                MIGRATION_48_49,
                MIGRATION_49_50,
                MIGRATION_50_51,
                MIGRATION_51_52,
                MIGRATION_52_53,
                MIGRATION_53_54,
                MIGRATION_54_55,
                MIGRATION_55_56,
                MIGRATION_56_57,
                MIGRATION_57_58,
                MIGRATION_58_59,
                MIGRATION_59_60,
            )

        @androidx.annotation.VisibleForTesting
        fun setTestInstance(database: AppDatabase) {
            INSTANCE = database
        }

        @androidx.annotation.VisibleForTesting
        internal fun resetInstanceForTest() {
            INSTANCE = null
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                // Re-read inside the lock: callers that queued on the monitor while the first
                // caller was building must reuse its instance instead of building their own.
                INSTANCE ?: run {
                    // Load libsqlcipher.so here too: a restricted-mode backup process never runs MainApplication.onCreate.
                    SqlCipherLibraryLoader.ensureLoaded()
                    val securityManager = SecurityManager(context)
                    val passphrase = securityManager.getPassphrase()
                    val factory = SupportOpenHelperFactory(passphrase)

                    val instance =
                        Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "finance_database")
                            .openHelperFactory(factory)
                            .addMigrations(*ALL_MIGRATIONS)
                            .addCallback(DatabaseCallback(context))
                            .build()
                    INSTANCE = instance
                    instance
                }
            }
        }

        private class DatabaseCallback(private val context: Context) : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                val dispatcherProvider = io.pm.finlight.di.ServiceLocator.provideDispatcherProvider(context)
                CoroutineScope(dispatcherProvider.io).launch {
                    val database = getInstance(context)
                    database.accountDao().insert(Account(id = 1, name = "Cash Spends", type = "Cash"))
                }
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                val dispatcherProvider = io.pm.finlight.di.ServiceLocator.provideDispatcherProvider(context)
                CoroutineScope(dispatcherProvider.io).launch {
                    val database = getInstance(context)
                    val smsRuleSettingsRepository = io.pm.finlight.di.ServiceLocator.provideSmsRuleSettingsRepository(context)

                    val categoryDao = database.categoryDao()
                    val categoryCount = categoryDao.getCategoryCount()
                    if (categoryCount == 0) {
                        Log.w("DatabaseCallback", "Categories table is empty. Repopulating default categories.")
                        categoryDao.insertAllIgnore(CategoryIconHelper.predefinedCategories)
                    }

                    val ignoreRuleDao = database.ignoreRuleDao()
                    // --- FIX: Include type in checksum calculation ---
                    // This ensures that if a rule is moved from BODY to SENDER (or vice versa),
                    // the checksum changes and the DB is updated.
                    val liveChecksum = DEFAULT_IGNORE_PHRASES.joinToString { "${it.pattern}|${it.type}" }.hashCode()
                    val storedChecksum = smsRuleSettingsRepository.getIgnoreRulesChecksum()

                    Log.d("DatabaseCallback", "Checking ignore rules... Live: $liveChecksum, Stored: $storedChecksum")

                    if (liveChecksum != storedChecksum) {
                        Log.w("DatabaseCallback", "Ignore rule checksum mismatch. Syncing default rules...")
                        try {
                            ignoreRuleDao.deleteDefaultRules()
                            ignoreRuleDao.insertAll(DEFAULT_IGNORE_PHRASES)
                            smsRuleSettingsRepository.saveIgnoreRulesChecksum(liveChecksum)
                            Log.i("DatabaseCallback", "Default ignore rules synced successfully.")
                        } catch (e: Exception) {
                            Log.e("DatabaseCallback", "Failed to sync ignore rules", e)
                        }
                    } else {
                        Log.d("DatabaseCallback", "Ignore rules are up to date.")
                    }

                    repairCategoryIcons(database)
                }
            }

            private suspend fun repairCategoryIcons(db: AppDatabase) {
                val categoryDao = db.categoryDao()
                val allCategories = categoryDao.getAllCategoriesSnapshot()
                val usedColorKeys = allCategories.mapNotNull { it.colorKey }.toMutableList()

                val categoriesToFix = allCategories.filter { it.iconKey == "category" }

                if (categoriesToFix.isNotEmpty()) {
                    Log.d("DatabaseCallback", "Found ${categoriesToFix.size} categories with legacy icons. Repairing...")
                    val fixedCategories =
                        categoriesToFix.map { categoryToFix ->
                            val nextColor = CategoryIconHelper.getNextAvailableColor(usedColorKeys)
                            usedColorKeys.add(nextColor)
                            categoryToFix.copy(
                                iconKey = "letter_default",
                                colorKey = nextColor,
                            )
                        }
                    categoryDao.updateAll(fixedCategories)
                    Log.d("DatabaseCallback", "Successfully repaired ${fixedCategories.size} category icons.")
                }
            }
        }
    }
}
