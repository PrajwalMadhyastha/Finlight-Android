package io.pm.finlight.data

import io.pm.finlight.data.model.AppDataBackup
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementDescriptors
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalSerializationApi::class)
class BackupCoverageGuardTest {
    companion object {
        /**
         * Keys intentionally excluded from AppDataBackup because they are device-local,
         * internal lifecycle state, or ephemeral UI metadata.
         */
        private val INTERNAL_KEYS =
            mapOf(
                "is_first_launch_complete" to "Internal lifecycle flag tracking first-launch restore completion",
                "snapshot_import_attempted" to
                    "Internal marker: a first-launch import of the restored snapshot was attempted and the pending restore has not durably ended",
                "has_seen_onboarding" to "Device-local onboarding completion state",
                "last_backup_timestamp" to "Device-local timestamp of the last backup run",
                "ignore_rules_checksum" to "Internal cache checksum for ignore rules sync",
                "last_surplus_prompt_year" to "Internal UI prompt throttling metadata",
                "last_surplus_prompt_month" to "Internal UI prompt throttling metadata",
                "notified_pattern_signatures" to "Internal deduplication set for already-shown pattern notifications",
                "last_month_summary_dismissed_" to "Dynamic prefix tracking dismissed monthly summary cards",
                "finlight_secure_prefs" to "Legacy device-bound Keystore SharedPreferences file",
            )
    }

    private fun resolveProjectFile(relativePath: String): File {
        val rootDir = File(System.getProperty("user.dir") ?: ".")
        val candidates =
            listOf(
                File(rootDir, "app/$relativePath"),
                File(rootDir, relativePath),
            )
        return candidates.firstOrNull { it.exists() }
            ?: throw IllegalStateException("Could not find $relativePath from ${rootDir.absolutePath}")
    }

    @Test
    fun `every Room entity in AppDatabase is exported as a list property in AppDataBackup`() {
        val dbSource = resolveProjectFile("src/main/java/io/pm/finlight/data/db/AppDatabase.kt").readText()
        val entitiesMatch =
            Regex("""@Database\s*\([\s\S]*?entities\s*=\s*\[([\s\S]*?)\]""").find(dbSource)
                ?: throw AssertionError("Could not parse @Database(entities = [...]) in AppDatabase.kt")
        val entityNames =
            Regex("""\b([A-Za-z0-9_]+)::class\b""")
                .findAll(entitiesMatch.groupValues[1])
                .map { it.groupValues[1] }
                .toSet()

        assertTrue("Expected at least 20 Room entities in AppDatabase, found ${entityNames.size}", entityNames.size >= 20)

        val descriptor = AppDataBackup.serializer().descriptor
        val backedUpListElementTypes =
            (0 until descriptor.elementsCount)
                .mapNotNull { index ->
                    val fieldDesc: SerialDescriptor = descriptor.getElementDescriptor(index)
                    if (fieldDesc.serialName.startsWith("kotlin.collections.ArrayList") ||
                        fieldDesc.serialName.startsWith("kotlin.collections.List")
                    ) {
                        fieldDesc.elementDescriptors.firstOrNull()?.serialName?.substringAfterLast(".")
                    } else {
                        null
                    }
                }.toSet()

        val missingEntities = entityNames - backedUpListElementTypes
        assertTrue(
            "Room entities missing from AppDataBackup: $missingEntities",
            missingEntities.isEmpty(),
        )
    }

    @Test
    fun `every DataStore and SharedPreferences key is covered by DataExportService or INTERNAL_KEYS allowlist`() {
        val repoDir = resolveProjectFile("src/main/java/io/pm/finlight/data/repository")
        val mainSrcDir = resolveProjectFile("src/main/java")
        val dataExportSource = resolveProjectFile("src/main/java/io/pm/finlight/data/DataExportService.kt").readText()

        val discoveredKeys = mutableSetOf<String>()

        // 1. Collect all DataStore keys from repository files
        repoDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val content = file.readText()
            val constants =
                Regex("""const\s+val\s+([A-Za-z0-9_]+)\s*=\s*"([^"]+)"""")
                    .findAll(content)
                    .associate { it.groupValues[1] to it.groupValues[2] }

            // Direct string literals inside *PreferencesKey("...")
            Regex("""[a-zA-Z]+PreferencesKey\(\s*"([^"]+)"\s*\)""")
                .findAll(content)
                .forEach { discoveredKeys.add(it.groupValues[1]) }

            // Constant references inside *PreferencesKey(CONST_NAME + ...)
            Regex("""[a-zA-Z]+PreferencesKey\(\s*([A-Z0-9_]+)""")
                .findAll(content)
                .forEach { match ->
                    val constName = match.groupValues[1]
                    constants[constName]?.let { discoveredKeys.add(it) }
                }

            // Dynamic overall_budget_ prefix in BudgetSettingsRepository
            if (content.contains("fun getBudgetKey(")) {
                Regex(""""(overall_budget_)""")
                    .findAll(content)
                    .forEach { discoveredKeys.add(it.groupValues[1]) }
            }
        }

        // 2. Collect SharedPreferences names across src/main/java
        val globalConstants =
            mainSrcDir.walkTopDown().filter { it.isFile && it.extension == "kt" }
                .flatMap { file ->
                    Regex("""const\s+val\s+([A-Za-z0-9_]+)\s*=\s*"([^"]+)"""")
                        .findAll(file.readText())
                        .map { it.groupValues[1] to it.groupValues[2] }
                }.toMap()

        mainSrcDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val content = file.readText()
            Regex("""getSharedPreferences\(\s*"([^"]+)"""")
                .findAll(content)
                .forEach { discoveredKeys.add(it.groupValues[1]) }
            Regex("""getSharedPreferences\(\s*([A-Z0-9_]+)""")
                .findAll(content)
                .forEach { match ->
                    globalConstants[match.groupValues[1]]?.let { discoveredKeys.add(it) }
                }
        }

        assertTrue("Expected to discover at least 30 preference keys, found ${discoveredKeys.size}", discoveredKeys.size >= 30)

        // Ensure every non-internal key is both read in buildBackupData and written in restore helpers
        val buildBackupSection = dataExportSource.substringAfter("internal suspend fun buildBackupData(").substringBefore("suspend fun exportToJson(")
        val restoreSection = dataExportSource.substringAfter("private suspend fun restorePreferences(").substringBefore("suspend fun exportToCsvString(")

        val missingFromExport = mutableSetOf<String>()
        val missingFromRestore = mutableSetOf<String>()

        discoveredKeys.forEach { key ->
            if (key in INTERNAL_KEYS) return@forEach
            val quotedKey = "\"$key"
            if (!buildBackupSection.contains(quotedKey)) {
                missingFromExport.add(key)
            }
            if (!restoreSection.contains(quotedKey)) {
                missingFromRestore.add(key)
            }
        }

        assertTrue(
            "Preference keys missing from DataExportService.buildBackupData (or INTERNAL_KEYS): $missingFromExport",
            missingFromExport.isEmpty(),
        )
        assertTrue(
            "Preference keys missing from DataExportService restore helpers (or INTERNAL_KEYS): $missingFromRestore",
            missingFromRestore.isEmpty(),
        )
    }
}
