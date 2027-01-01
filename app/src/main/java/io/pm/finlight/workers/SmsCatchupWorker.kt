// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/workers/SmsCatchupWorker.kt
// REASON: FEATURE (Reliability Safety Net) — A periodic CoroutineWorker that
// automatically recovers SMS transactions that were missed by SmsReceiver for
// any reason (OS kill, Doze mode, process death, etc.).
//
// Runs every 4 hours. On each run it:
//  1. Queries the SMS inbox for messages from the last 48 hours.
//  2. Loads the set of already-known sourceSmsHashes from the DB.
//  3. Runs each SMS through the full parsing pipeline.
//  4. For any ParseResult.Success whose hash is not in the DB → saves it silently.
//
// Duplicates are NEVER created: the hash check (same guard used by SmsReceiver)
// ensures idempotency. Saves are completely silent — no notifications fired.
// =================================================================================
package io.pm.finlight.workers

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.pm.finlight.ParseResult
import io.pm.finlight.SmsMessage
import io.pm.finlight.SmsParser
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.domain.usecase.ResolveCatchupTravelSettingsUseCase
import io.pm.finlight.domain.usecase.ResolveTravelModeTagUseCase
import io.pm.finlight.domain.usecase.SmsCurrencyRoute
import io.pm.finlight.domain.usecase.SmsCurrencyRouter
import io.pm.finlight.ml.MlModelFactory
import io.pm.finlight.ml.NerExtractor
import io.pm.finlight.ml.SmsClassifier
import io.pm.finlight.utils.SecureLog
import io.pm.finlight.utils.SmsProviderHelper
import io.pm.finlight.utils.SmsTransactionSaver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

