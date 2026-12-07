package io.pm.finlight

import android.app.backup.BackupDataInput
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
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

    private fun collectFileRules(
        parent: Element,
        tagName: String,
    ): Set<String> {
        val nodes = parent.getElementsByTagName(tagName)
        return buildSet {
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                if (el.getAttribute("domain") == "file") {
                    add(el.getAttribute("path"))
                }
            }
        }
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
        coEvery { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) } just runs
        ServiceLocator.setBackupSettingsRepository(mockBackupSettingsRepository)
    }

    @After
    fun tearDown() {
        SecureLog.isDebugProvider = { BuildConfig.DEBUG }
        ShadowLog.clear()
        ServiceLocator.reset()
        unmockkAll()
        Dispatchers.resetMain()
    }

    @Test
    fun `onCreate logs lifecycle via SecureLog and does not register snapshot helper`() {
        val logs = ShadowLog.getLogsForTag("FinlightBackup")
        assertTrue(logs.any { it.type == Log.DEBUG && it.msg.contains("DataStore") })
        assertFalse(logs.any { it.msg.contains("backup_snapshot") })

        // Verify release-mode SecureLog suppression (would fail if android.util.Log were called directly)
        ShadowLog.clear()
        SecureLog.isDebugProvider = { false }
        Robolectric.buildBackupAgent(FinlightBackupAgent::class.java).create().get()
        val releaseLogs = ShadowLog.getLogsForTag("FinlightBackup")
        assertTrue(releaseLogs.isEmpty())
    }

    @Test
    fun `onBackup calls repository to save the current timestamp without creating snapshot`() =
        runTest {
            val timestampCaptor = slot<Long>()
            val currentTime = System.currentTimeMillis()

            agent.onBackup(null, null, null)

            coVerify(exactly = 0) { DataExportService.createBackupSnapshot(any()) }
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

            agent.onBackup(null, null, null)

            coVerify(exactly = 0) { DataExportService.createBackupSnapshot(any()) }
            verify(exactly = 1) { NotificationHelper.showAutoBackupNotification(any(), any()) }
            unmockkObject(NotificationHelper)
        }

    @Test
    fun `onBackup does not trigger notification when notifications disabled`() =
        runTest {
            coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns flowOf(false)
            mockkObject(NotificationHelper)
            every { NotificationHelper.showAutoBackupNotification(any(), any()) } just runs

            agent.onBackup(null, null, null)

            verify(exactly = 0) { NotificationHelper.showAutoBackupNotification(any(), any()) }
            unmockkObject(NotificationHelper)
        }

    @Test
    fun `onBackup completes cleanly when super onBackup throws or succeeds without invoking createBackupSnapshot`() =
        runTest {
            coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns
                flow { throw IllegalStateException("prefs unavailable") }

            // Null PFDs cause super.onBackup to throw NullPointerException, which agent must catch cleanly
            agent.onBackup(null, null, null)

            coVerify(exactly = 0) { DataExportService.createBackupSnapshot(any()) }
            coVerify(exactly = 1) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
            val errorLogs = ShadowLog.getLogsForTag("FinlightBackup").filter { it.type == Log.ERROR }
            assertTrue(errorLogs.any { it.msg.contains("onBackup: System backup helper failed") })
            assertTrue(errorLogs.any { it.msg.contains("Failed to send backup notification") })

            // Also verify clean completion when super.onBackup succeeds with valid state PFDs
            val oldStateFile = File.createTempFile("old_state", ".tmp", context.cacheDir)
            val newStateFile = File.createTempFile("new_state", ".tmp", context.cacheDir)
            val oldPfd = ParcelFileDescriptor.open(oldStateFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val newPfd = ParcelFileDescriptor.open(newStateFile, ParcelFileDescriptor.MODE_READ_WRITE)
            try {
                coEvery { mockBackupSettingsRepository.getAutoBackupNotificationEnabled() } returns flowOf(false)
                agent.onBackup(oldPfd, null, newPfd)
                coVerify(exactly = 0) { DataExportService.createBackupSnapshot(any()) }
                coVerify(exactly = 2) { mockBackupSettingsRepository.saveLastBackupTimestamp(any()) }
            } finally {
                oldPfd.close()
                newPfd.close()
                oldStateFile.delete()
                newStateFile.delete()
            }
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
    fun `backup_rules xml excludes plaintext backup snapshots from cloud backup`() {
        val doc =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(resolveProjectFile("src/main/res/xml/backup_rules.xml"))
        val root = doc.documentElement

        val includes = collectFileRules(root, "include")
        val excludes = collectFileRules(root, "exclude")

        assertTrue(includes.contains("."))
        assertTrue(excludes.contains("backup_snapshot.gz"))
        assertTrue(excludes.contains("backup_snapshot.gz.tmp"))
        assertTrue(excludes.contains("finlight_secure.dat"))
        assertTrue(excludes.contains("attachments/"))
        assertTrue(excludes.contains("datastore/finlight_internal_state.preferences_pb"))
    }

    @Test
    fun `data_extraction_rules xml excludes plaintext snapshots from cloud backup and preserves them for device transfer`() {
        val doc =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(resolveProjectFile("src/main/res/xml/data_extraction_rules.xml"))
        val root = doc.documentElement

        val cloudBackup = root.getElementsByTagName("cloud-backup").item(0) as Element
        val cloudIncludes = collectFileRules(cloudBackup, "include")
        val cloudExcludes = collectFileRules(cloudBackup, "exclude")

        assertTrue(cloudIncludes.contains("."))
        assertTrue(cloudExcludes.contains("backup_snapshot.gz"))
        assertTrue(cloudExcludes.contains("backup_snapshot.gz.tmp"))
        assertTrue(cloudExcludes.contains("finlight_secure.dat"))
        assertTrue(cloudExcludes.contains("datastore/finlight_internal_state.preferences_pb"))
        assertTrue(cloudExcludes.contains("attachments/"))

        val deviceTransfer = root.getElementsByTagName("device-transfer").item(0) as Element
        val transferIncludes = collectFileRules(deviceTransfer, "include")
        val transferExcludes = collectFileRules(deviceTransfer, "exclude")

        assertTrue(transferIncludes.contains("."))
        assertFalse(transferExcludes.contains("backup_snapshot.gz"))
        assertFalse(transferExcludes.contains("backup_snapshot.gz.tmp"))
        assertTrue(transferExcludes.contains("finlight_secure.dat"))
        assertTrue(transferExcludes.contains("datastore/finlight_internal_state.preferences_pb"))
        assertTrue(transferExcludes.contains("attachments/"))
    }
}
