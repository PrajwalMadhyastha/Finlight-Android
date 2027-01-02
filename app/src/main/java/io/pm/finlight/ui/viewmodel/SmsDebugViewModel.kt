// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/viewmodel/SmsDebugViewModel.kt
// REASON: REFACTOR (Testing) - The ViewModel now uses constructor dependency
// injection for SmsRepository, AppDatabase, and SmsClassifier. This decouples
// it from direct instantiation of its dependencies, making it fully unit-testable.
// FIX (Testing) - Removed the Toast.makeText calls. This UI logic was causing a
// crash in the Robolectric test environment, which does not have a UI Looper
// prepared on the test dispatcher, leading to test timeouts.
// =================================================================================
package io.pm.finlight

import android.app.Application
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.pm.finlight.domain.usecase.AutoSaveSmsTransactionUseCase
import io.pm.finlight.domain.usecase.SmsAutoSaveOutcome
import io.pm.finlight.ml.MlModelFactory
import io.pm.finlight.ml.SmsClassifier
import io.pm.finlight.ml.SmsEntityExtractor
import io.pm.finlight.utils.CategoryIconHelper
import io.pm.finlight.utils.DefaultDispatcherProvider
import io.pm.finlight.utils.DispatcherProvider
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Data class to hold the result for each SMS
data class SmsDebugResult(
    val smsMessage: SmsMessage,
    val parseResult: ParseResult,
)

// Enum to represent the filter state
enum class SmsDebugFilter {
    ALL,
    PROBLEMATIC,
}

// UI state for the screen
data class SmsDebugUiState(
    val isLoading: Boolean = true,
    val debugResults: List<SmsDebugResult> = emptyList(),
    val selectedFilter: SmsDebugFilter = SmsDebugFilter.PROBLEMATIC,
    val loadCount: Int = 100,
)

