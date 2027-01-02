package io.pm.finlight.domain.usecase

import android.content.Context
import io.pm.finlight.IAccountRepository
import io.pm.finlight.IAppConfigRepository
import io.pm.finlight.IMerchantMappingRepository
import io.pm.finlight.ITransactionRepository
import io.pm.finlight.ITravelSettingsRepository
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.SmsParser
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionType
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.data.repository.ITripRepository
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.DefaultDispatcherProvider
import io.pm.finlight.utils.DispatcherProvider
import io.pm.finlight.utils.SecureLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Domain UseCase that encapsulates SMS transaction deduplication, account resolution,
 * merchant fallback mapping, travel mode tag resolution, and transaction auto-persistence.
 *
 * Extracted from TransactionViewModel to allow ingestion services, background workers,
 * and ViewModels to auto-save transactions cleanly without depending on presentation state.
 */
class AutoSaveSmsTransactionUseCase(
    private val transactionRepository: ITransactionRepository,
    private val accountRepository: IAccountRepository,
    private val merchantMappingRepository: IMerchantMappingRepository,
    private val travelSettingsRepository: ITravelSettingsRepository? = null,
    private val resolveTravelModeTagUseCase: ResolveTravelModeTagUseCase? = null,
    private val dispatcherProvider: DispatcherProvider = DefaultDispatcherProvider(),
    private val tripRepository: ITripRepository? = null,
    private val appConfigRepository: IAppConfigRepository? = null,
) {
    companion object {
        private const val TAG = "AutoSaveSmsTxnUseCase"
    }

    constructor(
        context: Context,
        resolvedDb: AppDatabase? = null,
    ) : this(
        transactionRepository = ServiceLocator.provideTransactionRepository(context),
        accountRepository = ServiceLocator.provideAccountRepository(context),
        merchantMappingRepository = ServiceLocator.provideMerchantMappingRepository(context, resolvedDb),
        travelSettingsRepository = ServiceLocator.provideTravelSettingsRepository(context),
        resolveTravelModeTagUseCase = ResolveTravelModeTagUseCase(ServiceLocator.provideTagRepository(context)),
        dispatcherProvider = ServiceLocator.provideDispatcherProvider(context),
        tripRepository = ServiceLocator.provideTripRepository(context, resolvedDb),
        appConfigRepository = ServiceLocator.provideAppConfigRepository(context),
    )

    constructor(
        transactionRepository: ITransactionRepository,
        accountRepository: IAccountRepository,
        merchantMappingRepository: IMerchantMappingRepository,
        dispatcherProvider: DispatcherProvider,
    ) : this(
        transactionRepository = transactionRepository,
        accountRepository = accountRepository,
        merchantMappingRepository = merchantMappingRepository,
        travelSettingsRepository = null,
        resolveTravelModeTagUseCase = null,
        dispatcherProvider = dispatcherProvider,
    )

    /**
     * Executes the auto-save pipeline for a parsed [PotentialTransaction].
     *
     * @param potentialTxn The candidate transaction parsed from an SMS.
     * @param source The origin label to stamp on the transaction (e.g., "Auto-Captured", "Imported").
     * @param travelSettings Optional active travel settings. If null, resolved via [travelSettingsRepository].
     * @return True if the transaction was successfully saved, false if dropped or deduplicated.
     */
    suspend operator fun invoke(
        potentialTxn: PotentialTransaction,
        source: String = "Auto-Captured",
        travelSettings: TravelModeSettings? = null,
    ): Boolean {
        return withContext(dispatcherProvider.io) {
            try {
                if (!isSavable(potentialTxn)) {
                    return@withContext false
                }
                val activeTravelSettings =
                    travelSettings ?: travelSettingsRepository?.getCurrentTravelModeSettings()
                persist(
                    potentialTxn = potentialTxn,
                    source = source,
                    tagSettings = activeTravelSettings,
                    foreignSettings = null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SecureLog.e(TAG, "Failed to auto-save SMS transaction", e)
                false
            }
        }
    }

    /**
     * Routes [potentialTxn] through per-SMS-date travel currency rules and persists it when allowed.
     *
     * @param saveUnresolvedAsHome When true (explicit user force-save only), an `Unresolved` SMS
     *   during an international trip is saved unconverted instead of returning [SmsAutoSaveOutcome.SkippedUnresolved].
     */
    suspend fun saveWithCurrencyRouting(
        potentialTxn: PotentialTransaction,
        source: String,
        saveUnresolvedAsHome: Boolean = false,
    ): SmsAutoSaveOutcome =
        withContext(dispatcherProvider.io) {
            try {
                if (!isSavable(potentialTxn)) {
                    return@withContext SmsAutoSaveOutcome.NotSaved
                }

                val active = travelSettingsRepository?.getCurrentTravelModeSettings()
                val smsSettings =
                    if (tripRepository != null) {
                        ResolveCatchupTravelSettingsUseCase(tripRepository)(active, potentialTxn.date)
                    } else {
                        active
                    }
                val homeCurrency = appConfigRepository?.getHomeCurrency()?.first()
                val route =
                    if (homeCurrency == null) {
                        SmsCurrencyRoute.Home
                    } else {
                        SmsCurrencyRouter.route(
                            potentialTxn = potentialTxn,
                            travelSettings = smsSettings,
                            homeCurrency = homeCurrency,
                            atMillis = potentialTxn.date,
                        )
                    }

                val foreignSettings =
                    when (route) {
                        SmsCurrencyRoute.Home -> null
                        SmsCurrencyRoute.Foreign -> smsSettings
                        SmsCurrencyRoute.Unresolved ->
                            if (saveUnresolvedAsHome) {
                                null
                            } else {
                                return@withContext SmsAutoSaveOutcome.SkippedUnresolved
                            }
                    }

                if (persist(potentialTxn, source, tagSettings = smsSettings, foreignSettings = foreignSettings)) {
                    SmsAutoSaveOutcome.Saved
                } else {
                    SmsAutoSaveOutcome.NotSaved
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SecureLog.e(TAG, "Failed to auto-save routed SMS transaction", e)
                SmsAutoSaveOutcome.NotSaved
            }
        }

    private suspend fun isSavable(potentialTxn: PotentialTransaction): Boolean {
        if (potentialTxn.amount <= 0.0 || potentialTxn.amount.isNaN() || potentialTxn.amount.isInfinite()) {
            SecureLog.e(TAG, "Invalid transaction amount. Auto-save dropped.")
            return false
        }
        return !isDuplicateOrDeleted(potentialTxn)
    }

    private suspend fun persist(
        potentialTxn: PotentialTransaction,
        source: String,
        tagSettings: TravelModeSettings?,
        foreignSettings: TravelModeSettings?,
    ): Boolean {
        val accountName = SmsParser.sanitizeAccountName(potentialTxn.potentialAccount?.formattedName)
        val accountType = potentialTxn.potentialAccount?.accountType ?: "General"

        val account =
            try {
                accountRepository.findOrCreateByName(accountName, accountType)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SecureLog.e(TAG, "Auto-save failed: Could not find or create account (accountHash=${accountName.hashCode()})", e)
                return false
            }

        val finalAccountId = account.id

        val rawMerchant = potentialTxn.merchantName?.trim()
        val merchantName =
            if (!rawMerchant.isNullOrBlank() && !rawMerchant.equals("Unknown Merchant", ignoreCase = true)) {
                rawMerchant
            } else {
                // Merchant mapping fallback
                val senderMapping =
                    try {
                        merchantMappingRepository.allMappings.first().firstOrNull {
                            it.smsSender.equals(potentialTxn.smsSender, ignoreCase = true)
                        }?.merchantName?.trim()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        SecureLog.w(TAG, "Failed to resolve merchant mapping (senderHash=${potentialTxn.smsSender.hashCode()})", e)
                        null
                    }
                senderMapping?.takeIf { it.isNotBlank() } ?: rawMerchant?.takeIf { it.isNotBlank() } ?: "Unknown Merchant"
            }

        val originalDescription =
            potentialTxn.originalMerchantName?.takeIf { it.isNotBlank() && !it.equals("Unknown Merchant", ignoreCase = true) }
                ?: potentialTxn.merchantName?.takeIf { it.isNotBlank() && !it.equals("Unknown Merchant", ignoreCase = true) }
                ?: merchantName

        val rate = foreignSettings?.let(SmsCurrencyRouter::effectiveConversionRate)
        val transactionToSave =
            Transaction(
                description = merchantName,
                originalDescription = originalDescription,
                categoryId = potentialTxn.categoryId,
                amount = if (rate != null) potentialTxn.amount * rate else potentialTxn.amount,
                originalAmount = if (rate != null) potentialTxn.amount else null,
                currencyCode = if (rate != null) foreignSettings.currencyCode else null,
                conversionRate = rate,
                date = potentialTxn.date,
                accountId = finalAccountId,
                notes = null,
                transactionType =
                    TransactionType.fromStringOrNull(potentialTxn.transactionType)
                        ?: TransactionType.EXPENSE,
                sourceSmsId = potentialTxn.sourceSmsId,
                sourceSmsHash = potentialTxn.sourceSmsHash,
                source = source,
                smsSignature = potentialTxn.smsSignature,
                needsReview = potentialTxn.needsReview,
            )

        val finalTags =
            resolveTravelModeTagUseCase?.getFinalTags(
                transactionDate = transactionToSave.date,
                initialTags = emptySet(),
                travelSettings = tagSettings,
            ) ?: emptySet()

        val newId = transactionRepository.insertTransactionWithTags(transactionToSave, finalTags)
        if (newId <= 0L) {
            SecureLog.d(TAG, "Auto-save ignored or failed due to conflict (newId: $newId).")
            return false
        }
        return true
    }

    suspend fun isDuplicateOrDeleted(potentialTxn: PotentialTransaction): Boolean {
        val hash = potentialTxn.sourceSmsHash ?: return false

        // 1. Check existing transaction by current hash
        if (transactionRepository.existsBySmsHash(hash)) {
            SecureLog.d(TAG, "Transaction with matching sourceSmsHash already exists. Skipping auto-save.")
            return true
        }

        // 2. Check existing transaction by legacy hash
        val legacyHash = SmsParser.computeLegacySmsHash(potentialTxn.smsSender, potentialTxn.originalMessage)
        if (legacyHash.isNotBlank() && transactionRepository.existsBySmsHash(legacyHash)) {
            SecureLog.d(TAG, "Transaction with legacy sourceSmsHash already exists. Upgrading hash and skipping auto-save.")
            transactionRepository.updateSmsHashByLegacy(oldHash = legacyHash, newHash = hash)
            return true
        }

        // 3. Check deny-list (deleted transactions)
        val isCurrentDeleted = transactionRepository.existsDeletedSmsHash(hash)
        val isLegacyDeleted = legacyHash.isNotBlank() && transactionRepository.existsDeletedSmsHash(legacyHash)
        if (isCurrentDeleted || isLegacyDeleted) {
            SecureLog.d(TAG, "Transaction with sourceSmsHash was deleted by user. Skipping auto-save.")
            if (isLegacyDeleted) {
                transactionRepository.insertDeletedSmsHash(hash)
            }
            return true
        }

        return false
    }
}
