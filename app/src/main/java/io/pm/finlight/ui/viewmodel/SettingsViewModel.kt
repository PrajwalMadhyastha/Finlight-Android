// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/viewmodel/SettingsViewModel.kt
//
// REASON: FEATURE (Bulk Import Progress)
// - Added `_totalSmsToScan` and `_processedSmsCount` StateFlows to track import progress.
// - Refactored `startSmsScanAndIdentifyMappings` to process messages in chunks of 100.
// - The function now updates the progress flows after each chunk, allowing the UI
//   to display a determinate progress bar (e.g., "Scanning 300 / 1500").
// - The `finally` block is updated to reset these new state flows.
// =================================================================================
package io.pm.finlight.ui.viewmodel

import android.Manifest
import android.app.Application
import android.app.backup.BackupManager
import android.content.pm.PackageManager
import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.pm.finlight.*
import io.pm.finlight.data.DataExportService
import io.pm.finlight.data.TransactionRunner
import io.pm.finlight.data.health.DatabaseHealthChecker
import io.pm.finlight.data.health.IDatabaseHealthChecker
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.domain.usecase.AutoSaveSmsTransactionUseCase
import io.pm.finlight.ml.MlModelFactory
import io.pm.finlight.ml.SmsClassifier
import io.pm.finlight.ml.SmsEntityExtractor
import io.pm.finlight.ui.theme.AppTheme
import io.pm.finlight.utils.CategoryIconHelper
import io.pm.finlight.utils.CsvRowEdit
import io.pm.finlight.utils.DefaultDispatcherProvider
import io.pm.finlight.utils.DispatcherProvider
import io.pm.finlight.utils.FormatUtils
import io.pm.finlight.utils.IWorkScheduler
import io.pm.finlight.utils.SecureLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.*
import java.util.concurrent.atomic.AtomicLong

sealed class ScanResult {
    data class Success(val count: Int) : ScanResult()

    object Error : ScanResult()
}

