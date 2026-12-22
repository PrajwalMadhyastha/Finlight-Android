package io.pm.finlight.data.db

import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * CI Tripwire Test to ensure Database Migrations are always tested.
 *
 * This test parses:
 * 1. AppDatabase.kt -> to find the current `version = X`
 * 2. AppDatabaseMigrationTest.kt -> to find the highest tested migration `migrate...To(Y)`
 *
 * If current database version > max tested migration version, this test FAILS.
 * This prevents merging DB changes without corresponding migration tests.
 */
class DatabaseVersionSyncTest {
    @Test
    fun ensureDatabaseVersionHasMigrationTests() {
        val dbVersion = getDatabaseVersion()
        val maxMigrationTestVersion = getMaxTestedMigrationVersion()

        println("Calculated DB Version: $dbVersion")
        println("Max Tested Migration Version: $maxMigrationTestVersion")

        assertTrue(
            """
            🚨 SAFETY CHECK FAILED 🚨
            Database version is $dbVersion, but the highest migration test found is only for version $maxMigrationTestVersion.
            
            You have bumped the database version but haven't added a migration test in 'AppDatabaseMigrationTest.kt'.
            
            Please:
            1. Write a test for migration $maxMigrationTestVersion -> $dbVersion
            2. Or if this is a fresh install without migration, verify 'AppDatabaseMigrationTest.kt' is up to date.
            """.trimIndent(),
            maxMigrationTestVersion >= dbVersion,
        )
    }

    @Test
    fun ensureAppDatabaseDoesNotUseFallbackToDestructiveMigration() {
        val file = findFile("src/main/java/io/pm/finlight/data/db/AppDatabase.kt")
        val content = file.readText()
        assertFalse(
            "AppDatabase must NOT configure fallbackToDestructiveMigration() because it silently wipes user financial data on schema mismatch.",
            content.contains("fallbackToDestructiveMigration"),
        )
    }

    @Test
    fun allMigrations_provideRoomPathFromEveryVersionToCurrent() {
        val dbVersion = getDatabaseVersion()
        val migrations = allMigrations()
        val container =
            RoomDatabase.MigrationContainer().apply {
                addMigrations(migrations)
            }

        val gaps =
            (1 until dbVersion).filter { startVersion ->
                container.findMigrationPath(startVersion, dbVersion) == null
            }

        assertTrue(
            "Missing Room migration path to version $dbVersion for start versions: $gaps. " +
                "Add the missing migration(s) to AppDatabase.ALL_MIGRATIONS.",
            gaps.isEmpty(),
        )
    }

    @Test
    fun allMigrations_endAtCurrentDatabaseVersion() {
        val dbVersion = getDatabaseVersion()
        val maxEndVersion = allMigrations().maxOf { it.endVersion }
        assertEquals(
            "AppDatabase.ALL_MIGRATIONS max endVersion ($maxEndVersion) must match @Database version ($dbVersion).",
            dbVersion,
            maxEndVersion,
        )
    }

    @Test
    fun allMigrations_containsEveryDeclaredMigration() {
        val registered = allMigrations()
        val registeredPairs = registered.map { it.startVersion to it.endVersion }
        val duplicatePairs =
            registeredPairs
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys

        assertTrue(
            "AppDatabase.ALL_MIGRATIONS contains duplicate (startVersion to endVersion) entries: $duplicatePairs",
            duplicatePairs.isEmpty(),
        )

        val declared =
            AppDatabase::class.java.declaredFields
                .filter { Migration::class.java.isAssignableFrom(it.type) }
                .map { field ->
                    field.isAccessible = true
                    val migration = field.get(null) as? Migration
                    assertTrue("Declared migration field '${field.name}' is null.", migration != null)
                    field.name to migration!!
                }

        val unregistered =
            declared.filter { (_, migration) ->
                registered.none { it === migration }
            }.map { it.first }

        assertTrue(
            "Declared migration field(s) missing from AppDatabase.ALL_MIGRATIONS: $unregistered. " +
                "Register every migration in AppDatabase.ALL_MIGRATIONS.",
            unregistered.isEmpty(),
        )
    }

    @Test
    fun appDatabase_registersSharedMigrationList() {
        val content = findFile("src/main/java/io/pm/finlight/data/db/AppDatabase.kt").readText()
        val addMigrationsCount = Regex(Regex.escape(".addMigrations(")).findAll(content).count()

        assertEquals(
            "AppDatabase.kt must contain exactly one .addMigrations( call, found $addMigrationsCount.",
            1,
            addMigrationsCount,
        )
        assertTrue(
            "AppDatabase.kt must register migrations via .addMigrations(*ALL_MIGRATIONS).",
            content.contains(".addMigrations(*ALL_MIGRATIONS)"),
        )
    }

    private fun allMigrations(): List<Migration> {
        val raw: Array<Migration> = AppDatabase.ALL_MIGRATIONS
        return raw.toList().also { list ->
            list.forEachIndexed { index, migration ->
                @Suppress("SENSELESS_COMPARISON")
                if (migration == null) {
                    fail(
                        "AppDatabase.ALL_MIGRATIONS[$index] is null. " +
                            "Declare ALL_MIGRATIONS after all MIGRATION_x_y properties in AppDatabase.Companion.",
                    )
                }
            }
        }
    }

    private fun getDatabaseVersion(): Int {
        val file = findFile("src/main/java/io/pm/finlight/data/db/AppDatabase.kt")
        val regex = Regex("""version\s*=\s*(\d+)""")

        return file.useLines { lines ->
            lines.mapNotNull { line ->
                regex.find(line)?.groupValues?.get(1)?.toInt()
            }.firstOrNull()
        } ?: -1.also { fail("Could not parse 'version' from AppDatabase.kt") }
    }

    private fun getMaxTestedMigrationVersion(): Int {
        val file = findFile("src/androidTest/java/io/pm/finlight/data/db/AppDatabaseMigrationTest.kt")
        val regex = Regex("""migrate\d+To(\d+)""")

        return file.useLines { lines ->
            lines.mapNotNull { line ->
                regex.find(line)?.groupValues?.get(1)?.toInt()
            }.maxOrNull()
        } ?: 0.also { fail("Could not find any migration tests in AppDatabaseMigrationTest.kt") }
    }

    private fun findFile(relativePath: String): File {
        // Try paths relative to user.dir (which might be project root or module root)
        val possiblePaths =
            listOf(
                // If dir is 'app'
                relativePath,
                // If dir is project root
                "app/$relativePath",
                // If dir is somewhere else
                "../app/$relativePath",
            )

        for (path in possiblePaths) {
            val f = File(path)
            if (f.exists()) return f
        }

        fail("Could not find source file: $relativePath at location: ${File(".").absolutePath}")
        return File("")
    }
}