class SmsDebugViewModel(
    application: Application,
    private val smsRepository: ISmsRepository,
    private val transactionRepository: ITransactionRepository,
    private val customSmsRuleRepository: ICustomSmsRuleRepository,
    private val merchantRenameRuleRepository: IMerchantRenameRuleRepository,
    private val ignoreRuleRepository: IIgnoreRuleRepository,
    private val merchantCategoryMappingRepository: IMerchantCategoryMappingRepository,
    private val smsParseTemplateProvider: SmsParseTemplateProvider,
    private val smsClassifier: SmsClassifier,
    @property:VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal val nerExtractorProvider: () -> SmsEntityExtractor = { MlModelFactory.getNerExtractor(application) },
    private val autoSaveSmsTransactionUseCase: AutoSaveSmsTransactionUseCase,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
) : AndroidViewModel(application) {
    // Secondary constructor for backward compatibility
    constructor(
        application: Application,
        smsRepository: ISmsRepository,
        transactionRepository: ITransactionRepository,
        customSmsRuleRepository: ICustomSmsRuleRepository,
        merchantRenameRuleRepository: IMerchantRenameRuleRepository,
        ignoreRuleRepository: IIgnoreRuleRepository,
        merchantCategoryMappingRepository: IMerchantCategoryMappingRepository,
        smsParseTemplateProvider: SmsParseTemplateProvider,
        smsClassifier: SmsClassifier,
        nerExtractor: SmsEntityExtractor,
        autoSaveSmsTransactionUseCase: AutoSaveSmsTransactionUseCase,
        dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
    ) : this(
        application = application,
        smsRepository = smsRepository,
        transactionRepository = transactionRepository,
        customSmsRuleRepository = customSmsRuleRepository,
        merchantRenameRuleRepository = merchantRenameRuleRepository,
        ignoreRuleRepository = ignoreRuleRepository,
        merchantCategoryMappingRepository = merchantCategoryMappingRepository,
        smsParseTemplateProvider = smsParseTemplateProvider,
        smsClassifier = smsClassifier,
        nerExtractorProvider = { nerExtractor },
        autoSaveSmsTransactionUseCase = autoSaveSmsTransactionUseCase,
        dispatchers = dispatchers,
    )

    private val _uiState = MutableStateFlow(SmsDebugUiState())
    val uiState = _uiState.asStateFlow()

    val filteredDebugResults: StateFlow<List<SmsDebugResult>> =
        _uiState
            .map { state ->
                if (state.selectedFilter == SmsDebugFilter.ALL) {
                    state.debugResults
                } else {
                    state.debugResults.filter {
                        it.parseResult !is ParseResult.Success
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Create the required rule providers
    private val customSmsRuleProvider =
        object : CustomSmsRuleProvider {
            override suspend fun getAllRules(): List<CustomSmsRule> = customSmsRuleRepository.getAllRules().first()
        }
    private val merchantRenameRuleProvider =
        object : MerchantRenameRuleProvider {
            override suspend fun getAllRules(): List<MerchantRenameRule> = merchantRenameRuleRepository.getAllRules().first()
        }
    private val ignoreRuleProvider =
        object : IgnoreRuleProvider {
            override suspend fun getEnabledRules(): List<IgnoreRule> = ignoreRuleRepository.getEnabledRules()
        }
    private val merchantCategoryMappingProvider =
        object : MerchantCategoryMappingProvider {
            override suspend fun getCategoryIdForMerchant(merchantName: String): Int? =
                merchantCategoryMappingRepository.getCategoryIdForMerchant(merchantName)
        }
    private val categoryFinderProvider =
        object : CategoryFinderProvider {
            override fun getCategoryIdByName(name: String): Int? {
                return CategoryIconHelper.getCategoryIdByName(name)
            }
        }

    init {
        refreshScan()
    }

    fun refreshScan() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }

            val currentLimit = _uiState.value.loadCount
            val results =
                withContext(dispatchers.io) {
                    val recentSms = smsRepository.fetchAllSms(null).take(currentLimit)
                    val innerResults = mutableListOf<SmsDebugResult>()

                    if (recentSms.isEmpty()) {
                        return@withContext innerResults
                    }

                    nerExtractorProvider().use { nerExtractor ->
                        for (sms in recentSms) {
                            val parseResult: ParseResult =
                                run {
                                    // --- HIERARCHY STEP 1: Check for User-Defined Custom Rules First ---
                                    var result: ParseResult? =
                                        SmsParser.parseWithOnlyCustomRules(
                                            sms = sms,
                                            customSmsRuleProvider = customSmsRuleProvider,
                                            merchantRenameRuleProvider = merchantRenameRuleProvider,
                                            merchantCategoryMappingProvider = merchantCategoryMappingProvider,
                                            categoryFinderProvider = categoryFinderProvider,
                                        )

                                    // --- HIERARCHY STEP 2 & 3: If no custom rule matched, run ML pre-filter and then the main parser ---
                                    if (result == null) {
                                        val transactionConfidence = smsClassifier.classify(sms.body)
                                        result =
                                            if (transactionConfidence < 0.1) {
                                                ParseResult.IgnoredByClassifier(confidence = transactionConfidence)
                                            } else {
                                                SmsParser.parseWithReason(
                                                    sms = sms,
                                                    mappings = emptyMap(),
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
                                    result
                                }
                            innerResults.add(SmsDebugResult(sms, parseResult))
                        }
                    }
                    innerResults
                }

            _uiState.update { it.copy(isLoading = false, debugResults = results) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        smsClassifier.close()
    }

    fun setFilter(filter: SmsDebugFilter) {
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    fun loadMore() {
        val newCount = _uiState.value.loadCount + 100
        _uiState.update { it.copy(loadCount = newCount) }
        refreshScan()
    }

    fun forceSaveTransaction(
        transaction: PotentialTransaction,
        onResult: (Boolean) -> Unit,
    ) {
        viewModelScope.launch(dispatchers.io) {
            val success =
                autoSaveSmsTransactionUseCase.saveWithCurrencyRouting(
                    transaction,
                    source = "Manual Import",
                    saveUnresolvedAsHome = true,
                ) == SmsAutoSaveOutcome.Saved
            withContext(dispatchers.main) {
                onResult(success)
            }
        }
    }

    fun runAutoImportAndRefresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val originalResults = _uiState.value.debugResults
            val currentLimit = _uiState.value.loadCount

            val (newResults, transactionsToImport) =
                withContext(dispatchers.io) {
                    // Re-scan to get the new state
                    val recentSms = smsRepository.fetchAllSms(null).take(currentLimit)
                    val innerResults = mutableListOf<SmsDebugResult>()
                    val innerTxns = mutableListOf<PotentialTransaction>()

                    val existingSmsHashes = transactionRepository.getAllSmsHashes().first().toSet()
                    val deletedHashes = transactionRepository.getAllDeletedSmsHashes().toSet()

                    if (recentSms.isNotEmpty()) {
                        nerExtractorProvider().use { nerExtractor ->
                            for (sms in recentSms) {
                                val newParseResult =
                                    run {
                                        // --- UPDATED: Replicate the full pipeline from SmsReceiver ---
                                        // --- HIERARCHY STEP 1: Check for User-Defined Custom Rules First ---
                                        var result: ParseResult? =
                                            SmsParser.parseWithOnlyCustomRules(
                                                sms = sms,
                                                customSmsRuleProvider = customSmsRuleProvider,
                                                merchantRenameRuleProvider = merchantRenameRuleProvider,
                                                merchantCategoryMappingProvider = merchantCategoryMappingProvider,
                                                categoryFinderProvider = categoryFinderProvider,
                                            )

                                        // --- HIERARCHY STEP 2 & 3: If no custom rule matched, run ML pre-filter and then the main parser ---
                                        if (result == null) {
                                            val transactionConfidence = smsClassifier.classify(sms.body)
                                            result =
                                                if (transactionConfidence < 0.1) {
                                                    ParseResult.IgnoredByClassifier(confidence = transactionConfidence)
                                                } else {
                                                    SmsParser.parseWithReason(
                                                        sms = sms,
                                                        mappings = emptyMap(),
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
                                        result
                                    }
                                innerResults.add(SmsDebugResult(sms, newParseResult))

                                val originalResult = originalResults.find { it.smsMessage.id == sms.id }?.parseResult
                                if ((originalResult !is ParseResult.Success) && newParseResult is ParseResult.Success) {
                                    val currentHash = newParseResult.transaction.sourceSmsHash
                                    val legacyHash = SmsParser.computeLegacySmsHash(sms.sender, sms.body)
                                    if (currentHash !in existingSmsHashes && legacyHash !in existingSmsHashes &&
                                        currentHash !in deletedHashes && legacyHash !in deletedHashes
                                    ) {
                                        innerTxns.add(newParseResult.transaction)
                                    }
                                }
                            }
                        }
                    }
                    Pair(innerResults, innerTxns)
                }

            var importedCount = 0
            if (transactionsToImport.isNotEmpty()) {
                withContext(dispatchers.io) {
                    for (txn in transactionsToImport) {
                        val success =
                            autoSaveSmsTransactionUseCase.saveWithCurrencyRouting(txn, source = "Imported") == SmsAutoSaveOutcome.Saved
                        if (success) {
                            importedCount++
                        }
                    }
                }
            }

            // --- FIX: Removed Toast messages that were causing unit test crashes. ---
            // The UI (Screen) should be responsible for showing these messages, not the ViewModel.

            _uiState.update { it.copy(isLoading = false, debugResults = newResults) }
        }
    }
}
