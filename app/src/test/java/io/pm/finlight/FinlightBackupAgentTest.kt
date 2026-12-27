package io.pm.finlight

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.*
import io.pm.finlight.data.DataExportService
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.NotificationHelper
import io.pm.finlight.utils.SecureLog
import io.pm.finlight.utils.arrangePendingRestore
import io.pm.finlight.utils.assertSnapshotBytes
import io.pm.finlight.utils.clearPendingRestore
import io.pm.finlight.utils.stubEmptyBackupExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class FinlightBackupAgentTest {
    @get:Rule
    var instantTaskExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher: TestDispatcher = UnconfinedTestDispatcher()

    private lateinit var context: Context
    private lateinit var agent: FinlightBackupAgent
    private lateinit var mockBackupSettingsRepository: IBackupSettingsRepository

    private fun resolveProjectFile(relativePath: String): File {
        val rootDir = File(System.getProperty("user.dir") ?: ".")
        val candidates =
            listOf(
                File(rootDir, "app/$relativePath"),
                File(rootDir, relativePath),
            )
        return candidates.firstOrNull { it.exists() }
            ?: throw IllegalStateException("Could not find $relativePath")
    }

    private fun collectRules(
        parent: Element,
        tagName: String,
        domain: String,
    ): Set<String> {
        val nodes = parent.getElementsByTagName(tagName)
        return buildSet {
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                if (el.getAttribute("domain") == domain) {
                    add(el.getAttribute("path"))
                }
            }
        }
    }

    /**
     * Asserts that [block] never backs up the raw (device-bound) database and keeps the legacy
     * secure prefs and the first-launch state out of backup.
     */
    private fun assertDatabaseAndSharedPrefRules(
        block: Element,
        label: String,
    ) {
        assertTrue("$label must not include the database domain", collectRules(block, "include", "database").isEmpty())
        val sharedPrefExcludes = collectRules(block, "exclude", "sharedpref")
        assertTrue("$label must exclude finlight_secure_prefs.xml", sharedPrefExcludes.contains("finlight_secure_prefs.xml"))
        assertTrue("$label must exclude finlight_internal_state.xml", sharedPrefExcludes.contains("finlight_internal_state.xml"))
    }

    /** Keys of the helpers registered on the agent's `BackupHelperDispatcher` (a `TreeMap<String, BackupHelper>`). */
    private fun registeredHelperKeys(agent: FinlightBackupAgent): Set<String> {
        val dispatcher =
            android.app.backup.BackupAgentHelper::class.java
                .getDeclaredField("mDispatcher")
                .apply { isAccessible = true }
                .get(agent)
        val helpers =
            dispatcher.javaClass
                .getDeclaredField("mHelpers")
                .apply { isAccessible = true }
                .get(dispatcher) as Map<*, *>
        return helpers.keys.map { it as String }.toSet()
    }

    private inline fun withTempStatePfds(block: (ParcelFileDescriptor, ParcelFileDescriptor) -> Unit) {
        val oldStateFile = File.createTempFile("old_state", ".tmp", context.cacheDir)
        val newStateFile = File.createTempFile("new_state", ".tmp", context.cacheDir)
        val oldPfd = ParcelFileDescriptor.open(oldStateFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val newPfd = ParcelFileDescriptor.open(newStateFile, ParcelFileDescriptor.MODE_READ_WRITE)
        val dispatcherField = android.app.backup.BackupAgentHelper::class.java.getDeclaredField("mDispatcher").apply { isAccessible = true }
        val originalDispatcher = dispatcherField.get(agent)
        val dispatcherClass = Class.forName("android.app.backup.BackupHelperDispatcher").kotlin
        // Replace dispatcher with a relaxed mock so super.onBackup succeeds in Robolectric
        // without hitting un-shadowed native BackupHelperDispatcher / FileBackupHelperBase NPEs.
        dispatcherField.set(agent, mockkClass(dispatcherClass, relaxed = true))
        try {
            block(oldPfd, newPfd)
        } finally {
            dispatcherField.set(agent, originalDispatcher)
            oldPfd.close()
            newPfd.close()
            oldStateFile.delete()
            newStateFile.delete()
        }
    }

    /**
     * Arranges [DataExportService.createBackupSnapshot] to throw [error], runs [invokeBackup] and asserts the
     * agent contains the failure: no throwable escapes, the system backup step still runs, and neither the
     * backup timestamp nor the success notification is produced.
     */
    private fun assertSystemBackupRunsAfterSnapshotError(
        label: String,
        error: Throwable,
        invokeBackup: () -> Unit,
    ) {
        coEvery { DataExportService.createBackupSnapshot(any()) } throws error
        stubBackupNotifications(enabled = true)

        invokeBackup()

        val errorLogs = ShadowLog.getLogsForTag("FinlightBackup").filter { it.type == Log.ERROR }
        assertTrue(
            "Snapshot failure must be logged with the original error",
            errorLogs.any { it.msg == "$label: Failed to create backup snapshot" && it.throwable?.javaClass == error.javaClass },
        )
        // A null output/state makes the super backup throw a caught NPE; this log proves the system step ran.
        assertTrue(errorLogs.any { it.msg.contains("$label: System backup helper failed") })
        coVerify(exactly = 0) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
        verify(exactly = 0) { NotificationHelper.showAutoBackupNotification(any(), any()) }
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        SecureLog.isDebugProvider = { true }
        ShadowLog.clear()
        // Use Robolectric to build the agent, which correctly handles the lifecycle and context attachment
        agent = Robolectric.buildBackupAgent(FinlightBackupAgent::class.java).create().get()

        mockkObject(DataExportService)
        coEvery { DataExportService.createBackupSnapshot(any()) } returns true

        mockBackupSettingsRepository = mockk(relaxed = true)
        every { mockBackupSettingsRepository.getAutoBackupEnabled() } returns flowOf(true)
        coEvery { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) } just runs
        ServiceLocator.setBackupSettingsRepository(mockBackupSettingsRepository)
    }

    private fun stubBackupNotifications(enabled: Boolean) {
        every { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns flowOf(enabled)
        mockkObject(NotificationHelper)
        every { NotificationHelper.showAutoBackupNotification(any(), any()) } just runs
    }

    private fun arrangeAutoBackup(enabled: Boolean) {
        every { mockBackupSettingsRepository.getAutoBackupEnabled() } returns flowOf(enabled)
        stubBackupNotifications(enabled = true)
    }

    private fun fullBackupOutput(flags: Int): FullBackupDataOutput =
        mockk<FullBackupDataOutput>(relaxed = true).also { every { it.transportFlags } returns flags }

    private fun keyValueOutput(flags: Int): BackupDataOutput =
        mockk<BackupDataOutput>(relaxed = true).also { every { it.transportFlags } returns flags }

    private fun assertCloudBackupSkipped(label: String) {
        coVerify(exactly = 0) { DataExportService.createBackupSnapshot(any()) }
        coVerify(exactly = 0) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
        verify(exactly = 0) { NotificationHelper.showAutoBackupNotification(any(), any()) }
        val logs = ShadowLog.getLogsForTag("FinlightBackup")
        assertFalse(
            "$label must not invoke system backup helper when cloud backup is skipped",
            logs.any { it.type == Log.ERROR && it.msg.contains("$label: System backup helper failed") },
        )
        assertTrue(
            "$label must log that cloud backup was skipped",
            logs.any { it.type == Log.INFO && it.msg == "$label: Automatic backup is off; skipping cloud backup." },
        )
    }

    private fun assertBackupRan(label: String) {
        coVerify(exactly = 1) { DataExportService.createBackupSnapshot(any()) }
        coVerify(exactly = 1) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
        verify(exactly = 1) { NotificationHelper.showAutoBackupNotification(any(), any()) }
        val logs = ShadowLog.getLogsForTag("FinlightBackup")
        assertFalse(
            "$label must not log system backup helper failure",
            logs.any { it.type == Log.ERROR && it.msg.contains("$label: System backup helper failed") },
        )
        assertFalse(
            "$label must not log that cloud backup was skipped",
            logs.any { it.type == Log.INFO && it.msg == "$label: Automatic backup is off; skipping cloud backup." },
        )
    }

    private fun assertTransferRan(label: String) {
        assertBackupRan(label)
        verify(exactly = 0) { mockBackupSettingsRepository.getAutoBackupEnabled() }
    }

    @After
    fun tearDown() {
        SecureLog.isDebugProvider = { BuildConfig.DEBUG }
        ShadowLog.clear()
        ServiceLocator.reset()
        unmockkAll()
        clearPendingRestore(context)
        Dispatchers.resetMain()
    }

    @Test
    fun `onCreate logs lifecycle via SecureLog and registers datastore and snapshot helpers`() {
        assertEquals(setOf("finlight_datastore_prefs", "finlight_files"), registeredHelperKeys(agent))

        val logs = ShadowLog.getLogsForTag("FinlightBackup")
        assertTrue(logs.any { it.type == Log.DEBUG && it.msg.contains("DataStore") })
        assertTrue(logs.any { it.type == Log.DEBUG && it.msg.contains("backup_snapshot") })

        // Verify release-mode SecureLog suppression (would fail if android.util.Log were called directly)
        ShadowLog.clear()
        SecureLog.isDebugProvider = { false }
        Robolectric.buildBackupAgent(FinlightBackupAgent::class.java).create().get()
        val releaseLogs = ShadowLog.getLogsForTag("FinlightBackup")
        assertTrue(releaseLogs.isEmpty())
    }

    @Test
    fun `onFullBackup skips snapshot transport timestamp and notification for a cloud backup when automatic backup is off`() =
        runTest {
            arrangeAutoBackup(enabled = false)

            agent.onFullBackup(null)

            assertCloudBackupSkipped("onFullBackup")
        }

    @Test
    fun `onFullBackup still skips a cloud backup with non-D2D transport flags when automatic backup is off`() =
        runTest {
            arrangeAutoBackup(enabled = false)

            agent.onFullBackup(fullBackupOutput(BackupAgent.FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED))

            assertCloudBackupSkipped("onFullBackup")
        }

    @Test
    fun `onFullBackup runs the full phone-to-phone transfer when automatic backup is off even with other transport flags set`() =
        runTest {
            arrangeAutoBackup(enabled = false)

            agent.onFullBackup(
                fullBackupOutput(
                    BackupAgent.FLAG_DEVICE_TO_DEVICE_TRANSFER or BackupAgent.FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED,
                ),
            )

            assertTransferRan("onFullBackup")
        }

    @Test
    fun `onFullBackup backs up when the automatic backup setting cannot be read`() =
        runTest {
            arrangeAutoBackup(enabled = false)
            every { mockBackupSettingsRepository.getAutoBackupEnabled() } returns
                flow { throw IllegalStateException("prefs unavailable") }

            agent.onFullBackup(fullBackupOutput(0))

            assertBackupRan("onFullBackup")
            assertTrue(
                ShadowLog.getLogsForTag("FinlightBackup")
                    .any { it.type == Log.ERROR && it.msg == "onFullBackup: Failed to read automatic backup setting" },
            )
        }

    @Test
    fun `onFullBackup backs up when reading the automatic backup setting times out`() =
        runTest {
            arrangeAutoBackup(enabled = false)
            every { mockBackupSettingsRepository.getAutoBackupEnabled() } returns
                flow { awaitCancellation() }
            agent.settingReadTimeoutMs = 50L

            agent.onFullBackup(fullBackupOutput(0))

            assertBackupRan("onFullBackup")
            assertTrue(
                ShadowLog.getLogsForTag("FinlightBackup")
                    .any { it.type == Log.ERROR && it.msg == "onFullBackup: Timed out reading automatic backup setting" },
            )
        }

    @Test
    fun `onBackup skips a cloud backup when automatic backup is off`() =
        runTest {
            arrangeAutoBackup(enabled = false)

            agent.onBackup(null, null, null)

            assertCloudBackupSkipped("onBackup")
        }

    @Test
    fun `onBackup skips a key-value cloud backup with non-D2D flags when automatic backup is off`() =
        runTest {
            arrangeAutoBackup(enabled = false)

            agent.onBackup(null, keyValueOutput(BackupAgent.FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED), null)

            assertCloudBackupSkipped("onBackup")
        }

    @Test
    fun `onBackup runs when automatic backup is off and the key-value output reports a phone-to-phone transfer`() =
        runTest {
            arrangeAutoBackup(enabled = false)

            withTempStatePfds { oldPfd, newPfd ->
                agent.onBackup(oldPfd, keyValueOutput(BackupAgent.FLAG_DEVICE_TO_DEVICE_TRANSFER), newPfd)
            }

            assertTransferRan("onBackup")
        }

    @Test
    @Config(sdk = [Build.VERSION_CODES.O_MR1])
    fun `backup callbacks treat every run as cloud below API 28`() =
        runTest {
            arrangeAutoBackup(enabled = false)

            agent.onFullBackup(mockk<FullBackupDataOutput>(relaxed = true))
            assertCloudBackupSkipped("onFullBackup")

            clearMocks(DataExportService, mockBackupSettingsRepository, NotificationHelper, answers = false)
            ShadowLog.clear()

            agent.onBackup(null, mockk<BackupDataOutput>(relaxed = true), null)
            assertCloudBackupSkipped("onBackup")
        }

    @Test
    fun `onFullBackup refreshes snapshot saves timestamp and invokes notification when enabled`() =
        runTest {
            coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns flowOf(true)
            mockkObject(NotificationHelper)
            every { NotificationHelper.showAutoBackupNotification(any(), any()) } just runs

            val timestampCaptor = slot<Long>()
            val currentTime = System.currentTimeMillis()
            val mockOutput = mockk<android.app.backup.FullBackupDataOutput>(relaxed = true)

            agent.onFullBackup(mockOutput)

            verify(exactly = 1) { mockBackupSettingsRepository.getAutoBackupEnabled() }

            coVerify(exactly = 1) { DataExportService.createBackupSnapshot(any()) }
            coVerify(exactly = 1) { mockBackupSettingsRepository.saveLastBackupTimestamp(capture(timestampCaptor)) }
            verify(exactly = 1) { NotificationHelper.showAutoBackupNotification(any(), any()) }
            assertTrue(
                "Timestamp should be very recent (within 1 second)",
                kotlin.math.abs(currentTime - timestampCaptor.captured) < 1000,
            )
            val logs = ShadowLog.getLogsForTag("FinlightBackup")
            assertTrue(logs.any { it.type == Log.INFO && it.msg == "onFullBackup: Last backup timestamp saved." })
            unmockkObject(NotificationHelper)
        }

    @Test
    fun `onFullBackup skips notification when snapshot creation returns false or super onFullBackup throws`() =
        runTest {
            coEvery { DataExportService.createBackupSnapshot(any()) } returns false
            coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns flowOf(true)
            mockkObject(NotificationHelper)
            every { NotificationHelper.showAutoBackupNotification(any(), any()) } just runs

            val mockOutput = mockk<android.app.backup.FullBackupDataOutput>(relaxed = true)
            agent.onFullBackup(mockOutput)

            coVerify(exactly = 1) { DataExportService.createBackupSnapshot(any()) }
            coVerify(exactly = 0) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
            verify(exactly = 0) { NotificationHelper.showAutoBackupNotification(any(), any()) }
            assertTrue(
                ShadowLog.getLogsForTag("FinlightBackup")
                    .any { it.type == Log.ERROR && it.msg.contains("Snapshot creation failed or timed out") },
            )

            // When snapshot succeeds but super.onFullBackup(null) throws NPE in Robolectric
            ShadowLog.clear()
            coEvery { DataExportService.createBackupSnapshot(any()) } returns true
            agent.onFullBackup(null)

            coVerify(exactly = 1) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
            verify(exactly = 0) { NotificationHelper.showAutoBackupNotification(any(), any()) }
            assertTrue(
                ShadowLog.getLogsForTag("FinlightBackup")
                    .any { it.type == Log.ERROR && it.msg.contains("onFullBackup: System backup helper failed") },
            )
            unmockkObject(NotificationHelper)
        }

    @Test
    fun `onFullBackup still runs system backup and skips success markers when snapshot throws UnsatisfiedLinkError`() =
        assertSystemBackupRunsAfterSnapshotError(
            label = "onFullBackup",
            error = UnsatisfiedLinkError("No implementation found for nativeOpen"),
        ) { agent.onFullBackup(null) }

    @Test
    fun `onBackup still runs system backup when snapshot throws a LinkageError`() =
        assertSystemBackupRunsAfterSnapshotError(
            label = "onBackup",
            error = ExceptionInInitializerError(),
        ) { agent.onBackup(null, null, null) }

    @Test
    fun `onFullBackup treats a snapshot RuntimeException as failure and still runs system backup`() =
        assertSystemBackupRunsAfterSnapshotError(
            label = "onFullBackup",
            error = IllegalStateException("snapshot failed"),
        ) { agent.onFullBackup(null) }

    @Test
    fun `performBackupWithSnapshot continues to super backup when saveLastBackupTimestamp throws`() =
        runTest {
            coEvery { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) } throws IllegalStateException("disk full")
            coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns flowOf(true)
            mockkObject(NotificationHelper)
            every { NotificationHelper.showAutoBackupNotification(any(), any()) } just runs

            val mockOutput = mockk<android.app.backup.FullBackupDataOutput>(relaxed = true)
            agent.onFullBackup(mockOutput)

            coVerify(exactly = 1) { DataExportService.createBackupSnapshot(any()) }
            verify(exactly = 1) { NotificationHelper.showAutoBackupNotification(any(), any()) }
            assertTrue(
                ShadowLog.getLogsForTag("FinlightBackup")
                    .any { it.type == Log.ERROR && it.msg.contains("Failed to save last backup timestamp") },
            )
            unmockkObject(NotificationHelper)
        }

    @Test
    fun `onBackup calls repository to save the current timestamp and refreshes snapshot`() =
        runTest {
            val timestampCaptor = slot<Long>()
            val currentTime = System.currentTimeMillis()

            withTempStatePfds { oldPfd, newPfd ->
                agent.onBackup(oldPfd, mockk<BackupDataOutput>(relaxed = true), newPfd)
            }

            coVerify(exactly = 1) { DataExportService.createBackupSnapshot(any()) }
            coVerify(exactly = 1) { mockBackupSettingsRepository.saveLastBackupTimestamp(capture(timestampCaptor)) }

            val capturedTimestamp = timestampCaptor.captured
            val timeDifference = kotlin.math.abs(currentTime - capturedTimestamp)
            assertTrue("Timestamp should be very recent (within 1 second)", timeDifference < 1000)

            val logs = ShadowLog.getLogsForTag("FinlightBackup")
            assertTrue(logs.any { it.type == Log.INFO && it.msg == "onBackup: Last backup timestamp saved." })
        }

    @Test
    fun `onBackup triggers notification when notifications enabled`() =
        runTest {
            coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns flowOf(true)
            mockkObject(NotificationHelper)
            every { NotificationHelper.showAutoBackupNotification(any(), any()) } just runs

            withTempStatePfds { oldPfd, newPfd ->
                agent.onBackup(oldPfd, mockk<BackupDataOutput>(relaxed = true), newPfd)
            }

            coVerify(exactly = 1) { DataExportService.createBackupSnapshot(any()) }
            val errLogs = ShadowLog.getLogsForTag("FinlightBackup").filter { it.type == Log.ERROR }.map { "${it.msg}: ${it.throwable}" }
            assertTrue("Unexpected error logs: $errLogs", errLogs.isEmpty())
            verify(exactly = 1) { NotificationHelper.showAutoBackupNotification(any(), any()) }
            unmockkObject(NotificationHelper)
        }

    @Test
    fun `backup keeps the waiting snapshot intact and still runs the transport`() =
        runTest {
            arrangePendingRestore(context)
            stubEmptyBackupExport()
            coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns flowOf(true)
            mockkObject(NotificationHelper)
            every { NotificationHelper.showAutoBackupNotification(any(), any()) } just runs

            withTempStatePfds { oldPfd, newPfd ->
                agent.onBackup(oldPfd, mockk<BackupDataOutput>(relaxed = true), newPfd)
            }

            assertSnapshotBytes(context)
            val errorLogs = ShadowLog.getLogsForTag("FinlightBackup").filter { it.type == Log.ERROR }
            assertFalse(errorLogs.any { it.msg.contains("onBackup: System backup helper failed") })
            assertEquals(1, errorLogs.count { it.msg.contains("onBackup: Snapshot creation failed or timed out.") })
            coVerify(exactly = 0) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
            verify(exactly = 0) { NotificationHelper.showAutoBackupNotification(any(), any()) }
        }

    @Test
    fun `onBackup does not trigger notification when notifications disabled`() =
        runTest {
            coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns flowOf(false)
            mockkObject(NotificationHelper)
            every { NotificationHelper.showAutoBackupNotification(any(), any()) } just runs

            withTempStatePfds { oldPfd, newPfd ->
                agent.onBackup(oldPfd, mockk<BackupDataOutput>(relaxed = true), newPfd)
            }

            coVerify(exactly = 1) { DataExportService.createBackupSnapshot(any()) }
            verify(exactly = 0) { NotificationHelper.showAutoBackupNotification(any(), any()) }
            unmockkObject(NotificationHelper)
        }

    @Test
    fun `onBackup completes cleanly when super onBackup throws or notification lookup fails`() =
        runTest {
            coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns
                flow { throw IllegalStateException("prefs unavailable") }

            // Null PFDs cause super.onBackup to throw NullPointerException, which agent must catch cleanly
            agent.onBackup(null, null, null)

            coVerify(exactly = 1) { DataExportService.createBackupSnapshot(any()) }
            coVerify(exactly = 1) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
            val errorLogs = ShadowLog.getLogsForTag("FinlightBackup").filter { it.type == Log.ERROR }
            assertTrue(errorLogs.any { it.msg.contains("onBackup: System backup helper failed") })
            assertFalse(errorLogs.any { it.msg.contains("Failed to send backup notification") })

            // With valid PFDs (transportOk == true), notification error must be caught and logged
            ShadowLog.clear()
            withTempStatePfds { oldPfd, newPfd ->
                agent.onBackup(oldPfd, mockk<BackupDataOutput>(relaxed = true), newPfd)
            }
            coVerify(exactly = 2) { DataExportService.createBackupSnapshot(any()) }
            coVerify(exactly = 2) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
            val secondErrorLogs = ShadowLog.getLogsForTag("FinlightBackup").filter { it.type == Log.ERROR }
            assertTrue(secondErrorLogs.any { it.msg.contains("Failed to send backup notification") })
        }

    @Test
    fun `onRestore handles restore process and logs via SecureLog`() {
        ShadowLog.clear()
        agent.onRestore(null, 1, null)
        val debugLogs = ShadowLog.getLogsForTag("FinlightBackup")
        assertTrue(debugLogs.any { it.type == Log.DEBUG && it.msg == "onRestore: Starting restore process..." })
        assertTrue(debugLogs.any { it.type == Log.DEBUG && it.msg == "onRestore: Restore process finished." })

        ShadowLog.clear()
        SecureLog.isDebugProvider = { false }
        val mockInput = mockk<BackupDataInput>()
        every { mockInput.readNextHeader() } throws RuntimeException("Corrupt stream")
        agent.onRestore(mockInput, 1, null)
        val releaseLogs = ShadowLog.getLogsForTag("FinlightBackup")
        assertFalse(releaseLogs.any { it.type == Log.DEBUG })
        assertTrue(releaseLogs.any { it.type == Log.ERROR && it.msg.contains("onRestore: System restore helper failed") })
    }

    @Test
    fun `androidManifest declares fullBackupOnly true with FinlightBackupAgent`() {
        val doc =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(resolveProjectFile("src/main/AndroidManifest.xml"))
        val application = doc.documentElement.getElementsByTagName("application").item(0) as Element
        assertTrue(application.getAttribute("android:fullBackupOnly") == "true")
        assertTrue(application.getAttribute("android:backupAgent") == ".FinlightBackupAgent")
    }

    @Test
    fun `backup_rules xml includes backup_snapshot and excludes sensitive and attachment files`() {
        val xmlFile = resolveProjectFile("src/main/res/xml/backup_rules.xml")
        val rawText = xmlFile.readText()
        assertFalse(rawText.contains("excluded from cloud backup to prevent unencrypted data leakage"))
        assertFalse(rawText.contains("Exclude plaintext backup snapshots from cloud Auto Backup"))

        val doc =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(xmlFile)
        val root = doc.documentElement

        val includes = collectRules(root, "include", "file")
        val excludes = collectRules(root, "exclude", "file")

        assertTrue(includes.contains("."))
        assertFalse(excludes.contains("backup_snapshot.gz"))
        assertTrue(excludes.contains("backup_snapshot.gz.tmp"))
        assertTrue(excludes.contains("finlight_secure.dat"))
        assertTrue(excludes.contains("attachments/"))
        assertTrue(excludes.contains("datastore/finlight_internal_state.preferences_pb"))
        assertDatabaseAndSharedPrefRules(root, "backup_rules")
    }

    @Test
    fun `data_extraction_rules xml includes snapshot in cloud-backup and attachments in device-transfer`() {
        val xmlFile = resolveProjectFile("src/main/res/xml/data_extraction_rules.xml")
        val rawText = xmlFile.readText()
        assertFalse(rawText.contains("excluding plaintext snapshots"))
        assertFalse(rawText.contains("excluded from cloud backup to prevent unencrypted data leakage"))

        val doc =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(xmlFile)
        val root = doc.documentElement

        val cloudBackup = root.getElementsByTagName("cloud-backup").item(0) as Element
        val cloudIncludes = collectRules(cloudBackup, "include", "file")
        val cloudExcludes = collectRules(cloudBackup, "exclude", "file")

        assertTrue(cloudIncludes.contains("."))
        assertFalse(cloudExcludes.contains("backup_snapshot.gz"))
        assertTrue(cloudExcludes.contains("backup_snapshot.gz.tmp"))
        assertTrue(cloudExcludes.contains("finlight_secure.dat"))
        assertTrue(cloudExcludes.contains("datastore/finlight_internal_state.preferences_pb"))
        assertTrue(cloudExcludes.contains("attachments/"))
        assertDatabaseAndSharedPrefRules(cloudBackup, "cloud-backup")

        val deviceTransfer = root.getElementsByTagName("device-transfer").item(0) as Element
        val transferIncludes = collectRules(deviceTransfer, "include", "file")
        val transferExcludes = collectRules(deviceTransfer, "exclude", "file")

        assertTrue(transferIncludes.contains("."))
        assertFalse(transferExcludes.contains("backup_snapshot.gz"))
        assertTrue(transferExcludes.contains("backup_snapshot.gz.tmp"))
        assertTrue(transferExcludes.contains("finlight_secure.dat"))
        assertTrue(transferExcludes.contains("datastore/finlight_internal_state.preferences_pb"))
        assertFalse(transferExcludes.contains("attachments/"))
        assertDatabaseAndSharedPrefRules(deviceTransfer, "device-transfer")
    }
}
