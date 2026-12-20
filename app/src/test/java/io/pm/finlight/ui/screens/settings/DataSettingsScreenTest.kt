package io.pm.finlight.ui.screens.settings

import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.components.HelpContentRegistry
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class DataSettingsScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun createMockSettingsViewModel(
        lastBackupTimestamp: Long = 0L,
        showBackupSuccessDialog: Boolean = false,
    ): SettingsViewModel =
        mockk<SettingsViewModel>(relaxed = true).also { vm ->
            every { vm.appLockEnabled } returns MutableStateFlow(false)
            every { vm.healthCheckResult } returns MutableStateFlow(null)
            every { vm.isCheckingHealth } returns MutableStateFlow(false)
            every { vm.isRepairingDb } returns MutableStateFlow(false)
            every { vm.repairResultMessage } returns MutableStateFlow(null)
            every { vm.autoBackupEnabled } returns MutableStateFlow(false)
            every { vm.privacyModeEnabled } returns MutableStateFlow(false)
            every { vm.lastBackupTimestamp } returns MutableStateFlow(lastBackupTimestamp)
            every { vm.showBackupSuccessDialog } returns MutableStateFlow(showBackupSuccessDialog)
            every { vm.uiEvent } returns MutableSharedFlow()
        }

    @Test
    fun dataSettingsScreen_rendersCoreSecurityAndExportOptions() {
        val navController = mockk<NavController>(relaxed = true)
        val settingsViewModel = createMockSettingsViewModel(lastBackupTimestamp = 1_700_000_000_000L)

        composeTestRule.setContent {
            DataSettingsScreen(
                navController = navController,
                settingsViewModel = settingsViewModel,
            )
        }

        composeTestRule.onNodeWithText("Enable App Lock").assertExists()
        composeTestRule.onNodeWithText("Automatic Daily Backup").assertExists()
        composeTestRule.onNodeWithText("Backs up your data & settings to Google backup (excludes receipt photos)").assertExists()
        composeTestRule.onNodeWithText("Last backup:", substring = true).assertExists()
        composeTestRule.onNodeWithText("Google Drive", substring = true, ignoreCase = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Export Data (JSON)").assertExists()
    }

    @Test
    fun dataSettingsScreen_backupSnapshotSuccessDialogDescribesCloudAndD2dAccurately() {
        val navController = mockk<NavController>(relaxed = true)
        val settingsViewModel = createMockSettingsViewModel(showBackupSuccessDialog = true)

        composeTestRule.setContent {
            DataSettingsScreen(
                navController = navController,
                settingsViewModel = settingsViewModel,
            )
        }

        composeTestRule.onNodeWithText("Your local snapshot is ready.", substring = true).assertExists()
        composeTestRule.onNodeWithText("receipt photos are excluded from cloud backup", substring = true).assertExists()
        composeTestRule.onNodeWithText("phone-to-phone transfer", substring = true).assertExists()
        composeTestRule.onNodeWithText("Google Drive", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun helpContentRegistry_dataSettingsDescribesGoogleBackupAndPhotoExclusion() {
        val helpItem = HelpContentRegistry.content["data_settings"]
        assertNotNull("Expected help content for data_settings", helpItem)
        val body = helpItem!!.content
        assertTrue(body.contains("Google backup"))
        assertTrue(body.contains("receipt photos are excluded from cloud backup"))
        assertTrue(body.contains("phone-to-phone transfer"))
        assertFalse(body.contains("Google Drive", ignoreCase = true))
    }
}
