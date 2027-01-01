// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/data/DataExportService.kt
// REASON: FIX (Issue #324) - Resolved audit findings by enforcing foreign key
// compliant deletion/insertion ordering, enclosing database restoration in a
// Room transaction, safeguarding stream lifecycle and file descriptors,
// synchronizing import with snapshotMutex, and centralizing snapshot file paths.
// =================================================================================
package io.pm.finlight.data

import android.content.Context
import android.net.Uri
import androidx.annotation.VisibleForTesting
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionImage
import io.pm.finlight.data.db.AppDatabase
import androidx.room.withTransaction
import io.pm.finlight.data.model.AppDataBackup
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.FormatUtils
import io.pm.finlight.utils.SecureLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.collections.forEach

@OptIn(ExperimentalSerializationApi::class)
object DataExportService {
    const val SNAPSHOT_FILE_NAME = "backup_snapshot.gz"

    /** Category marker written on Finlight CSV split parent rows. */
    const val SPLIT_PARENT_CATEGORY: String = "Split Transaction"

    private val snapshotMutex = Mutex()
    private val json =
        Json {
            prettyPrint = true
            isLenient = true
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

    /** Prefix of restored snapshots that could not be imported and were preserved instead of deleted. */
    const val UNIMPORTED_SNAPSHOT_PREFIX = "backup_snapshot_unimported_"

    /** Result of [importSnapshotOnFirstLaunch]; [completesFirstLaunch] tells SplashScreen whether first launch is over. */
    enum class FirstLaunchSnapshotOutcome(val completesFirstLaunch: Boolean) {
        /** Nothing awaits import: no snapshot, first launch already complete, or an undecodable snapshot was deleted. */
        NO_SNAPSHOT(true),

        /** Import succeeded; the snapshot was deleted. */
        RESTORED(true),

        /** The snapshot is kept and protected; a first-launch check in a later process decides. */
        RETRY_LATER(false),

        /** The restored payload could not be imported safely and was preserved as backup_snapshot_unimported_<ms>.gz. */
        SET_ASIDE(true),

        /** The set-aside rename failed; the snapshot is kept and protected and the next first-launch check tries again. */
        SET_ASIDE_FAILED(false),
    }

    /**
     * True once a first-launch import attempt has finished with a failure in this process; the one automatic retry must
     * happen in a later process. Read and written only while holding [snapshotMutex].
     */
    private var importFailedInThisProcess = false

    /** Test seam for the set-aside rename only (commitTempSnapshot keeps calling File.renameTo directly). */
    private val defaultSnapshotRenamer: (from: File, to: File) -> Boolean = { from, to -> from.renameTo(to) }

    @VisibleForTesting
    internal var snapshotRenamer: (from: File, to: File) -> Boolean = defaultSnapshotRenamer

    /** Restores [importFailedInThisProcess] and the default [snapshotRenamer]; simulates a new process in tests. */
    @VisibleForTesting
    internal fun resetProcessStateForTest() {
        importFailedInThisProcess = false
        snapshotRenamer = defaultSnapshotRenamer
    }

    fun getSnapshotFile(context: Context): File = File(context.filesDir, SNAPSHOT_FILE_NAME)

    suspend fun createBackupSnapshot(context: Context): Boolean {
        return snapshotMutex.withLock {
            val dispatcherProvider = ServiceLocator.provideDispatcherProvider(context)
            withContext(dispatcherProvider.io) {
                val snapshotFile = getSnapshotFile(context)
                val tempFile = File(context.filesDir, "$SNAPSHOT_FILE_NAME.tmp")
                try {
                    if (isRestorePending(context)) {
                        SecureLog.i("DataExportService", "Restored snapshot is awaiting import; skipping snapshot refresh.")
                        return@withContext false
                    }
                    writeBackupDataToTemp(context, tempFile)
                    commitTempSnapshot(tempFile, snapshotFile)
                } catch (e: CancellationException) {
                    safeDelete(tempFile)
                    throw e
                } catch (e: Exception) {
                    SecureLog.e("DataExportService", "Failed to create compressed backup snapshot", e)
                    safeDelete(tempFile)
                    false
                }
            }
        }
    }

    private suspend fun writeBackupDataToTemp(
        context: Context,
        tempFile: File,
    ) {
        val finalBackupData = buildBackupData(context)
        GZIPOutputStream(FileOutputStream(tempFile).buffered()).use { gzip ->
            json.encodeToStream(finalBackupData, gzip)
        }
    }

    private fun commitTempSnapshot(
        tempFile: File,
        snapshotFile: File,
    ): Boolean {
        if (tempFile.renameTo(snapshotFile)) {
            return true
        }
        if (snapshotFile.exists() && !safeDelete(snapshotFile)) {
            safeDelete(tempFile)
            return false
        }
        if (!tempFile.renameTo(snapshotFile)) {
            safeDelete(tempFile)
            return false
        }
        return true
    }

    suspend fun restoreFromBackupSnapshot(context: Context): Boolean {
        return snapshotMutex.withLock {
            val dispatcherProvider = ServiceLocator.provideDispatcherProvider(context)
            withContext(dispatcherProvider.io) {
                restoreSnapshotLocked(context)
            }
        }
    }

    /** Imports backup_snapshot.gz and, on success, durably ends the pending restore. Caller must hold [snapshotMutex]. */
    private suspend fun restoreSnapshotLocked(context: Context): Boolean {
        val snapshotFile = getSnapshotFile(context)
        if (!snapshotFile.exists()) {
            SecureLog.d("DataExportService", "No backup snapshot found. Proceeding with normal startup.")
            return false // No snapshot to restore
        }

        SecureLog.d("DataExportService", "Backup snapshot found. Starting restore process.")
        return try {
            val backupData = readBackupFromSnapshot(snapshotFile)
            val success = restoreBackupData(context, backupData)
            handleSnapshotPostRestore(snapshotFile, success)
            if (success) endPendingRestore(context)
            success
        } catch (e: CancellationException) {
            throw e
        } catch (e: SerializationException) {
            SecureLog.e(
                "DataExportService",
                "Failed to restore from backup snapshot (${e::class.simpleName})",
            )
            safeDelete(snapshotFile)
            false
        } catch (e: Exception) {
            SecureLog.e("DataExportService", "Failed to restore from backup snapshot", e)
            safeDelete(snapshotFile)
            false
        }
    }

    /**
     * True while a restored backup_snapshot.gz is waiting for SplashScreen to import it: the file exists and first launch
     * has not completed. Caller must hold [snapshotMutex].
     */
    private suspend fun isRestorePending(context: Context): Boolean =
        getSnapshotFile(context).exists() &&
            !ServiceLocator.provideFirstLaunchSettingsRepository(context).getIsFirstLaunchComplete().first()

    /**
     * Runs the first-launch snapshot import policy. Called by SplashScreen only while first launch is incomplete.
     * Holds [snapshotMutex] for the whole policy and, once it has the lock, finishes even if the caller is cancelled:
     * an overlapping call waits for the running import to finish and then decides from the state it left.
     */
    suspend fun importSnapshotOnFirstLaunch(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
    ): FirstLaunchSnapshotOutcome {
        val appContext = context.applicationContext // the import may outlive the activity that started it
        return snapshotMutex.withLock {
            withContext(NonCancellable + ServiceLocator.provideDispatcherProvider(appContext).io) {
                runFirstLaunchImport(appContext, nowMillis)
            }
        }
    }

    /** The first-launch import policy steps. Caller must hold [snapshotMutex]. Never throws an Exception. */
    private suspend fun runFirstLaunchImport(
        context: Context,
        nowMillis: Long,
    ): FirstLaunchSnapshotOutcome {
        return try {
            when {
                !isRestorePending(context) -> {
                    endPendingRestore(context)
                    FirstLaunchSnapshotOutcome.NO_SNAPSHOT
                }
                importFailedInThisProcess -> FirstLaunchSnapshotOutcome.RETRY_LATER
                else -> importPendingSnapshot(context, nowMillis)
            }
        } catch (e: Exception) {
            // No CancellationException rethrow: under NonCancellable the caller's cancellation cannot arrive here.
            SecureLog.e("DataExportService", "First-launch snapshot check failed", e)
            FirstLaunchSnapshotOutcome.RETRY_LATER
        }
    }

    /** Policy steps 3-7 for a pending snapshot. Caller must hold [snapshotMutex]. */
    private suspend fun importPendingSnapshot(
        context: Context,
        nowMillis: Long,
    ): FirstLaunchSnapshotOutcome {
        val priorAttempt = ServiceLocator.provideFirstLaunchSettingsRepository(context).getSnapshotImportAttempted().first()
        if (priorAttempt && hasTransactions(context)) {
            return setAsideOutcome(context, nowMillis)
        }
        if (!markImportAttemptStarted(context)) {
            return FirstLaunchSnapshotOutcome.RETRY_LATER
        }
        if (restoreSnapshotLocked(context)) {
            return FirstLaunchSnapshotOutcome.RESTORED
        }
        if (!getSnapshotFile(context).exists()) {
            endPendingRestore(context)
            return FirstLaunchSnapshotOutcome.NO_SNAPSHOT
        }
        importFailedInThisProcess = true
        return if (priorAttempt) setAsideOutcome(context, nowMillis) else FirstLaunchSnapshotOutcome.RETRY_LATER
    }

    private suspend fun hasTransactions(context: Context): Boolean =
        AppDatabase.getInstance(context).transactionQueryDao().getAllTransactionsSimple().first().isNotEmpty()

    private suspend fun setAsideOutcome(
        context: Context,
        nowMillis: Long,
    ): FirstLaunchSnapshotOutcome =
        if (setAsideUnimportedSnapshot(context, nowMillis)) {
            FirstLaunchSnapshotOutcome.SET_ASIDE
        } else {
            FirstLaunchSnapshotOutcome.SET_ASIDE_FAILED
        }

    /** Persists the attempt record before an import. Returns false (logged, no throw) when it cannot be written. */
    private suspend fun markImportAttemptStarted(context: Context): Boolean =
        try {
            ServiceLocator.provideFirstLaunchSettingsRepository(context).setSnapshotImportAttempted(true)
            true
        } catch (e: Exception) {
            SecureLog.w("DataExportService", "Failed to record snapshot import attempt", e)
            false
        }

    /**
     * Persists that the pending restore is over: first-launch completion, then, only if that succeeded, the attempt
     * record clear. Runs in NonCancellable, each write in its own try. Never throws an Exception.
     */
    private suspend fun endPendingRestore(context: Context) {
        withContext(NonCancellable) {
            val repository = ServiceLocator.provideFirstLaunchSettingsRepository(context)
            try {
                repository.setFirstLaunchComplete()
            } catch (e: Exception) {
                SecureLog.w("DataExportService", "Failed to persist first-launch completion", e)
                return@withContext
            }
            try {
                repository.setSnapshotImportAttempted(false)
            } catch (e: Exception) {
                SecureLog.w("DataExportService", "Failed to clear snapshot import marker", e)
            }
        }
    }

    /**
     * Renames backup_snapshot.gz to the first free "$UNIMPORTED_SNAPSHOT_PREFIX<nowMillis>[_n].gz" in filesDir, then ends
     * the pending restore. Returns true when the rename succeeded, false when backup_snapshot.gz and the marker were left
     * untouched. Caller must hold [snapshotMutex]. Never throws an Exception.
     */
    private suspend fun setAsideUnimportedSnapshot(
        context: Context,
        nowMillis: Long,
    ): Boolean {
        val target =
            generateSequence(0) { it + 1 }
                .map { index ->
                    val suffix = if (index == 0) "" else "_$index"
                    File(context.filesDir, "$UNIMPORTED_SNAPSHOT_PREFIX$nowMillis$suffix.gz")
                }
                .first { !it.exists() }
        val renamed =
            try {
                snapshotRenamer(getSnapshotFile(context), target)
            } catch (e: Exception) {
                SecureLog.e("DataExportService", "Failed to set aside unimported snapshot", e)
                false
            }
        if (!renamed) return false
        SecureLog.i("DataExportService", "Restored snapshot could not be imported; preserved it under a new name.")
        endPendingRestore(context)
        return true
    }

    private fun readBackupFromSnapshot(snapshotFile: File): AppDataBackup {
        return GZIPInputStream(FileInputStream(snapshotFile).buffered()).use { gzipStream ->
            json.decodeFromStream<AppDataBackup>(gzipStream)
        }
    }

    private fun handleSnapshotPostRestore(
        snapshotFile: File,
        success: Boolean,
    ) {
        if (!success) {
            SecureLog.e("DataExportService", "Restore failed during data import phase.")
            return
        }
        if (safeDelete(snapshotFile)) {
            SecureLog.d("DataExportService", "Restore successful. Snapshot file deleted.")
        } else {
            SecureLog.w("DataExportService", "Restore successful, but failed to delete snapshot file.")
        }
    }

    private fun safeDelete(file: File): Boolean {
        if (!file.exists()) {
            return true
        }
        val deleted = file.delete()
        if (!deleted) {
            SecureLog.w("DataExportService", "Failed to delete file: ${file.path}")
        }
        return deleted
    }

    fun getCsvTemplateString(): String {
        return "Id,ParentId,Date,Description,Amount,Type,Category,Account,Notes,IsExcluded,Tags\n"
    }

    internal suspend fun buildBackupData(context: Context): AppDataBackup {
        val db = AppDatabase.getInstance(context)

        // Every Room read runs in one transaction so the backup is a single consistent snapshot: a
        // concurrent write can't land between a parent table and its child tables and leave orphans.
        val backupData =
            db.withTransaction {
                AppDataBackup(
                    transactions = db.transactionQueryDao().getAllTransactionsSimple().first(),
                    accounts = db.accountDao().getAllAccountsSnapshot(),
                    categories = db.categoryDao().getAllCategoriesSnapshot(),
                    budgets = db.budgetDao().getAllBudgets().first(),
                    merchantMappings = db.merchantMappingDao().getAllMappings().first(),
                    splitTransactions = db.splitTransactionDao().getAllSplits().first(),
                    // --- Phase 1: Export Core Parsing Intelligence ---
                    customSmsRules = db.customSmsRuleDao().getAllRulesList(),
                    merchantRenameRules = db.merchantRenameRuleDao().getAllRulesList(),
                    merchantCategoryMappings = db.merchantCategoryMappingDao().getAll(),
                    ignoreRules = db.ignoreRuleDao().getAllList(),
                    smsParseTemplates = db.smsParseTemplateDao().getAllTemplates(),
                    // --- Phase 2: Export Remaining App Intelligence ---
                    tags = db.tagDao().getAllTagsList(),
                    transactionTagCrossRefs = db.transactionQueryDao().getAllCrossRefs(),
                    goals = db.goalDao().getAll(),
                    goalContributions = db.goalContributionDao().getAll(),
                    goalTransactionLinks = db.goalTransactionLinkDao().getAll(),
                    trips = db.tripDao().getAll(),
                    accountAliases = db.accountAliasDao().getAll(),
                    transactionImages = db.transactionQueryDao().getAllImages(),
                    // --- Phase 3: Export App-Learned Recurring Patterns & Rules ---
                    recurringPatterns = db.recurringPatternDao().getAllPatterns(),
                    recurringTransactions = db.recurringTransactionDao().getAllRulesList(),
                    // --- Phase 5: Export SMS Lifecycle & Merge History ---
                    deletedSmsHashes = db.deletedSmsHashDao().getAll(),
                    mergeRecords = db.mergeRecordDao().getAll(),
                )
            }

        // --- Phase 4 & 6: Export User Profile, Budgets, & Preferences ---
        val prefs =
            try {
                context.financeSettingsDataStore.data.first()
            } catch (e: Exception) {
                null
            }
        val userName = prefs?.get(stringPreferencesKey("user_name"))
        val homeCurrency = prefs?.get(stringPreferencesKey("home_currency_code"))
        val overallBudgets = mutableMapOf<String, Float>()
        prefs?.asMap()?.forEach { (key, value) ->
            if (key.name.startsWith("overall_budget_") && value is Float) {
                val yearMonth = key.name.removePrefix("overall_budget_")
                overallBudgets[yearMonth] = value
            }
        }
        val calendar = Calendar.getInstance()
        val currentMonthKey = String.format(Locale.ROOT, "%d_%02d", calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1)
        val currentBudget = overallBudgets[currentMonthKey] ?: overallBudgets.entries.maxByOrNull { it.key }?.value

        val selectedAppTheme = prefs?.get(stringPreferencesKey("selected_app_theme"))
        val dashboardCardOrder = prefs?.get(stringPreferencesKey("dashboard_card_order"))
        val dashboardVisibleCards = prefs?.get(stringPreferencesKey("dashboard_visible_cards"))
        val travelModeSettings = prefs?.get(stringPreferencesKey("travel_mode_settings"))
        val smsScanStartDate = prefs?.get(longPreferencesKey("sms_scan_start_date"))
        val dismissedMergeSuggestions = prefs?.get(stringSetPreferencesKey("dismissed_merge_suggestions")) ?: emptySet()
        val excludedIncomeMonths = prefs?.get(stringSetPreferencesKey("excluded_income_months")) ?: emptySet()
        val excludedExpenseMonths = prefs?.get(stringSetPreferencesKey("excluded_expense_months")) ?: emptySet()
        val appLockEnabled = prefs?.get(booleanPreferencesKey("app_lock_enabled"))
        val privacyModeEnabled = prefs?.get(booleanPreferencesKey("privacy_mode_enabled"))
        val simulatorPrivacyModeEnabled = prefs?.get(booleanPreferencesKey("simulator_privacy_mode_enabled"))
        val recurringTransactionsEnabled = prefs?.get(booleanPreferencesKey("recurring_transactions_enabled"))
        val goalIncomeThreshold = prefs?.get(intPreferencesKey("goal_income_threshold"))
        val goalNudgesEnabled = prefs?.get(booleanPreferencesKey("goal_nudges_enabled"))
        val googleDriveBackupEnabled = prefs?.get(booleanPreferencesKey("google_drive_backup_enabled"))
        val autoBackupEnabled = prefs?.get(booleanPreferencesKey("auto_backup_enabled"))
        val autoBackupNotificationEnabled = prefs?.get(booleanPreferencesKey("auto_backup_notification_enabled"))

        val dailyReportEnabled = prefs?.get(booleanPreferencesKey("daily_report_enabled"))
        val dailyReportHour = prefs?.get(intPreferencesKey("daily_report_hour"))
        val dailyReportMinute = prefs?.get(intPreferencesKey("daily_report_minute"))
        val weeklySummaryEnabled = prefs?.get(booleanPreferencesKey("weekly_summary_enabled"))
        val weeklyReportDay = prefs?.get(intPreferencesKey("weekly_report_day"))
        val weeklyReportHour = prefs?.get(intPreferencesKey("weekly_report_hour"))
        val weeklyReportMinute = prefs?.get(intPreferencesKey("weekly_report_minute"))
        val monthlySummaryEnabled = prefs?.get(booleanPreferencesKey("monthly_summary_enabled"))
        val monthlyReportDay = prefs?.get(intPreferencesKey("monthly_report_day"))
        val monthlyReportHour = prefs?.get(intPreferencesKey("monthly_report_hour"))
        val monthlyReportMinute = prefs?.get(intPreferencesKey("monthly_report_minute"))
        val autocaptureNotificationEnabled = prefs?.get(booleanPreferencesKey("autocapture_notification_enabled"))
        val unknownTransactionPopupEnabled = prefs?.get(booleanPreferencesKey("unknown_transaction_popup_enabled"))
        val smsIngestionEnabled = prefs?.get(booleanPreferencesKey("sms_ingestion_enabled"))

        val profilePictureUri = prefs?.get(stringPreferencesKey("profile_picture_uri"))
        val profilePictureBase64 =
            if (profilePictureUri != null) {
                try {
                    val picFile = File(profilePictureUri)
                    if (picFile.exists() && picFile.length() in 1..(5 * 1024 * 1024)) {
                        Base64.encodeToString(picFile.readBytes(), Base64.NO_WRAP)
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    SecureLog.w("DataExportService", "Failed to encode profile picture", e)
                    null
                }
            } else {
                null
            }

        return backupData.copy(
            userName = userName,
            homeCurrency = homeCurrency,
            overallBudget = currentBudget,
            overallBudgets = overallBudgets,
            selectedAppTheme = selectedAppTheme,
            dashboardCardOrder = dashboardCardOrder,
            dashboardVisibleCards = dashboardVisibleCards,
            travelModeSettings = travelModeSettings,
            smsScanStartDate = smsScanStartDate,
            dismissedMergeSuggestions = dismissedMergeSuggestions,
            excludedIncomeMonths = excludedIncomeMonths,
            excludedExpenseMonths = excludedExpenseMonths,
            appLockEnabled = appLockEnabled,
            privacyModeEnabled = privacyModeEnabled,
            simulatorPrivacyModeEnabled = simulatorPrivacyModeEnabled,
            recurringTransactionsEnabled = recurringTransactionsEnabled,
            goalIncomeThreshold = goalIncomeThreshold,
            goalNudgesEnabled = goalNudgesEnabled,
            googleDriveBackupEnabled = googleDriveBackupEnabled,
            autoBackupEnabled = autoBackupEnabled,
            autoBackupNotificationEnabled = autoBackupNotificationEnabled,
            dailyReportEnabled = dailyReportEnabled,
            dailyReportHour = dailyReportHour,
            dailyReportMinute = dailyReportMinute,
            weeklySummaryEnabled = weeklySummaryEnabled,
            weeklyReportDay = weeklyReportDay,
            weeklyReportHour = weeklyReportHour,
            weeklyReportMinute = weeklyReportMinute,
            monthlySummaryEnabled = monthlySummaryEnabled,
            monthlyReportDay = monthlyReportDay,
            monthlyReportHour = monthlyReportHour,
            monthlyReportMinute = monthlyReportMinute,
            autocaptureNotificationEnabled = autocaptureNotificationEnabled,
            unknownTransactionPopupEnabled = unknownTransactionPopupEnabled,
            smsIngestionEnabled = smsIngestionEnabled,
            profilePictureBase64 = profilePictureBase64,
        )
    }

    suspend fun exportToJson(
        context: Context,
        outputStream: OutputStream,
    ): Boolean {
        val dispatcherProvider = ServiceLocator.provideDispatcherProvider(context)
        return withContext(dispatcherProvider.io) {
            try {
                val finalBackupData = buildBackupData(context)
                outputStream.buffered().use { bos ->
                    json.encodeToStream(finalBackupData, bos)
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SecureLog.e("DataExportService", "Error exporting to JSON stream", e)
                false
            }
        }
    }

    suspend fun exportToJsonString(context: Context): String? {
        val dispatcherProvider = ServiceLocator.provideDispatcherProvider(context)
        return withContext(dispatcherProvider.io) {
            try {
                val finalBackupData = buildBackupData(context)
                json.encodeToString(finalBackupData)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SecureLog.e("DataExportService", "Error exporting to JSON", e)
                null
            }
        }
    }

    suspend fun importDataFromJson(
        context: Context,
        uri: Uri,
    ): Boolean {
        return snapshotMutex.withLock {
            val dispatcherProvider = ServiceLocator.provideDispatcherProvider(context)
            withContext(dispatcherProvider.io) {
                try {
                    val inputStream = context.contentResolver.openInputStream(uri)
                    if (inputStream == null) {
                        SecureLog.e("DataExportService", "Failed to open InputStream from URI.")
                        return@withContext false
                    }
                    val backupData =
                        inputStream.buffered().use { stream ->
                            json.decodeFromStream<AppDataBackup>(stream)
                        }

                    restoreBackupData(context, backupData)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SerializationException) {
                    SecureLog.e(
                        "DataExportService",
                        "Error importing from JSON URI (${e::class.simpleName})",
                    )
                    false
                } catch (e: Exception) {
                    SecureLog.e("DataExportService", "Error importing from JSON URI", e)
                    false
                }
            }
        }
    }

    private suspend fun restoreBackupData(
        context: Context,
        backupData: AppDataBackup,
    ): Boolean {
        return try {
            // Resolve attachment files before entering db.withTransaction to avoid holding SQLite write locks during disk I/O
            val restorableImages = resolveRestorableTransactionImages(context, backupData.transactionImages)
            val db = AppDatabase.getInstance(context)
            db.withTransaction {
                clearDatabase(db)
                insertBackupEntities(db, backupData, restorableImages)
            }
            restorePreferences(context, backupData)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SecureLog.e("DataExportService", "Error restoring backup data into database", e)
            false
        }
    }

    private fun resolveRestorableTransactionImages(
        context: Context,
        images: List<TransactionImage>,
    ): List<TransactionImage> {
        if (images.isEmpty()) return emptyList()
        val attachmentsDir = File(context.filesDir, "attachments")
        val attachmentsCanonicalPrefix =
            try {
                attachmentsDir.canonicalPath + File.separator
            } catch (e: IOException) {
                SecureLog.w("DataExportService", "Failed to resolve canonical attachments directory", e)
                return emptyList()
            }

        return images.mapNotNull { image ->
            if (image.imageUri.isBlank()) return@mapNotNull null
            try {
                val original = File(image.imageUri)
                if (original.isFile && original.canonicalPath.startsWith(attachmentsCanonicalPrefix)) {
                    image
                } else {
                    val fileName = original.name
                    if (fileName.isBlank() || fileName == "." || fileName == "..") {
                        return@mapNotNull null
                    }
                    val rebased = File(attachmentsDir, fileName)
                    if (rebased.isFile && rebased.canonicalPath.startsWith(attachmentsCanonicalPrefix)) {
                        image.copy(imageUri = rebased.absolutePath)
                    } else {
                        null
                    }
                }
            } catch (e: IOException) {
                SecureLog.w("DataExportService", "Skipping malformed transaction image path during restore", e)
                null
            }
        }
    }

    private suspend fun clearDatabase(db: AppDatabase) {
        // Clear all data in the correct order (respecting foreign keys)
        db.mergeRecordDao().deleteAll()
        db.goalTransactionLinkDao().deleteAll()
        db.goalContributionDao().deleteAll()
        db.splitTransactionDao().deleteAll()
        db.transactionWriteDao().deleteAll() // Deletes transactions, tag cross-refs, and images via cascade
        db.recurringTransactionDao().deleteAll()
        db.tripDao().deleteAll()
        db.goalDao().deleteAll()
        db.accountAliasDao().deleteAll()
        db.tagDao().deleteAll()
        db.accountDao().deleteAll()
        db.categoryDao().deleteAll()
        db.budgetDao().deleteAll()
        db.merchantMappingDao().deleteAll()
        // --- Phase 1: Clear Core Parsing Intelligence Tables ---
        db.customSmsRuleDao().deleteAll()
        db.merchantRenameRuleDao().deleteAll()
        db.merchantCategoryMappingDao().deleteAll()
        db.ignoreRuleDao().deleteAll()
        db.smsParseTemplateDao().deleteAll()
        // --- Phase 3: Clear App-Learned Recurring Patterns ---
        db.recurringPatternDao().deleteAll()
        // --- Phase 5: Clear SMS Lifecycle Deny-List ---
        db.deletedSmsHashDao().deleteAll()
    }

    private suspend fun insertBackupEntities(
        db: AppDatabase,
        backupData: AppDataBackup,
        restorableImages: List<TransactionImage>,
    ) {
        // Base entities (no foreign key dependencies)
        db.accountDao().insertAll(backupData.accounts)
        db.categoryDao().insertAll(backupData.categories)
        db.tagDao().insertAll(backupData.tags)
        db.budgetDao().insertAll(backupData.budgets)
        db.merchantMappingDao().insertAll(backupData.merchantMappings)

        // Entities depending on base entities
        db.accountAliasDao().insertAll(backupData.accountAliases)
        db.recurringTransactionDao().insertAll(backupData.recurringTransactions)
        db.goalDao().insertAll(backupData.goals)
        db.goalContributionDao().insertAll(backupData.goalContributions)
        db.tripDao().insertAll(backupData.trips)
        db.transactionWriteDao().insertAll(backupData.transactions)

        // Entities depending on transactions and tags/goals
        db.splitTransactionDao().insertAll(backupData.splitTransactions)
        db.transactionWriteDao().addTagsToTransaction(backupData.transactionTagCrossRefs)
        db.transactionWriteDao().insertAllImages(restorableImages)
        db.goalTransactionLinkDao().insertAll(backupData.goalTransactionLinks)
        db.mergeRecordDao().insertAll(backupData.mergeRecords)

        // --- Phase 1: Insert Core Parsing Intelligence Data ---
        db.customSmsRuleDao().insertAll(backupData.customSmsRules)
        db.merchantRenameRuleDao().insertAll(backupData.merchantRenameRules)
        db.merchantCategoryMappingDao().insertAll(backupData.merchantCategoryMappings)
        db.ignoreRuleDao().insertAll(backupData.ignoreRules)
        db.smsParseTemplateDao().insertAll(backupData.smsParseTemplates)
        // --- Phase 3: Insert App-Learned Recurring Patterns ---
        backupData.recurringPatterns.forEach { db.recurringPatternDao().insert(it) }

        // --- Phase 5: Insert SMS Lifecycle Deny-List ---
        db.deletedSmsHashDao().insertAll(backupData.deletedSmsHashes)

        // --- Phase 6: Synchronize transaction descriptions with restored rename rules ---
        db.transactionWriteDao().syncDescriptionsWithRenameRules()
    }

    private suspend fun restorePreferences(
        context: Context,
        backupData: AppDataBackup
    ) {
        try {
            context.financeSettingsDataStore.edit { prefs ->
                restoreGeneralPreferences(context, prefs, backupData)
                restoreNotificationAndReportPreferences(prefs, backupData)
                restoreProfilePicture(context, prefs, backupData.profilePictureBase64)
            }
        } catch (e: Exception) {
            SecureLog.e("DataExportService", "Failed to restore user settings preferences", e)
        }
    }

    private fun restoreGeneralPreferences(
        context: Context,
        prefs: MutablePreferences,
        backupData: AppDataBackup,
    ) {
        backupData.userName?.let { name ->
            if (name.isNotBlank()) {
                prefs[stringPreferencesKey("user_name")] = name
            }
        }
        backupData.homeCurrency?.let { currency ->
            if (currency.isNotBlank()) {
                prefs[stringPreferencesKey("home_currency_code")] = currency
            }
        }
        backupData.overallBudgets.forEach { (yearMonth, amount) ->
            prefs[floatPreferencesKey("overall_budget_$yearMonth")] = amount
        }
        if (backupData.overallBudgets.isEmpty() && backupData.overallBudget != null) {
            val cal = Calendar.getInstance()
            val currentKey =
                String.format(
                    Locale.ROOT,
                    "overall_budget_%d_%02d",
                    cal.get(Calendar.YEAR),
                    cal.get(Calendar.MONTH) + 1,
                )
            prefs[floatPreferencesKey(currentKey)] = backupData.overallBudget
        }

        backupData.selectedAppTheme?.let { prefs[stringPreferencesKey("selected_app_theme")] = it }
        backupData.dashboardCardOrder?.let { prefs[stringPreferencesKey("dashboard_card_order")] = it }
        backupData.dashboardVisibleCards?.let { prefs[stringPreferencesKey("dashboard_visible_cards")] = it }
        backupData.travelModeSettings?.let { prefs[stringPreferencesKey("travel_mode_settings")] = it }
        backupData.smsScanStartDate?.let { prefs[longPreferencesKey("sms_scan_start_date")] = it }
        if (backupData.dismissedMergeSuggestions.isNotEmpty()) {
            prefs[stringSetPreferencesKey("dismissed_merge_suggestions")] = backupData.dismissedMergeSuggestions
        }
        if (backupData.excludedIncomeMonths.isNotEmpty()) {
            prefs[stringSetPreferencesKey("excluded_income_months")] = backupData.excludedIncomeMonths
        }
        if (backupData.excludedExpenseMonths.isNotEmpty()) {
            prefs[stringSetPreferencesKey("excluded_expense_months")] = backupData.excludedExpenseMonths
        }
        backupData.appLockEnabled?.let { enabled ->
            prefs[booleanPreferencesKey("app_lock_enabled")] = enabled && canAuthenticateOnDevice(context)
        }
        backupData.privacyModeEnabled?.let { prefs[booleanPreferencesKey("privacy_mode_enabled")] = it }
        backupData.simulatorPrivacyModeEnabled?.let { prefs[booleanPreferencesKey("simulator_privacy_mode_enabled")] = it }
        backupData.recurringTransactionsEnabled?.let { prefs[booleanPreferencesKey("recurring_transactions_enabled")] = it }
        backupData.goalIncomeThreshold?.let { prefs[intPreferencesKey("goal_income_threshold")] = it }
        backupData.goalNudgesEnabled?.let { prefs[booleanPreferencesKey("goal_nudges_enabled")] = it }
    }

    private fun canAuthenticateOnDevice(context: Context): Boolean {
        return try {
            val biometricManager = androidx.biometric.BiometricManager.from(context)
            val authenticators =
                androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
            biometricManager.canAuthenticate(authenticators) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
        } catch (e: Exception) {
            false
        }
    }

    private fun restoreNotificationAndReportPreferences(
        prefs: MutablePreferences,
        backupData: AppDataBackup,
    ) {
        backupData.dailyReportEnabled?.let { prefs[booleanPreferencesKey("daily_report_enabled")] = it }
        backupData.dailyReportHour?.let { prefs[intPreferencesKey("daily_report_hour")] = it }
        backupData.dailyReportMinute?.let { prefs[intPreferencesKey("daily_report_minute")] = it }
        backupData.weeklySummaryEnabled?.let { prefs[booleanPreferencesKey("weekly_summary_enabled")] = it }
        backupData.weeklyReportDay?.let { prefs[intPreferencesKey("weekly_report_day")] = it }
        backupData.weeklyReportHour?.let { prefs[intPreferencesKey("weekly_report_hour")] = it }
        backupData.weeklyReportMinute?.let { prefs[intPreferencesKey("weekly_report_minute")] = it }
        backupData.monthlySummaryEnabled?.let { prefs[booleanPreferencesKey("monthly_summary_enabled")] = it }
        backupData.monthlyReportDay?.let { prefs[intPreferencesKey("monthly_report_day")] = it }
        backupData.monthlyReportHour?.let { prefs[intPreferencesKey("monthly_report_hour")] = it }
        backupData.monthlyReportMinute?.let { prefs[intPreferencesKey("monthly_report_minute")] = it }
        backupData.autocaptureNotificationEnabled?.let { prefs[booleanPreferencesKey("autocapture_notification_enabled")] = it }
        backupData.unknownTransactionPopupEnabled?.let { prefs[booleanPreferencesKey("unknown_transaction_popup_enabled")] = it }
        backupData.smsIngestionEnabled?.let { prefs[booleanPreferencesKey("sms_ingestion_enabled")] = it }
        backupData.googleDriveBackupEnabled?.let { prefs[booleanPreferencesKey("google_drive_backup_enabled")] = it }
        backupData.autoBackupEnabled?.let { prefs[booleanPreferencesKey("auto_backup_enabled")] = it }
        backupData.autoBackupNotificationEnabled?.let { prefs[booleanPreferencesKey("auto_backup_notification_enabled")] = it }
    }

    private fun restoreProfilePicture(
        context: Context,
        prefs: MutablePreferences,
        base64Str: String?,
    ) {
        if (base64Str == null) return
        try {
            val bytes = Base64.decode(base64Str, Base64.DEFAULT)
            val profileDir = File(context.filesDir, "profile")
            if (!profileDir.exists()) profileDir.mkdirs()
            val picFile = File(profileDir, "profile_picture.jpg")
            picFile.writeBytes(bytes)
            prefs[stringPreferencesKey("profile_picture_uri")] = picFile.absolutePath
        } catch (e: Exception) {
            SecureLog.w("DataExportService", "Failed to restore profile picture", e)
        }
    }

    suspend fun exportToCsvString(context: Context): String? {
        val dispatcherProvider = ServiceLocator.provideDispatcherProvider(context)
        return withContext(dispatcherProvider.io) {
            try {
                val db = AppDatabase.getInstance(context)
                val transactionQueryDao = db.transactionQueryDao()
                val splitTransactionDao = db.splitTransactionDao()
                val transactions = transactionQueryDao.getAllTransactions().first()
                val csvBuilder = StringBuilder()

                csvBuilder.append(getCsvTemplateString())

                val dateFormat = FormatUtils.getFormatter("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

                transactions.forEach { details: TransactionDetails ->
                    val transaction = details.transaction
                    val date = dateFormat.format(Date(transaction.date))
                    val description = escapeCsvField(transaction.description)
                    val amount = transaction.amount.toString()
                    val type = transaction.transactionType.name.lowercase()
                    val account = escapeCsvField(details.accountName ?: "N/A")
                    val notes = escapeCsvField(transaction.notes ?: "")
                    val isExcluded = transaction.isExcluded.toString()
                    val tags = transactionQueryDao.getTagsForTransactionSimple(transaction.id)
                    val tagsString = tags.joinToString("|") { it.name }
                    val escapedTags = escapeCsvField(tagsString)

                    if (transaction.isSplit) {
                        val parentRow =
                            listOf(
                                transaction.id.toString(),
                                // ParentId
                                "",
                                date,
                                description,
                                amount,
                                type,
                                // Category for parent
                                SPLIT_PARENT_CATEGORY,
                                account,
                                notes,
                                isExcluded,
                                escapedTags,
                            ).joinToString(",")
                        csvBuilder.appendLine(parentRow)

                        // Now fetch and append its children
                        val splits = splitTransactionDao.getSplitsForParentSimple(transaction.id)
                        splits.forEach { splitDetails ->
                            val split = splitDetails.splitTransaction
                            val splitDescription = escapeCsvField(split.notes ?: splitDetails.categoryName ?: "")
                            val splitAmount = split.amount.toString()
                            val splitCategory = escapeCsvField(splitDetails.categoryName ?: "N/A")

                            // Child rows have no ID of their own in this context, but link to the parent
                            val childRow =
                                listOf(
                                    // Id
                                    "",
                                    // ParentId
                                    transaction.id.toString(),
                                    dateFormat.format(Date(transaction.date)),
                                    splitDescription,
                                    splitAmount,
                                    type,
                                    splitCategory,
                                    account,
                                    escapeCsvField(split.notes ?: ""),
                                    isExcluded,
                                    // <-- THE FIX: Add an empty string for the missing Tags column
                                    "",
                                ).joinToString(",")
                            csvBuilder.appendLine(childRow)
                        }
                    } else {
                        // This is a standard, non-split transaction
                        val category = escapeCsvField(details.categoryName ?: "N/A")
                        val row =
                            listOf(
                                transaction.id.toString(),
                                // ParentId
                                "",
                                date,
                                description,
                                amount,
                                type,
                                category,
                                account,
                                notes,
                                isExcluded,
                                escapedTags,
                            ).joinToString(",")
                        csvBuilder.appendLine(row)
                    }
                }
                csvBuilder.toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SecureLog.e("DataExportService", "Error exporting to CSV", e)
                null
            }
        }
    }

    /** Leading characters that make a spreadsheet evaluate a cell as a formula (CWE-1236). */
    private val CSV_FORMULA_TRIGGERS: Set<Char> = setOf('=', '+', '-', '@', '\t', '\r')

    /**
     * True when [value] is a formula trigger preceded by zero or more `'`: a spreadsheet would read it as a
     * formula, or it already looks neutralised. Covering every apostrophe count keeps export and import exact
     * inverses for any value (`=x`, `'=x`, `''=x`, ...).
     */
    private fun needsFormulaNeutralising(value: String): Boolean = value.trimStart('\'').firstOrNull() in CSV_FORMULA_TRIGGERS

    /**
     * Prefixes a text cell with `'` when it starts with a formula trigger, so a spreadsheet treats it as
     * literal text. A value that already starts with `'` + trigger gets another `'`, which keeps a genuine
     * `'=x` exact through export (`''=x`) and [restoreCsvFormulaField] on import. Spreadsheets usually show the
     * added `'` when the `.csv` is opened.
     */
    private fun neutraliseCsvFormula(field: String): String = if (needsFormulaNeutralising(field)) "'$field" else field

    /**
     * Exact inverse of [neutraliseCsvFormula] for Finlight's CSV import: drops a leading `'` only when the
     * rest of the value is one the exporter would have neutralised (`'=x` to `=x`, `''=x` to `'=x`), so
     * values like `'Tis` or a lone `'` are kept as they are.
     */
    internal fun restoreCsvFormulaField(field: String): String {
        val rest = field.removePrefix("'")
        return if (rest.length < field.length && needsFormulaNeutralising(rest)) rest else field
    }

    /**
     * Decodes one cell of a Finlight CSV row: the exact inverse of [escapeCsvField]. Trims the raw cell; when it is
     * quoted (starts and ends with `"`, length >= 2) strips the outer quotes and turns every `""` into `"`; then
     * applies [restoreCsvFormulaField]. Unquoted cells are not unescaped.
     */
    internal fun decodeCsvField(rawCell: String): String {
        val trimmed = rawCell.trim()
        val isQuoted = trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')
        val unquoted = if (isQuoted) trimmed.substring(1, trimmed.length - 1).replace("\"\"", "\"") else trimmed
        return restoreCsvFormulaField(unquoted)
    }

    private fun escapeCsvField(field: String): String {
        val safe = neutraliseCsvFormula(field)
        if (safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r")) {
            return "\"${safe.replace("\"", "\"\"")}\""
        }
        return safe
    }
}
