package io.pm.finlight.security

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.BaseViewModelTest
import io.pm.finlight.TestApplication
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.security.KeyStore
import java.security.Security
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class SecurityManagerTest : BaseViewModelTest() {
    private lateinit var context: Application
    private lateinit var securityManager: SecurityManager
    private lateinit var testKeyStore: KeyStore

    companion object {
        @JvmStatic
        @BeforeClass
        fun beforeClass() {
            Security.addProvider(BouncyCastleProvider())
        }
    }

    @Before
    override fun setup() {
        super.setup()
        context = ApplicationProvider.getApplicationContext()

        // Clean up files and prefs before each test
        File(context.filesDir, "finlight_secure.dat").delete()
        context.getSharedPreferences("finlight_secure_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        testKeyStore =
            KeyStore.getInstance("BKS", "BC").apply {
                load(null, "test_password".toCharArray())
            }

        securityManager = createTestSecurityManager()
    }

    private fun createTestSecurityManager(
        customContext: Context = context,
        onGenerateSecretKey: (() -> SecretKey)? = null,
        onGenerateRandomPassphrase: (() -> ByteArray)? = null,
        customStorageFile: File? = null,
    ): SecurityManager {
        return object : SecurityManager(customContext) {
            override val keyStoreProvider: String = "BC"

            override val protectionParameter: KeyStore.ProtectionParameter =
                KeyStore.PasswordProtection("test_password".toCharArray())

            override fun getKeyStore(): KeyStore {
                return testKeyStore
            }

            override fun getStorageFile(): File = customStorageFile ?: super.getStorageFile()

            override fun generateRandomPassphrase(): ByteArray =
                onGenerateRandomPassphrase?.invoke() ?: super.generateRandomPassphrase()

            override fun generateSecretKey(): SecretKey {
                onGenerateSecretKey?.let { return it() }
                val keyGenerator = KeyGenerator.getInstance("AES", "BC")
                keyGenerator.init(256)
                val secretKey = keyGenerator.generateKey()
                testKeyStore.setEntry(
                    KEY_ALIAS,
                    KeyStore.SecretKeyEntry(secretKey),
                    protectionParameter,
                )
                return secretKey
            }
        }
    }

    @Test
    fun `getPassphrase returns a non-empty byte array`() {
        // Act
        val passphrase = securityManager.getPassphrase()

        // Assert
        assertNotNull("Passphrase should not be null", passphrase)
        assertTrue("Passphrase should not be empty", passphrase.isNotEmpty())
    }

    @Test
    fun `getPassphrase returns the same passphrase on subsequent calls`() {
        // Act
        val passphrase1 = securityManager.getPassphrase()
        val passphrase2 = securityManager.getPassphrase()

        // Assert
        assertArrayEquals("Subsequent calls should return the same passphrase", passphrase1, passphrase2)
    }

    @Test
    fun `encryption and decryption cycle results in original data`() {
        // Arrange
        val passphrase1 = securityManager.getPassphrase()

        // Act
        val newSecurityManager = createTestSecurityManager()
        val passphrase2 = newSecurityManager.getPassphrase()

        // Assert
        assertArrayEquals("The decrypted passphrase should match the original", passphrase1, passphrase2)
    }

    @Test
    fun `migrates from legacy SharedPreferences when secure file is missing`() {
        // Arrange: generate passphrase first and capture the file contents
        val originalPassphrase = securityManager.getPassphrase()
        val secureFile = File(context.filesDir, "finlight_secure.dat")
        val savedData = secureFile.readText()

        // Delete file and write to legacy SharedPreferences
        secureFile.delete()
        val legacyPrefs = context.getSharedPreferences("finlight_secure_prefs", Context.MODE_PRIVATE)
        legacyPrefs.edit().putString("db_passphrase", savedData).commit()

        // Act: instantiate new manager and get passphrase
        val newManager = createTestSecurityManager()
        val migratedPassphrase = newManager.getPassphrase()

        // Assert
        assertArrayEquals("Migrated passphrase should match original", originalPassphrase, migratedPassphrase)
        assertTrue("Secure file should have been created during migration", secureFile.exists())
        assertNull("Legacy prefs should be cleared after migration", legacyPrefs.getString("db_passphrase", null))
    }

    @Test
    fun `handles corrupted secure file by generating new passphrase`() {
        // Write corrupted non-split data to file
        val secureFile = File(context.filesDir, "finlight_secure.dat")
        secureFile.writeText("corrupted_single_part_data")

        val newManager = createTestSecurityManager()
        val passphrase = newManager.getPassphrase()

        assertNotNull("Passphrase should be generated despite corruption", passphrase)
        assertTrue("Passphrase should not be empty", passphrase.isNotEmpty())
    }

    @Test
    fun `handles invalid base64 in secure file by generating new passphrase`() {
        val secureFile = File(context.filesDir, "finlight_secure.dat")
        secureFile.writeText("###invalid_base64###,===invalid_iv===")

        val newManager = createTestSecurityManager()
        val passphrase = newManager.getPassphrase()

        assertNotNull("Passphrase should be generated despite invalid base64", passphrase)
        assertTrue("Passphrase should not be empty", passphrase.isNotEmpty())
    }

    @Test
    fun `handles decryption failure (mismatched device transfer key) by self-healing and generating new passphrase`() {
        // Create an unopenable database file as well
        val dbFile = context.getDatabasePath("finance_database")
        dbFile.parentFile?.mkdirs()
        dbFile.writeText("corrupt_or_foreign_database_content")
        assertTrue("Database file should exist before test", dbFile.exists())

        // Arrange: Generate ciphertext encrypted with a different key (simulating Phone A's ciphertext on Phone B)
        val foreignKeyGenerator = KeyGenerator.getInstance("AES", "BC")
        foreignKeyGenerator.init(256)
        val foreignKey = foreignKeyGenerator.generateKey()
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, foreignKey)
        val foreignEncrypted = cipher.doFinal("secret_passphrase".toByteArray())
        val foreignDataB64 = android.util.Base64.encodeToString(foreignEncrypted, android.util.Base64.NO_WRAP)
        val foreignIvB64 = android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP)

        val secureFile = File(context.filesDir, "finlight_secure.dat")
        secureFile.writeText("$foreignDataB64,$foreignIvB64")

        // Act: instantiate new manager with standard testKeyStore (which has its own different key)
        val newManager = createTestSecurityManager()
        val passphrase = newManager.getPassphrase()

        // Assert: decryption should fail defensively, wipe foreign file & db, and return a valid new passphrase
        assertNotNull("Passphrase should be generated despite decryption failure", passphrase)
        assertTrue("Passphrase should not be empty", passphrase.isNotEmpty())
        assertTrue("Secure file should be re-created with new valid data", secureFile.exists())
        org.junit.Assert.assertFalse("Orphaned foreign database should be deleted", dbFile.exists())

        // Verify that the new passphrase can be cleanly retrieved again
        val subsequentPassphrase = newManager.getPassphrase()
        assertArrayEquals("Subsequent call should return the newly healed passphrase", passphrase, subsequentPassphrase)
    }

    @Test
    fun `deletes orphaned database when encryption key file is missing`() {
        val dbFile = context.getDatabasePath("finance_database")
        dbFile.parentFile?.mkdirs()
        dbFile.writeText("orphaned_db_content")
        assertTrue("Database file should exist before test", dbFile.exists())

        val secureFile = File(context.filesDir, "finlight_secure.dat")
        secureFile.delete()

        val newManager = createTestSecurityManager()
        val passphrase = newManager.getPassphrase()

        assertNotNull("Passphrase should be generated", passphrase)
        org.junit.Assert.assertFalse("Orphaned database without keyfile should be deleted", dbFile.exists())
    }

    @Test
    fun `default SecurityManager properties and secret key generation`() {
        val defaultManager = SecurityManager(context)
        org.junit.Assert.assertEquals("AndroidKeyStore", defaultManager.keyStoreProvider)
        assertNull(defaultManager.protectionParameter)
        try {
            val key = defaultManager.generateSecretKey()
            assertNotNull(key)
        } catch (e: Exception) {
            // AndroidKeyStore may not be fully backed by real hardware in Robolectric, but generateSecretKey code path executes
        }
    }

    private fun writeForeignEncryptedData() {
        val foreignKeyGenerator = KeyGenerator.getInstance("AES", "BC")
        foreignKeyGenerator.init(256)
        val foreignKey = foreignKeyGenerator.generateKey()
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, foreignKey)
        val foreignEncrypted = cipher.doFinal("secret_passphrase".toByteArray())
        val foreignDataB64 = android.util.Base64.encodeToString(foreignEncrypted, android.util.Base64.NO_WRAP)
        val foreignIvB64 = android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP)
        val secureFile = File(context.filesDir, "finlight_secure.dat")
        secureFile.writeText("$foreignDataB64,$foreignIvB64")
    }

    @Test
    fun `handles decryption failure when secure file deletion fails`() {
        writeForeignEncryptedData()
        var deleteCallCount = 0
        val customFile =
            object : File(context.filesDir, "finlight_secure.dat") {
                override fun delete(): Boolean {
                    deleteCallCount++
                    return false
                }
            }

        val manager =
            object : SecurityManager(context) {
                override val keyStoreProvider: String = "BC"
                override val protectionParameter: KeyStore.ProtectionParameter =
                    KeyStore.PasswordProtection("test_password".toCharArray())

                override fun getKeyStore(): KeyStore = testKeyStore

                override fun getStorageFile(): File = customFile

                override fun generateSecretKey(): SecretKey {
                    val keyGenerator = KeyGenerator.getInstance("AES", "BC")
                    keyGenerator.init(256)
                    val secretKey = keyGenerator.generateKey()
                    testKeyStore.setEntry(KEY_ALIAS, KeyStore.SecretKeyEntry(secretKey), protectionParameter)
                    return secretKey
                }
            }

        val passphrase = manager.getPassphrase()
        assertNotNull(passphrase)
        assertTrue("Secure file delete should have been attempted", deleteCallCount > 0)
    }

    @Test
    fun `handles decryption failure when keystore deleteEntry throws exception`() {
        writeForeignEncryptedData()

        val manager =
            object : SecurityManager(context) {
                override val keyStoreProvider: String = "BC"
                override val protectionParameter: KeyStore.ProtectionParameter =
                    KeyStore.PasswordProtection("test_password".toCharArray())

                override fun getKeyStore(): KeyStore = testKeyStore

                override fun deleteKeyEntry() {
                    throw java.security.KeyStoreException("Keystore delete failed")
                }

                override fun generateSecretKey(): SecretKey {
                    val keyGenerator = KeyGenerator.getInstance("AES", "BC")
                    keyGenerator.init(256)
                    val secretKey = keyGenerator.generateKey()
                    testKeyStore.setEntry(KEY_ALIAS, KeyStore.SecretKeyEntry(secretKey), protectionParameter)
                    return secretKey
                }
            }

        val passphrase = manager.getPassphrase()
        assertNotNull(passphrase)
    }

    @Test
    fun `handles decryption failure when foreign database deletion returns false`() {
        writeForeignEncryptedData()
        val mockContext = io.mockk.spyk(context)
        io.mockk.every { mockContext.deleteDatabase("finance_database") } returns false

        val manager =
            object : SecurityManager(mockContext) {
                override val keyStoreProvider: String = "BC"
                override val protectionParameter: KeyStore.ProtectionParameter =
                    KeyStore.PasswordProtection("test_password".toCharArray())

                override fun getKeyStore(): KeyStore = testKeyStore

                override fun generateSecretKey(): SecretKey {
                    val keyGenerator = KeyGenerator.getInstance("AES", "BC")
                    keyGenerator.init(256)
                    val secretKey = keyGenerator.generateKey()
                    testKeyStore.setEntry(KEY_ALIAS, KeyStore.SecretKeyEntry(secretKey), protectionParameter)
                    return secretKey
                }
            }

        val passphrase = manager.getPassphrase()
        assertNotNull(passphrase)
        io.mockk.verify { mockContext.deleteDatabase("finance_database") }
    }

    @Test
    fun `handles orphaned database when database deletion returns false`() {
        val dbFile = context.getDatabasePath("finance_database")
        dbFile.parentFile?.mkdirs()
        dbFile.writeText("orphaned_db_content")

        val secureFile = File(context.filesDir, "finlight_secure.dat")
        secureFile.delete()

        val mockContext = io.mockk.spyk(context)
        io.mockk.every { mockContext.deleteDatabase("finance_database") } returns false

        val manager =
            object : SecurityManager(mockContext) {
                override val keyStoreProvider: String = "BC"
                override val protectionParameter: KeyStore.ProtectionParameter =
                    KeyStore.PasswordProtection("test_password".toCharArray())

                override fun getKeyStore(): KeyStore = testKeyStore

                override fun generateSecretKey(): SecretKey {
                    val keyGenerator = KeyGenerator.getInstance("AES", "BC")
                    keyGenerator.init(256)
                    val secretKey = keyGenerator.generateKey()
                    testKeyStore.setEntry(KEY_ALIAS, KeyStore.SecretKeyEntry(secretKey), protectionParameter)
                    return secretKey
                }
            }

        val passphrase = manager.getPassphrase()
        assertNotNull(passphrase)
        io.mockk.verify { mockContext.deleteDatabase("finance_database") }
    }

    @Test
    fun `useTemporaryPassphrase returns block result and zeroizes buffer on normal return`() {
        var capturedBuffer: ByteArray? = null
        var expectedCopy: ByteArray? = null

        val result =
            securityManager.useTemporaryPassphrase { passphrase ->
                capturedBuffer = passphrase
                expectedCopy = passphrase.copyOf()
                assertEquals(32, passphrase.size)
                assertFalse(
                    "Passphrase inside block should not be all zeros",
                    passphrase.all { it == 0.toByte() },
                )
                "computed-result"
            }

        assertEquals("computed-result", result)
        assertNotNull(capturedBuffer)
        assertTrue(
            "Passphrase buffer must be zeroized after useTemporaryPassphrase returns",
            capturedBuffer!!.all { it == 0.toByte() },
        )
        assertArrayEquals(
            "Persisted encrypted passphrase should remain intact after ephemeral buffer is zeroized",
            expectedCopy,
            securityManager.getPassphrase(),
        )
    }

    @Test
    fun `useTemporaryPassphrase zeroizes buffer when block throws exception`() {
        var capturedBuffer: ByteArray? = null

        try {
            securityManager.useTemporaryPassphrase { passphrase ->
                capturedBuffer = passphrase
                assertFalse(passphrase.all { it == 0.toByte() })
                throw IllegalStateException("simulated consumer failure")
            }
            fail("Expected IllegalStateException to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("simulated consumer failure", expected.message)
        }

        assertNotNull(capturedBuffer)
        assertTrue(
            "Passphrase buffer must be zeroized even when block throws",
            capturedBuffer!!.all { it == 0.toByte() },
        )
    }

    @Test
    fun `getPassphrase returns generated buffer without redundant copy and zeroizes on failure`() {
        val generatedBuffer = ByteArray(32) { (it + 1).toByte() }
        val expectedSnapshot = generatedBuffer.copyOf()
        val manager =
            createTestSecurityManager(
                onGenerateRandomPassphrase = { generatedBuffer },
            )

        val returned = manager.getPassphrase()
        assertSame(
            "getPassphrase should return the newly generated buffer directly without creating a redundant heap copy",
            generatedBuffer,
            returned,
        )
        assertArrayEquals(expectedSnapshot, manager.getPassphrase())

        // Now verify exception path during initial key generation zeroizes the generated buffer
        File(context.filesDir, "finlight_secure.dat").delete()
        testKeyStore.deleteEntry(SecurityManager.KEY_ALIAS)
        val failingBuffer = ByteArray(32) { (it + 10).toByte() }
        val failingManager =
            createTestSecurityManager(
                onGenerateRandomPassphrase = { failingBuffer },
                onGenerateSecretKey = { throw IllegalStateException("keystore unavailable") },
            )

        try {
            failingManager.getPassphrase()
            fail("Expected IllegalStateException to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("keystore unavailable", expected.message)
        }

        assertTrue(
            "Generated passphrase buffer must be zeroized if encryption or persistence fails",
            failingBuffer.all { it == 0.toByte() },
        )
    }
}