class SettingsViewModel(
    application: Application,
    private val settingsRepository: ISettingsRepository,
    private val transactionRepository: ITransactionRepository,
    private val merchantMappingRepository: IMerchantMappingRepository,
    private val accountRepository: IAccountRepository,
    private val categoryRepository: ICategoryRepository,
    private val smsRepository: ISmsRepository,
    private val autoSaveSmsTransactionUseCase: AutoSaveSmsTransactionUseCase,
    private val smsClassifier: SmsClassifier,
    private val tagRepository: ITagRepository,
    private val splitTransactionRepository: ISplitTransactionRepository,
    private val merchantRenameRuleRepository: IMerchantRenameRuleRepository,
    private val merchantCategoryMappingRepository: IMerchantCategoryMappingRepository,
    private val customSmsRuleRepository: ICustomSmsRuleRepository,
    private val ignoreRuleRepository: IIgnoreRuleRepository,
    private val smsParseTemplateProvider: SmsParseTemplateProvider,
    @property:VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal val nerExtractorProvider: () -> SmsEntityExtractor = { MlModelFactory.getNerExtractor(application) },
    private val transactionRunner: TransactionRunner,
    private val databaseHealthChecker: IDatabaseHealthChecker = DatabaseHealthChecker,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
    private val workScheduler: IWorkScheduler = ServiceLocator.provideWorkScheduler(application),
) : AndroidViewModel(application) {
    // Secondary constructor for backward compatibility
    constructor(
        application: Application,
        settingsRepository: ISettingsRepository,
        transactionRepository: ITransactionRepository,
        merchantMappingRepository: IMerchantMappingRepository,
        accountRepository: IAccountRepository,
        categoryRepository: ICategoryRepository,
        smsRepository: ISmsRepository,
        autoSaveSmsTransactionUseCase: AutoSaveSmsTransactionUseCase,
        smsClassifier: SmsClassifier,
        tagRepository: ITagRepository,
        splitTransactionRepository: ISplitTransactionRepository,
        merchantRenameRuleRepository: IMerchantRenameRuleRepository,
        merchantCategoryMappingRepository: IMerchantCategoryMappingRepository,
        customSmsRuleRepository: ICustomSmsRuleRepository,
        ignoreRuleRepository: IIgnoreRuleRepository,
        smsParseTemplateProvider: SmsParseTemplateProvider,
        nerExtractor: SmsEntityExtractor,
        transactionRunner: TransactionRunner,
        databaseHealthChecker: IDatabaseHealthChecker = DatabaseHealthChecker,
        dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
        workScheduler: IWorkScheduler = ServiceLocator.provideWorkScheduler(application),
    ) : this(
        application = application,
        settingsRepository = settingsRepository,
        transactionRepository = transactionRepository,
        merchantMappingRepository = merchantMappingRepository,
        accountRepository = accountRepository,
        categoryRepository = categoryRepository,
        smsRepository = smsRepository,
        autoSaveSmsTransactionUseCase = autoSaveSmsTransactionUseCase,
        smsClassifier = smsClassifier,
        tagRepository = tagRepository,
        splitTransactionRepository = splitTransactionRepository,
        merchantRenameRuleRepository = merchantRenameRuleRepository,
        merchantCategoryMappingRepository = merchantCategoryMappingRepository,
        customSmsRuleRepository = customSmsRuleRepository,
        ignoreRuleRepository = ignoreRuleRepository,
        smsParseTemplateProvider = smsParseTemplateProvider,
        nerExtractorProvider = { nerExtractor },
        transactionRunner = transactionRunner,
        databaseHealthChecker = databaseHealthChecker,
        dispatchers = dispatchers,
        workScheduler = workScheduler,
    )

    private val context = application
    private val backupManager = BackupManager(context)

    private val _uiEvent = Channel<String>(Channel.UNLIMITED)
    val uiEvent = _uiEvent.receiveAsFlow()

    private val _showBackupSuccessDialog = MutableStateFlow(false)
    val showBackupSuccessDialog = _showBackupSuccessDialog.asStateFlow()

    val smsScanStartDate: StateFlow<Long>

    private val _csvValidationReport = MutableStateFlow<CsvValidationReport?>(null)
    val csvValidationReport: StateFlow<CsvValidationReport?> = _csvValidationReport.asStateFlow()

    val dailyReportEnabled: StateFlow<Boolean> =
        settingsRepository.getDailyReportEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false,
        )

    val weeklySummaryEnabled: StateFlow<Boolean> =
        settingsRepository.getWeeklySummaryEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true,
        )

    val monthlySummaryEnabled: StateFlow<Boolean> =
        settingsRepository.getMonthlySummaryEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true,
        )

    val appLockEnabled: StateFlow<Boolean?> =
        settingsRepository.getAppLockEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null,
        )

    val isSmsIngestionEnabled: StateFlow<Boolean?> =
        settingsRepository.getSmsIngestionEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null,
        )

    val unknownTransactionPopupEnabled: StateFlow<Boolean> =
        settingsRepository.getUnknownTransactionPopupEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true,
        )

    val autoCaptureNotificationEnabled: StateFlow<Boolean> =
        settingsRepository.getAutoCaptureNotificationEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true,
        )

    private val _potentialTransactions = MutableStateFlow<List<PotentialTransaction>>(emptyList())
    val potentialTransactions: StateFlow<List<PotentialTransaction>> = _potentialTransactions.asStateFlow()

    private val _isScanning = MutableStateFlow<Boolean>(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    // --- NEW: StateFlows for bulk import progress ---
    private val _totalSmsToScan = MutableStateFlow(0)
    val totalSmsToScan: StateFlow<Int> = _totalSmsToScan.asStateFlow()

    private val _processedSmsCount = MutableStateFlow(0)
    val processedSmsCount: StateFlow<Int> = _processedSmsCount.asStateFlow()

    val dailyReportTime: StateFlow<Pair<Int, Int>> =
        settingsRepository.getDailyReportTime().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = Pair(9, 0),
        )

    val weeklyReportTime: StateFlow<Triple<Int, Int, Int>> =
        settingsRepository.getWeeklyReportTime().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = Triple(Calendar.MONDAY, 9, 0),
        )

    val monthlyReportTime: StateFlow<Triple<Int, Int, Int>> =
        settingsRepository.getMonthlyReportTime().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = Triple(1, 9, 0),
        )

    val selectedTheme: StateFlow<AppTheme> =
        settingsRepository.getSelectedTheme().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = AppTheme.SYSTEM_DEFAULT,
        )

    val autoBackupEnabled: StateFlow<Boolean> =
        settingsRepository.getAutoBackupEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true,
        )

    val autoBackupNotificationEnabled: StateFlow<Boolean> =
        settingsRepository.getAutoBackupNotificationEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            // Changed default value to false
            initialValue = false,
        )

    val privacyModeEnabled: StateFlow<Boolean> =
        settingsRepository.getPrivacyModeEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false,
        )

    val simulatorPrivacyModeEnabled: StateFlow<Boolean> =
        settingsRepository.getSimulatorPrivacyModeEnabled().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false,
        )

    val lastBackupTimestamp: StateFlow<Long> =
        settingsRepository.getLastBackupTimestamp().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0L,
        )

    val hasSeenOnboarding: StateFlow<Boolean?> =
        settingsRepository.getHasSeenOnboarding().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null,
        )

    val isFirstLaunchComplete: Flow<Boolean> = settingsRepository.getIsFirstLaunchComplete()

    fun setHasSeenOnboarding(hasSeen: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHasSeenOnboarding(hasSeen)
        }
    }

    fun setFirstLaunchComplete() {
        viewModelScope.launch {
            settingsRepository.setFirstLaunchComplete()
        }
    }

    init {
        smsScanStartDate =
            settingsRepository.getSmsScanStartDate()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = 0L,
                )
    }

    override fun onCleared() {
        super.onCleared()
        smsClassifier.close()
    }

    fun dismissBackupSuccessDialog() {
        _showBackupSuccessDialog.value = false
    }

    fun setPrivacyModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.savePrivacyModeEnabled(enabled)
        }
    }

    fun setSimulatorPrivacyModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveSimulatorPrivacyModeEnabled(enabled)
        }
    }

    suspend fun applyLearningAndAutoImport(mapping: MerchantCategoryMapping): Int {
        var autoImportedCount = 0
        val remainingForReview = mutableListOf<PotentialTransaction>()

        val currentList = _potentialTransactions.value

        for (txn in currentList) {
            if (txn.merchantName != null && txn.merchantName.equals(mapping.parsedName, ignoreCase = true)) {
                val success = autoSaveSmsTransactionUseCase(txn.copy(categoryId = mapping.categoryId), source = "Imported")
                if (success) {
                    autoImportedCount++
                }
            } else {
                remainingForReview.add(txn)
            }
        }

        _potentialTransactions.value = remainingForReview
        return autoImportedCount
    }

    private suspend fun filterAndUpgradePotentialTransactions(
        parsedList: List<Pair<PotentialTransaction, String>>,
        existingSmsHashes: MutableSet<String>,
        deletedSmsHashes: MutableSet<String>,
    ): List<PotentialTransaction> {
        return parsedList.filter { (potential, legacyHash) ->
            val currentHash = potential.sourceSmsHash
            val isExisting =
                (currentHash != null && existingSmsHashes.contains(currentHash)) ||
                    existingSmsHashes.contains(legacyHash)
            val isDeleted =
                (currentHash != null && deletedSmsHashes.contains(currentHash)) ||
                    deletedSmsHashes.contains(legacyHash)
            if (isExisting) {
                if (currentHash != null && existingSmsHashes.contains(legacyHash)) {
                    transactionRepository.updateSmsHashByLegacy(oldHash = legacyHash, newHash = currentHash)
                    existingSmsHashes.remove(legacyHash)
                    existingSmsHashes.add(currentHash)
                }
                false
            } else if (isDeleted) {
                if (currentHash != null && deletedSmsHashes.contains(legacyHash)) {
                    transactionRepository.insertDeletedSmsHash(currentHash)
                    deletedSmsHashes.add(currentHash)
                }
                false
            } else {
                true
            }
        }.map { it.first }
    }

    private fun createCategoryFinderProvider(): CategoryFinderProvider =
        object : CategoryFinderProvider {
            override fun getCategoryIdByName(name: String): Int? {
                return CategoryIconHelper.getCategoryIdByName(name)
            }
        }

    private fun createCustomSmsRuleProvider(): CustomSmsRuleProvider =
        object : CustomSmsRuleProvider {
            override suspend fun getAllRules(): List<CustomSmsRule> = customSmsRuleRepository.getAllRules().first()
        }

    private fun createMerchantRenameRuleProvider(): MerchantRenameRuleProvider =
        object : MerchantRenameRuleProvider {
            override suspend fun getAllRules(): List<MerchantRenameRule> = merchantRenameRuleRepository.getAllRules().first()
        }

    private fun createIgnoreRuleProvider(): IgnoreRuleProvider =
        object : IgnoreRuleProvider {
            override suspend fun getEnabledRules(): List<IgnoreRule> = ignoreRuleRepository.getEnabledRules()
        }

    private fun createMerchantCategoryMappingProvider(): MerchantCategoryMappingProvider =
        object : MerchantCategoryMappingProvider {
            override suspend fun getCategoryIdForMerchant(merchantName: String): Int? =
                merchantCategoryMappingRepository.getCategoryIdForMerchant(merchantName)
        }

    fun rescanSmsWithNewRule(onComplete: (Int) -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            onComplete(0)
            return
        }

        viewModelScope.launch {
            _isScanning.value = true
            var newTransactionsFound = 0
            try {
                val startDate = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -30) }.timeInMillis
                val rawMessages = smsRepository.fetchAllSms(startDate)

                val existingMappings =
                    withContext(dispatchers.io) {
                        merchantMappingRepository.allMappings.first().associateBy({ it.smsSender }, { it.merchantName })
                    }
                val existingSmsHashes =
                    withContext(dispatchers.io) {
                        transactionRepository.getAllSmsHashes().first().toMutableSet()
                    }
                val deletedSmsHashes =
                    withContext(dispatchers.io) {
                        transactionRepository.getAllDeletedSmsHashes().toMutableSet()
                    }

                val categoryFinderProvider = createCategoryFinderProvider()
                val customSmsRuleProvider = createCustomSmsRuleProvider()
                val merchantRenameRuleProvider = createMerchantRenameRuleProvider()
                val ignoreRuleProvider = createIgnoreRuleProvider()
                val merchantCategoryMappingProvider = createMerchantCategoryMappingProvider()

                val parsedList =
                    if (rawMessages.isEmpty()) {
                        emptyList()
                    } else {
                        nerExtractorProvider().use { nerExtractor ->
                            withContext(dispatchers.default) {
                                rawMessages.map { sms ->
                                    async {
                                        val customRuleResult =
                                            SmsParser.parseWithOnlyCustomRules(
                                                sms = sms,
                                                customSmsRuleProvider = customSmsRuleProvider,
                                                merchantRenameRuleProvider = merchantRenameRuleProvider,
                                                merchantCategoryMappingProvider = merchantCategoryMappingProvider,
                                                categoryFinderProvider = categoryFinderProvider,
                                            )
                                        val potential =
                                            if (customRuleResult is ParseResult.Success) {
                                                customRuleResult.transaction
                                            } else {
                                                SmsParser.parse(
                                                    sms,
                                                    existingMappings,
                                                    customSmsRuleProvider,
                                                    merchantRenameRuleProvider,
                                                    ignoreRuleProvider,
                                                    merchantCategoryMappingProvider,
                                                    categoryFinderProvider,
                                                    smsParseTemplateProvider,
                                                    nerEntities = nerExtractor.extract(sms.body),
                                                )
                                            }
                                        if (potential != null) {
                                            val legacyHash = SmsParser.computeLegacySmsHash(sms.sender, sms.body)
                                            Pair(potential, legacyHash)
                                        } else {
                                            null
                                        }
                                    }
                                }.awaitAll().filterNotNull()
                            }
                        }
                    }

                val newPotentialTransactions =
                    filterAndUpgradePotentialTransactions(parsedList, existingSmsHashes, deletedSmsHashes)

                for (potentialTxn in newPotentialTransactions) {
                    val success = autoSaveSmsTransactionUseCase(potentialTxn, source = "Imported")
                    if (success) {
                        newTransactionsFound++
                        potentialTxn.sourceSmsHash?.let { existingSmsHashes.add(it) }
                    }
                }
            } catch (e: Exception) {
                SecureLog.e("SettingsViewModel", "Error during retro SMS scan", e)
            } finally {
                _isScanning.value = false
                onComplete(newTransactionsFound)
            }
        }
    }

    // --- REFACTORED: This function now implements chunked processing with progress reporting ---
    fun startSmsScanAndIdentifyMappings(
        startDate: Long?,
        onComplete: (importedCount: Int) -> Unit,
    ) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            viewModelScope.launch { _uiEvent.send("SMS Read permission is required.") }
            onComplete(0) // Return 0 imported
            return
        }

        viewModelScope.launch {
            // 1. Set initial state
            _isScanning.value = true
            _processedSmsCount.value = 0
            _totalSmsToScan.value = 0
            var autoImportedCount = 0

            try {
                // 2. Fetch all messages
                val rawMessages = smsRepository.fetchAllSms(startDate)

                // 3. Update total count to show the UI
                _totalSmsToScan.value = rawMessages.size
                if (rawMessages.isEmpty()) {
                    _uiEvent.send("No SMS messages found to scan.")
                    onComplete(0)
                    return@launch // Exit early
                }

                // 4. Get all DB lookups *before* the loop
                val existingMappings =
                    withContext(
                        dispatchers.io,
                    ) { merchantMappingRepository.allMappings.first().associateBy({ it.smsSender }, { it.merchantName }) }
                val existingSmsHashes = withContext(dispatchers.io) { transactionRepository.getAllSmsHashes().first().toMutableSet() }
                val deletedSmsHashes = withContext(dispatchers.io) { transactionRepository.getAllDeletedSmsHashes().toMutableSet() }

                val categoryFinderProvider = createCategoryFinderProvider()
                val customSmsRuleProvider = createCustomSmsRuleProvider()
                val merchantRenameRuleProvider = createMerchantRenameRuleProvider()
                val ignoreRuleProvider = createIgnoreRuleProvider()
                val merchantCategoryMappingProvider = createMerchantCategoryMappingProvider()

                // 5. Chunk the list
                val chunks = rawMessages.chunked(100) // Process 100 messages at a time

                // 6. Loop through chunks
                nerExtractorProvider().use { nerExtractor ->
                    for (chunk in chunks) {
                        // Process one chunk in parallel
                        val parsedList =
                            withContext(dispatchers.default) {
                                chunk.map { sms ->
                                    async {
                                        // Run the full parsing pipeline (Custom Rules, ML, Heuristics)
                                        var parseResult =
                                            SmsParser.parseWithOnlyCustomRules(
                                                sms = sms,
                                                customSmsRuleProvider = customSmsRuleProvider,
                                                merchantRenameRuleProvider = merchantRenameRuleProvider,
                                                merchantCategoryMappingProvider = merchantCategoryMappingProvider,
                                                categoryFinderProvider = categoryFinderProvider,
                                            )

                                        if (parseResult == null) {
                                            val transactionConfidence = smsClassifier.classify(sms.body)
                                            if (transactionConfidence >= 0.1) {
                                                parseResult =
                                                    SmsParser.parseWithReason(
                                                        sms = sms,
                                                        mappings = existingMappings,
                                                        customSmsRuleProvider = customSmsRuleProvider,
                                                        merchantRenameRuleProvider = merchantRenameRuleProvider,
                                                        ignoreRuleProvider = ignoreRuleProvider,
                                                        merchantCategoryMappingProvider = merchantCategoryMappingProvider,
                                                        categoryFinderProvider = categoryFinderProvider,
                                                        smsParseTemplateProvider = smsParseTemplateProvider,
                                                        nerEntities = nerExtractor.extract(sms.body),
                                                    )
                                            }
                                        }
                                        val txn = (parseResult as? ParseResult.Success)?.transaction
                                        if (txn != null) {
                                            val legacyHash = SmsParser.computeLegacySmsHash(sms.sender, sms.body)
                                            Pair(txn, legacyHash)
                                        } else {
                                            null
                                        }
                                    }
                                }.awaitAll().filterNotNull()
                            }

                        // Filter and Save this chunk
                        val newPotentialTransactions =
                            filterAndUpgradePotentialTransactions(parsedList, existingSmsHashes, deletedSmsHashes)

                        for (potentialTxn in newPotentialTransactions) {
                            if (autoSaveSmsTransactionUseCase(potentialTxn, source = "Imported")) {
                                autoImportedCount++
                                potentialTxn.sourceSmsHash?.let { existingSmsHashes.add(it) }
                            }
                        }

                        // --- !! REPORT PROGRESS !! ---
                        _processedSmsCount.update { it + chunk.size }
                    }
                }

                // Report final count
                val message = if (autoImportedCount > 0) "Successfully imported $autoImportedCount new transactions." else "No new transactions found."
                _uiEvent.send(message)
                onComplete(autoImportedCount)
            } catch (e: Exception) {
                SecureLog.e("SettingsViewModel", "Error during SMS scan", e)
                _uiEvent.send("An error occurred during scan.")
                onComplete(0) // Return 0 imported on error
            } finally {
                // 7. Reset state
                _isScanning.value = false
                _totalSmsToScan.value = 0
                _processedSmsCount.value = 0
            }
        }
    }

    fun setAutoCaptureNotificationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveAutoCaptureNotificationEnabled(enabled)
        }
    }

    fun setAutoBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveAutoBackupEnabled(enabled)
            if (enabled) workScheduler.scheduleAutoBackup() else workScheduler.cancelAutoBackup()
        }
    }

    fun setAutoBackupNotificationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveAutoBackupNotificationEnabled(enabled)
        }
    }

    fun saveSelectedTheme(theme: AppTheme) {
        viewModelScope.launch {
            settingsRepository.saveSelectedTheme(theme)
        }
    }

    fun dismissPotentialTransaction(transaction: PotentialTransaction) {
        _potentialTransactions.value = _potentialTransactions.value.filter { it != transaction }
    }

    fun onTransactionApproved(smsId: Long) {
        _potentialTransactions.update { currentList ->
            currentList.filterNot { it.sourceSmsId == smsId }
        }
    }

    fun onTransactionLinked(smsId: Long) {
        _potentialTransactions.update { currentList ->
            currentList.filterNot { it.sourceSmsId == smsId }
        }
    }

    fun saveMerchantRenameRule(
        originalName: String,
        newName: String,
    ) {
        if (originalName.isBlank() || newName.isBlank()) return
        viewModelScope.launch {
            val existingRule = merchantRenameRuleRepository.getRuleByOriginalName(originalName)
            if (originalName.equals(newName, ignoreCase = true)) {
                merchantRenameRuleRepository.deleteByOriginalName(originalName)
                transactionRepository.updateDescriptionByOriginalDescription(
                    originalDesc = originalName,
                    newDescription = originalName,
                    oldDescription = existingRule?.newName,
                )
            } else {
                val rule = MerchantRenameRule(originalName = originalName, newName = newName)
                merchantRenameRuleRepository.insert(rule)
                transactionRepository.updateDescriptionByOriginalDescription(
                    originalDesc = originalName,
                    newDescription = newName,
                    oldDescription = existingRule?.newName,
                )
            }
        }
    }

    fun saveSmsScanStartDate(date: Long) {
        viewModelScope.launch {
            settingsRepository.saveSmsScanStartDate(date)
        }
    }

    fun setDailyReportEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveDailyReportEnabled(enabled)
            if (enabled) workScheduler.scheduleDailyReport() else workScheduler.cancelDailyReport()
        }
    }

    fun saveDailyReportTime(
        hour: Int,
        minute: Int,
    ) {
        viewModelScope.launch {
            settingsRepository.saveDailyReportTime(hour, minute)
            if (dailyReportEnabled.value) {
                workScheduler.scheduleDailyReport()
            }
        }
    }

    fun setWeeklySummaryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveWeeklySummaryEnabled(enabled)
            if (enabled) workScheduler.scheduleWeeklySummary() else workScheduler.cancelWeeklySummary()
        }
    }

    fun saveWeeklyReportTime(
        dayOfWeek: Int,
        hour: Int,
        minute: Int,
    ) {
        viewModelScope.launch {
            settingsRepository.saveWeeklyReportTime(dayOfWeek, hour, minute)
            if (weeklySummaryEnabled.value) {
                workScheduler.scheduleWeeklySummary()
            }
        }
    }

    fun setMonthlySummaryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveMonthlySummaryEnabled(enabled)
            if (enabled) {
                workScheduler.scheduleMonthlySummary()
            } else {
                workScheduler.cancelMonthlySummary()
            }
        }
    }

    fun saveMonthlyReportTime(
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
    ) {
        viewModelScope.launch {
            settingsRepository.saveMonthlyReportTime(dayOfMonth, hour, minute)
            if (monthlySummaryEnabled.value) {
                workScheduler.scheduleMonthlySummary()
            }
        }
    }

    fun setAppLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveAppLockEnabled(enabled)
        }
    }

    fun setSmsIngestionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveSmsIngestionEnabled(enabled)
        }
    }

    fun setUnknownTransactionPopupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveUnknownTransactionPopupEnabled(enabled)
        }
    }

    private val csvReportSessionIds = AtomicLong(0L)

    fun validateCsvFile(uri: Uri) {
        viewModelScope.launch {
            _csvValidationReport.value = null
            withContext(dispatchers.io) {
                try {
                    val report = generateValidationReport(uri)
                    _csvValidationReport.value = report.copy(sessionId = csvReportSessionIds.incrementAndGet())
                } catch (e: Exception) {
                    SecureLog.e("SettingsViewModel", "CSV validation failed.", e)
                }
            }
        }
    }

    private suspend fun generateValidationReport(uri: Uri): CsvValidationReport {
        val accountsMap = accountRepository.getAllAccountsSnapshot().associateBy { it.name }
        val categoriesMap = categoryRepository.getAllCategoriesSnapshot().associateBy { it.name }

        val reviewableRows = mutableListOf<ReviewableRow>()
        var header = emptyList<String>()
        var lineNumber = 0

        getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()?.useLines { lines ->
            val lineIterator = lines.iterator()
            if (lineIterator.hasNext()) {
                val headerLine = lineIterator.next()
                header = headerLine.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)".toRegex()).map { it.trim().removeSurrounding("\"") }
            }

            while (lineIterator.hasNext()) {
                lineNumber++
                val line = lineIterator.next()
                val tokens =
                    line.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)".toRegex()).map(DataExportService::decodeCsvField)
                reviewableRows.add(createReviewableRow(lineNumber + 1, tokens, header, accountsMap, categoriesMap))
            }
        }
        return CsvValidationReport(header, reviewableRows, lineNumber)
    }

    private fun isFinlightExportHeader(header: List<String>): Boolean =
        header.contains("Id") && header.contains("ParentId")

    private fun isSplitParentRow(
        header: List<String>,
        tokens: List<String>,
    ): Boolean =
        isFinlightExportHeader(header) &&
            tokens.getOrNull(header.indexOf("ParentId"))?.isBlank() == true &&
            tokens.getOrNull(header.indexOf("Category")) == DataExportService.SPLIT_PARENT_CATEGORY

    private fun keepSplitMarker(
        header: List<String>,
        originalRow: List<String>,
        editedFields: Map<String, String>,
    ): Map<String, String> =
        if (
            isSplitParentRow(header, originalRow) &&
            editedFields["Category"]?.equals(DataExportService.SPLIT_PARENT_CATEGORY, ignoreCase = true) == true
        ) {
            editedFields - "Category"
        } else {
            editedFields
        }

    private fun createReviewableRow(
        lineNumber: Int,
        tokens: List<String>,
        header: List<String>,
        accounts: Map<String, Account>,
        categories: Map<String, Category>,
    ): ReviewableRow {
        if (tokens.size < 8) {
            return ReviewableRow(
                lineNumber,
                tokens,
                CsvRowStatus.INVALID_COLUMN_COUNT,
                "Invalid column count. Expected at least 8.",
            )
        }

        val dateFormat = FormatUtils.getFormatter("yyyy-MM-dd HH:mm:ss", Locale.US)
        try {
            dateFormat.parse(tokens[2])
        } catch (
            e: Exception,
        ) {
            return ReviewableRow(lineNumber, tokens, CsvRowStatus.INVALID_DATE, "Invalid date format.")
        }

        val amount = tokens[4].toDoubleOrNull()
        if (amount == null || amount <= 0) return ReviewableRow(lineNumber, tokens, CsvRowStatus.INVALID_AMOUNT, "Invalid amount.")

        val categoryName = tokens[6]
        val accountName = tokens[7]

        val categoryExists = isSplitParentRow(header, tokens) || categories.containsKey(categoryName)
        val accountExists = accounts.containsKey(accountName)

        val status =
            when {
                !accountExists && !categoryExists -> CsvRowStatus.NEEDS_BOTH_CREATION
                !accountExists -> CsvRowStatus.NEEDS_ACCOUNT_CREATION
                !categoryExists -> CsvRowStatus.NEEDS_CATEGORY_CREATION
                else -> CsvRowStatus.VALID
            }
        val message =
            when (status) {
                CsvRowStatus.VALID -> "Ready to import."
                CsvRowStatus.NEEDS_BOTH_CREATION -> "New Account & Category will be created."
                CsvRowStatus.NEEDS_ACCOUNT_CREATION -> "New Account '$accountName' will be created."
                CsvRowStatus.NEEDS_CATEGORY_CREATION -> "New Category '$categoryName' will be created."
                else -> "This row has errors and will be skipped."
            }
        return ReviewableRow(lineNumber, tokens, status, message)
    }

    fun removeRowFromReport(rowToRemove: ReviewableRow) {
        _csvValidationReport.update { report ->
            report?.copy(reviewableRows = report.reviewableRows.filter { it.lineNumber != rowToRemove.lineNumber })
        }
    }

    /** Merges the editor's fields into the row at [lineNumber] and revalidates it. No-op without a report or such a row. */
    fun applyCsvRowEdit(
        lineNumber: Int,
        editedFields: Map<String, String>,
    ) {
        viewModelScope.launch {
            val start = _csvValidationReport.value ?: return@launch
            if (start.reviewableRows.none { it.lineNumber == lineNumber }) return@launch
            val sessionId = start.sessionId

            val (accountsMap, categoriesMap) =
                withContext(dispatchers.io) {
                    accountRepository.getAllAccountsSnapshot().associateBy { it.name } to
                        categoryRepository.getAllCategoriesSnapshot().associateBy { it.name }
                }

            _csvValidationReport.update { report ->
                if (report == null || report.sessionId != sessionId || report.reviewableRows.none { it.lineNumber == lineNumber }) {
                    report
                } else {
                    report.copy(
                        reviewableRows =
                            report.reviewableRows.map { row ->
                                if (row.lineNumber == lineNumber) {
                                    reviewEditedRow(row, report.header, editedFields, accountsMap, categoriesMap)
                                } else {
                                    row
                                }
                            },
                    )
                }
            }
        }
    }

    private fun reviewEditedRow(
        row: ReviewableRow,
        header: List<String>,
        editedFields: Map<String, String>,
        accounts: Map<String, Account>,
        categories: Map<String, Category>,
    ): ReviewableRow {
        val effectiveFields = keepSplitMarker(header, row.rowData, editedFields)
        val merged = CsvRowEdit.mergeIntoRow(header, row.rowData, effectiveFields)
        return if (CsvRowEdit.isMissingRequiredPick(header, merged)) {
            ReviewableRow(
                row.lineNumber,
                merged,
                CsvRowStatus.INVALID_COLUMN_COUNT,
                CsvRowEdit.MISSING_PICK_MESSAGE,
            )
        } else {
            createReviewableRow(row.lineNumber, merged, header, accounts, categories)
        }
    }

    fun commitCsvImport(rowsToImport: List<ReviewableRow>) {
        viewModelScope.launch(dispatchers.io) {
            val header =
                _csvValidationReport.value?.header ?: run {
                    SecureLog.e("CsvImport", "Header not found in validation report. Aborting.")
                    return@launch
                }
            val rows = rowsToImport.map { it.rowData }
            val isFinlightExport = isFinlightExportHeader(header)

            val learnedMappings = mutableMapOf<String, Int>()
            val allCategories = categoryRepository.getAllCategoriesSnapshot()
            val usedColorKeys = allCategories.mapNotNull { it.colorKey }.toMutableList()

            try {
                transactionRunner.run {
                    if (isFinlightExport) {
                        importFinlightCsv(header, rows, learnedMappings, usedColorKeys)
                    } else {
                        importGenericCsv(header, rows, learnedMappings, usedColorKeys)
                    }

                    if (learnedMappings.isNotEmpty()) {
                        val newMappings =
                            learnedMappings.map { (merchant, categoryId) ->
                                MerchantCategoryMapping(parsedName = merchant, categoryId = categoryId)
                            }
                        merchantCategoryMappingRepository.insertAll(newMappings)
                        SecureLog.d("CsvImport", "Learned and saved ${newMappings.size} new merchant-category mappings.")
                    }
                }
            } catch (e: Exception) {
                SecureLog.e("CsvImport", "Failed to import CSV", e)
                _uiEvent.send("CSV import failed: ${e.localizedMessage ?: "Unknown error"}")
            }
        }
    }

    private suspend fun importFinlightCsv(
        header: List<String>,
        rows: List<List<String>>,
        learnedMappings: MutableMap<String, Int>,
        usedColorKeys: MutableList<String>,
    ) {
        val splitParentIdMap = mutableMapOf<String, Long>()
        val parents = rows.filter { it[header.indexOf("ParentId")].isBlank() }
        val children = rows.filter { it[header.indexOf("ParentId")].isNotBlank() }

        for (row in parents) {
            val oldId = row[header.indexOf("Id")]
            val isSplit = isSplitParentRow(header, row)
            val transaction =
                createTransactionFromRow(row, header, isSplit = isSplit, learnedMappings = learnedMappings, usedColorKeys = usedColorKeys)
            val newId = transactionRepository.insertTransactionWithTags(transaction, getTagsFromRow(row, header))
            if (isSplit && newId > 0L) {
                splitParentIdMap[oldId] = newId
            }
        }

        val splits = mutableListOf<SplitTransaction>()
        for (row in children) {
            val parentIdCsv = row[header.indexOf("ParentId")]
            val newParentId = splitParentIdMap[parentIdCsv]?.toInt()
            if (newParentId == null) {
                SecureLog.w("CsvImport", "Skipping split row: parent missing or not imported as a split.")
                continue
            }
            val split = createSplitFromRow(row, header, newParentId, usedColorKeys)
            splits.add(split)
        }
        if (splits.isNotEmpty()) {
            splitTransactionRepository.insertAll(splits)
        }
    }

    private suspend fun importGenericCsv(
        header: List<String>,
        rows: List<List<String>>,
        learnedMappings: MutableMap<String, Int>,
        usedColorKeys: MutableList<String>,
    ) {
        for (row in rows) {
            val transaction =
                createTransactionFromRow(row, header, isSplit = false, learnedMappings = learnedMappings, usedColorKeys = usedColorKeys)
            transactionRepository.insertTransactionWithTags(transaction, getTagsFromRow(row, header))
        }
    }

    private suspend fun createTransactionFromRow(
        row: List<String>,
        header: List<String>,
        isSplit: Boolean,
        learnedMappings: MutableMap<String, Int>,
        usedColorKeys: MutableList<String>,
    ): Transaction {
        val h = header.associateWith { header.indexOf(it) }.withDefault { -1 }
        val dateFormat = FormatUtils.getFormatter("yyyy-MM-dd HH:mm:ss", Locale.US)

        val date = dateFormat.parse(row[h.getValue("Date")])?.time ?: Date().time
        val description = row[h.getValue("Description")]
        val amount = row[h.getValue("Amount")].toDouble()
        val type = row[h.getValue("Type")].lowercase(Locale.getDefault())
        val categoryName = row[h.getValue("Category")]
        val accountName = row[h.getValue("Account")]
        val notes = row.getOrNull(h.getValue("Notes"))
        val isExcluded = row.getOrNull(h.getValue("IsExcluded")).toBoolean()

        val category = if (isSplit) null else findOrCreateCategory(categoryName, usedColorKeys)
        val account = findOrCreateAccount(accountName)

        if (!isSplit && description.isNotBlank() && category != null) {
            learnedMappings[description] = category.id
        }

        return Transaction(
            date = date,
            description = description,
            amount = amount,
            transactionType = TransactionType.fromString(type),
            categoryId = category?.id,
            accountId = account.id,
            notes = notes,
            isExcluded = isExcluded,
            source = "Imported",
            isSplit = isSplit,
        )
    }

    private suspend fun createSplitFromRow(
        row: List<String>,
        header: List<String>,
        parentId: Int,
        usedColorKeys: MutableList<String>,
    ): SplitTransaction {
        val h = header.associateWith { header.indexOf(it) }.withDefault { -1 }

        val amount = row[h.getValue("Amount")].toDouble()
        val categoryName = row[h.getValue("Category")]
        val notes = row.getOrNull(h.getValue("Notes"))

        val category = findOrCreateCategory(categoryName, usedColorKeys)

        return SplitTransaction(
            parentTransactionId = parentId,
            amount = amount,
            categoryId = category.id,
            notes = notes,
        )
    }

    private suspend fun getTagsFromRow(
        row: List<String>,
        header: List<String>,
    ): Set<Tag> {
        val h = header.associateWith { header.indexOf(it) }.withDefault { -1 }
        val tagsString = row.getOrNull(h.getValue("Tags"))
        val tagsToAssociate = mutableSetOf<Tag>()
        if (!tagsString.isNullOrBlank()) {
            val tagNames = tagsString.split('|').map { it.trim() }.filter { it.isNotEmpty() }
            for (tagName in tagNames) {
                var tag = tagRepository.findByName(tagName)
                if (tag == null) {
                    val newTagId = tagRepository.insert(Tag(name = tagName))
                    tag = Tag(id = newTagId.toInt(), name = tagName)
                }
                tagsToAssociate.add(tag)
            }
        }
        return tagsToAssociate
    }

    private suspend fun findOrCreateCategory(
        name: String,
        usedColorKeys: MutableList<String>,
    ): Category {
        var category = categoryRepository.findByName(name)
        if (category == null) {
            val nextColor = CategoryIconHelper.getNextAvailableColor(usedColorKeys)
            usedColorKeys.add(nextColor)
            val newId = categoryRepository.insert(Category(name = name, iconKey = "letter_default", colorKey = nextColor))
            category = Category(id = newId.toInt(), name = name, iconKey = "letter_default", colorKey = nextColor)
        }
        return category
    }

    private suspend fun findOrCreateAccount(name: String): Account {
        var account = accountRepository.getAllAccountsSnapshot().find { it.name.equals(name, ignoreCase = true) }
        if (account == null) {
            val newId = accountRepository.insert(Account(name = name, type = "Imported"))
            account = Account(id = newId.toInt(), name = name, type = "Imported")
        }
        return account
    }

    fun clearCsvValidationReport() {
        _csvValidationReport.value = null
    }

    fun createBackupSnapshot() {
        viewModelScope.launch {
            val success =
                withContext(dispatchers.io) {
                    DataExportService.createBackupSnapshot(context)
                }
            if (success) {
                backupManager.dataChanged()
                _showBackupSuccessDialog.value = true
            } else {
                _uiEvent.send("Failed to create snapshot.")
            }
        }
    }

    fun restoreFromBackupSnapshot() {
        viewModelScope.launch {
            val success =
                withContext(dispatchers.io) {
                    DataExportService.restoreFromBackupSnapshot(context)
                }
            if (success) {
                _uiEvent.send("Data restored successfully from snapshot! Please restart the app.")
            } else {
                _uiEvent.send("No backup snapshot found or restore failed.")
            }
        }
    }

    private val _isCheckingHealth = MutableStateFlow(false)
    val isCheckingHealth: StateFlow<Boolean> = _isCheckingHealth.asStateFlow()

    private val _isRepairingDb = MutableStateFlow(false)
    val isRepairingDb: StateFlow<Boolean> = _isRepairingDb.asStateFlow()

    private val _healthCheckResult = MutableStateFlow<io.pm.finlight.data.health.HealthCheckResult?>(null)
    val healthCheckResult: StateFlow<io.pm.finlight.data.health.HealthCheckResult?> = _healthCheckResult.asStateFlow()

    private val _repairResultMessage = MutableStateFlow<String?>(null)
    val repairResultMessage: StateFlow<String?> = _repairResultMessage.asStateFlow()

    fun runDatabaseHealthCheck() {
        if (_isCheckingHealth.value || _isRepairingDb.value) return
        viewModelScope.launch(dispatchers.io) {
            _isCheckingHealth.value = true
            try {
                val result = databaseHealthChecker.checkHealth(context)
                _healthCheckResult.value = result
            } finally {
                _isCheckingHealth.value = false
            }
        }
    }

    fun repairDatabase() {
        if (_isRepairingDb.value) return
        viewModelScope.launch(dispatchers.io) {
            _isRepairingDb.value = true
            try {
                val repairOutcome = databaseHealthChecker.repair(context)
                _healthCheckResult.value = null
                val total =
                    repairOutcome.repairedAccountsCount +
                        repairOutcome.relinkedTransactionsCount +
                        repairOutcome.repairedPreferencesCount
                val msg =
                    if (repairOutcome.success) {
                        if (total > 0) {
                            "Database repaired: $total issues fixed."
                        } else {
                            "Database verified and clean."
                        }
                    } else {
                        "Database self-repair failed: ${repairOutcome.message}"
                    }
                _repairResultMessage.value = msg
            } finally {
                _isRepairingDb.value = false
            }
        }
    }

    fun dismissHealthCheckResult() {
        _healthCheckResult.value = null
    }

    fun clearRepairResultMessage() {
        _repairResultMessage.value = null
    }

    private suspend fun writeExportToUri(
        targetUri: Uri,
        errorMessage: String,
        block: suspend (OutputStream) -> String,
    ) {
        try {
            val outputStream = context.contentResolver.openOutputStream(targetUri)
            if (outputStream == null) {
                _uiEvent.send(errorMessage)
                return
            }
            val message =
                outputStream.use { stream ->
                    block(stream)
                }
            _uiEvent.send(message)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _uiEvent.send(errorMessage)
        }
    }

    private fun launchFileExport(
        targetUri: Uri,
        errorMessage: String,
        block: suspend (OutputStream) -> String,
    ) {
        viewModelScope.launch(dispatchers.io) {
            writeExportToUri(targetUri, errorMessage, block)
        }
    }

    fun exportDataToJson(targetUri: Uri) {
        launchFileExport(targetUri, errorMessage = "Error saving file.") { stream ->
            if (DataExportService.exportToJson(context, stream)) {
                "Data exported successfully!"
            } else {
                "Error exporting data."
            }
        }
    }

    fun exportDataToCsv(targetUri: Uri) {
        viewModelScope.launch(dispatchers.io) {
            try {
                val csvString = DataExportService.exportToCsvString(context)
                if (csvString == null) {
                    _uiEvent.send("Error exporting CSV data.")
                } else {
                    writeExportToUri(targetUri, errorMessage = "Error saving CSV file.") { stream ->
                        stream.write(csvString.toByteArray(Charsets.UTF_8))
                        "CSV exported successfully!"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiEvent.send("Error exporting CSV data.")
            }
        }
    }

    fun saveCsvTemplate(targetUri: Uri) {
        launchFileExport(targetUri, errorMessage = "Error saving template.") { stream ->
            stream.write(DataExportService.getCsvTemplateString().toByteArray(Charsets.UTF_8))
            "Template saved!"
        }
    }

    fun importDataFromJson(sourceUri: Uri) {
        viewModelScope.launch(dispatchers.io) {
            try {
                if (DataExportService.importDataFromJson(context, sourceUri)) {
                    _uiEvent.send("Data imported successfully! Please restart the app.")
                } else {
                    _uiEvent.send("Failed to import data.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiEvent.send("Failed to import data.")
            }
        }
    }
}