class SmsCatchupWorker(
    private val context: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {
    companion object {
        const val MAX_BATCH_SIZE = 150

        /** Maximum number of WorkManager-level retry attempts before permanently failing. */
        const val MAX_OUTER_RETRIES = 3
    }

    private val tag = "SmsCatchupWorker"

    /** Look back 48 hours for potentially missed SMS messages. */
    private val lookbackMs = 48L * 60 * 60 * 1000

    /** Cooldown buffer: leave real-time SMS from last 10 minutes to SmsProcessorWorker. */
    private val cooldownMs = 10L * 60 * 1000

    override suspend fun doWork(): Result {
        if (runAttemptCount >= MAX_OUTER_RETRIES) {
            SecureLog.e(tag, "SmsCatchupWorker exceeded max retries ($MAX_OUTER_RETRIES). Failing permanently.")
            return Result.failure()
        }
        SecureLog.d(tag, "Starting catch-up scan for missed SMS transactions...")

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            SecureLog.w(tag, "READ_SMS permission not granted. Skipping catch-up scan.")
            return Result.success()
        }

        return try {
            val settingsRepository = ServiceLocator.provideSettingsRepository(context)
            if (!settingsRepository.getSmsIngestionEnabled().first()) {
                SecureLog.d(tag, "SMS ingestion is disabled by user preference. Skipping catch-up scan.")
                return Result.success()
            }
            val tagRepository = ServiceLocator.provideTagRepository(context)
            val resolveTravelModeTagUseCase = ResolveTravelModeTagUseCase(tagRepository)
            val transactionRepository = ServiceLocator.provideTransactionRepository(context)
            val customSmsRuleRepository = ServiceLocator.provideCustomSmsRuleRepository(context)
            val merchantRenameRuleRepository = ServiceLocator.provideMerchantRenameRuleRepository(context)
            val ignoreRuleRepository = ServiceLocator.provideIgnoreRuleRepository(context)
            val merchantCategoryMappingRepository = ServiceLocator.provideMerchantCategoryMappingRepository(context)
            val smsParseTemplateRepository = ServiceLocator.provideSmsParseTemplateRepository(context)
            val mappingRepository = ServiceLocator.provideMerchantMappingRepository(context)
            val saver = SmsTransactionSaver(context, resolveTravelModeTagUseCase)
            val smsRepository = ServiceLocator.provideSmsRepository(context)
            val resolveCatchupTravelSettings =
                ResolveCatchupTravelSettingsUseCase(ServiceLocator.provideTripRepository(context))

            val now = System.currentTimeMillis()
            val endDate = now - cooldownMs
            val startDate = endDate - lookbackMs
            val allRecentSms: List<SmsMessage> =
                smsRepository.fetchAllSms(startDate = startDate, endDate = endDate)

            if (allRecentSms.isEmpty()) {
                SecureLog.d(tag, "No SMS messages found in the catch-up window. Nothing to catch up.")
                return Result.success()
            }

            // Load current hashes once — this is our duplicate guard.
            val existingSmsHashes = transactionRepository.getAllSmsHashes().first().toMutableSet()

            // Load deleted hashes — transactions the user intentionally removed should
            // never be re-created by this worker, even if their SMS reappears in the inbox.
            val deletedHashes = transactionRepository.getAllDeletedSmsHashes().toMutableSet()

            // Filter out already-saved/deleted SMS hashes BEFORE slicing so older unparsed messages
            // are not starved across cycles when inbox volume exceeds the batch cap.
            val unhandledSms =
                allRecentSms.filter { sms ->
                    val currentHash = SmsParser.computeSmsHash(sms.sender, sms.body)
                    val legacyHash = SmsParser.computeLegacySmsHash(sms.sender, sms.body)
                    val isKnown =
                        currentHash in existingSmsHashes || legacyHash in existingSmsHashes ||
                            currentHash in deletedHashes || legacyHash in deletedHashes
                    if (isKnown) {
                        if (legacyHash in existingSmsHashes) {
                            transactionRepository.updateSmsHashByLegacy(oldHash = legacyHash, newHash = currentHash)
                            existingSmsHashes.remove(legacyHash)
                            existingSmsHashes.add(currentHash)
                        }
                        if (legacyHash in deletedHashes) {
                            transactionRepository.insertDeletedSmsHash(currentHash)
                            deletedHashes.add(currentHash)
                        }
                        false
                    } else {
                        true
                    }
                }

            val recentSms: List<SmsMessage> = unhandledSms.take(MAX_BATCH_SIZE)

            if (recentSms.isEmpty()) {
                SecureLog.d(tag, "No unhandled SMS messages found in the catch-up window. Nothing to catch up.")
                return Result.success()
            }

            val existingMappings = mappingRepository.allMappings.first().associateBy({ it.smsSender }, { it.merchantName })

            // Pre-load all rules, mappings, and templates once before the loop to avoid redundant SQLite queries.
            val customRules = customSmsRuleRepository.getAllRules().first()
            val renameRules = merchantRenameRuleRepository.getAllRulesList()
            val renameRulesMap = renameRules.associateBy({ it.originalName.lowercase() }, { it.newName })
            val ignoreRules = ignoreRuleRepository.getEnabledRules()
            val categoryMappings = merchantCategoryMappingRepository.getAll()
            val categoryMappingsMap = categoryMappings.associateBy({ it.parsedName.lowercase() }, { it.categoryId })
            val allTemplates = smsParseTemplateRepository.getAllTemplates()
            val templatesBySignature = allTemplates.groupBy { it.templateSignature }

            val categoryFinderProvider = SmsProviderHelper.getCategoryFinderProvider()
            val customSmsRuleProvider = SmsProviderHelper.createPreCachedCustomSmsRuleProvider(customRules)
            val merchantRenameRuleProvider =
                SmsProviderHelper.createPreCachedMerchantRenameRuleProvider(renameRules, renameRulesMap)
            val ignoreRuleProvider = SmsProviderHelper.createPreCachedIgnoreRuleProvider(ignoreRules)
            val merchantCategoryMappingProvider =
                SmsProviderHelper.createPreCachedMerchantCategoryMappingProvider(categoryMappingsMap)
            val smsParseTemplateProvider =
                SmsProviderHelper.createPreCachedSmsParseTemplateProvider(allTemplates, templatesBySignature)

            // Load travel settings and home currency once for the entire scan batch.
            val travelSettings = settingsRepository.getCurrentTravelModeSettings()
            val homeCurrency = settingsRepository.getHomeCurrency().first()

            // Track hashes we save during this run so we don't double-save within one batch.
            val savedHashesThisRun = mutableSetOf<String>()
            var savedCount = 0

            // Load ML models once for the entire scan batch (more efficient than per-SMS).
            var classifier: SmsClassifier? = null
            var nerExtractor: NerExtractor? = null
            try {
                classifier = MlModelFactory.getClassifier(context)
                nerExtractor = MlModelFactory.getNerExtractor(context)

                for (sms in recentSms) {
                    if (isStopped) {
                        SecureLog.i(tag, "Worker stopped. Exiting catch-up processing loop early.")
                        break
                    }

                    val currentHash = SmsParser.computeSmsHash(sms.sender, sms.body)
                    val legacyHash = SmsParser.computeLegacySmsHash(sms.sender, sms.body)

                    // Fast-path guard: skip duplicate messages already processed in this batch BEFORE running expensive ML/NER models.
                    if (currentHash in savedHashesThisRun) {
                        continue
                    }

                    // Dynamic TOCTOU check against DB in case real-time worker saved it concurrently
                    if (transactionRepository.existsBySmsHash(currentHash) ||
                        transactionRepository.existsBySmsHash(legacyHash)
                    ) {
                        if (transactionRepository.existsBySmsHash(legacyHash)) {
                            transactionRepository.updateSmsHashByLegacy(oldHash = legacyHash, newHash = currentHash)
                        }
                        existingSmsHashes.add(currentHash)
                        continue
                    }

                    // --- HIERARCHY STEP 1: Custom rules ---
                    var parseResult =
                        SmsParser.parseWithOnlyCustomRules(
                            sms = sms,
                            customSmsRuleProvider = customSmsRuleProvider,
                            merchantRenameRuleProvider = merchantRenameRuleProvider,
                            merchantCategoryMappingProvider = merchantCategoryMappingProvider,
                            categoryFinderProvider = categoryFinderProvider,
                        )

                    // --- HIERARCHY STEP 2: ML pre-filter ---
                    if (parseResult == null) {
                        val confidence = classifier.classify(sms.body)
                        if (confidence < 0.1) continue // Not a transaction

                        // --- HIERARCHY STEP 3: NER + main parser ---
                        val nerEntities = nerExtractor.extract(sms.body)
                        SecureLog.d(tag, "NER extraction complete. Entity types found: ${nerEntities.keys}")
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
                                nerEntities = nerEntities,
                            )
                    }

                    if (parseResult !is ParseResult.Success) continue

                    val potentialTxn = parseResult.transaction
                    val txnHash = potentialTxn.sourceSmsHash ?: continue

                    if (txnHash in existingSmsHashes || txnHash in deletedHashes || txnHash in savedHashesThisRun) {
                        continue
                    }

                    if (transactionRepository.existsBySmsHash(txnHash)) {
                        existingSmsHashes.add(txnHash)
                        continue
                    }

                    // Route by the trip covering the SMS date: the active trip, or the stored
                    // international trip when the active settings were cleared or don't cover it.
                    val smsTravelSettings = resolveCatchupTravelSettings(travelSettings, potentialTxn.date)
                    val route =
                        SmsCurrencyRouter.route(
                            potentialTxn = potentialTxn,
                            travelSettings = smsTravelSettings,
                            homeCurrency = homeCurrency,
                            atMillis = potentialTxn.date,
                        )
                    if (route == SmsCurrencyRoute.Unresolved) {
                        SecureLog.d(tag, "Skipping unresolved currency SMS during international trip.")
                        continue
                    }

                    // Save silently — no notifications for catch-up transactions.
                    val newId =
                        saver.resolveAndSaveTransaction(
                            potentialTxn = potentialTxn,
                            isForeign = route == SmsCurrencyRoute.Foreign,
                            travelSettings = smsTravelSettings,
                            source = "Auto-Recovered",
                        )

                    if (newId != null) {
                        existingSmsHashes.add(txnHash)
                        savedHashesThisRun.add(txnHash)
                        savedCount++
                        SecureLog.d(tag, "Recovered missed transaction. ID: $newId")
                    }
                }
            } finally {
                try {
                    classifier?.close()
                } finally {
                    nerExtractor?.close()
                }
            }

            if (savedCount > 0) {
                SecureLog.i(tag, "Catch-up scan complete. Recovered $savedCount missed transaction(s).")
            } else {
                SecureLog.d(tag, "Catch-up scan complete. No missed transactions found.")
            }

            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (oom: OutOfMemoryError) {
            SecureLog.e(tag, "SmsCatchupWorker encountered OOM on attempt $runAttemptCount. Failing permanently.", oom)
            Result.failure()
        } catch (e: Exception) {
            SecureLog.e(tag, "SmsCatchupWorker failed (attempt $runAttemptCount): ${e.javaClass.simpleName}", e)
            if (runAttemptCount >= MAX_OUTER_RETRIES - 1) Result.failure() else Result.retry()
        }
    }
}
