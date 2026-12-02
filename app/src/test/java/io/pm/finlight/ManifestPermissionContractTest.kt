package io.pm.finlight

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * Verifies manifest least-privilege security posture: Finlight is strictly offline
 * and must never declare or merge the android.permission.INTERNET permission.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class ManifestPermissionContractTest {
    private val manifestFile by lazy {
        val rootDir = File(System.getProperty("user.dir") ?: ".")
        val candidates =
            listOf(
                File(rootDir, "app/src/main/AndroidManifest.xml"),
                File(rootDir, "src/main/AndroidManifest.xml"),
            )
        candidates.firstOrNull { it.exists() }
            ?: throw IllegalStateException("Could not find app/src/main/AndroidManifest.xml")
    }

    @Test
    fun `source AndroidManifest does not declare INTERNET permission`() {
        val content = manifestFile.readText()
        assertFalse(
            "AndroidManifest.xml must not declare android.permission.INTERNET",
            content.contains(Manifest.permission.INTERNET),
        )
    }

    @Test
    fun `merged application manifest does not request INTERNET permission`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        @Suppress("DEPRECATION")
        val packageInfo =
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_PERMISSIONS,
            )
        val requestedPermissions = packageInfo.requestedPermissions?.toList().orEmpty()
        assertFalse(
            "Merged manifest must not include android.permission.INTERNET (found: $requestedPermissions)",
            requestedPermissions.contains(Manifest.permission.INTERNET),
        )
    }
}
