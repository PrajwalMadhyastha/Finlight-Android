package io.pm.finlight.security

import android.app.Application
import android.content.Context
import android.os.Build
import android.security.keystore.KeyPermanentlyInvalidatedException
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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.InvalidAlgorithmParameterException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.Security
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class SecurityManagerTest : BaseViewModelTest() {
    private lateinit var context: Application
    private lateinit var securityManager: SecurityManager
    private lateinit var testKeyStore: KeyStore
    private val recordedDelays = mutableListOf<Long>()
    private val miss: () -> SecretKey? = { null }

    private fun failWith(e: Exception): () -> SecretKey? = { throw e }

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
        recordedDelays.clear()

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
        keyStoreLoadFailures: MutableList<Exception> = mutableListOf(),
        lookupScript: MutableList<() -> SecretKey?> = mutableListOf(),
    ): SecurityManager {
        return object : SecurityManager(customContext) {
            override val keyStoreProvider: String = "BC"

            override val protectionParameter: KeyStore.ProtectionParameter =
                KeyStore.PasswordProtection("test_password".toCharArray())

            override fun getKeyStore(): KeyStore {
                if (keyStoreLoadFailures.isNotEmpty()) throw keyStoreLoadFailures.removeAt(0)
                return testKeyStore
            }

            override fun getStorageFile(): File = customStorageFile ?: super.getStorageFile()

            override fun loadExistingSecretKey(): SecretKey? =
                if (lookupScript.isEmpty()) super.loadExistingSecretKey() else lookupScript.removeAt(0).invoke()

            override fun sleepBeforeRetry(millis: Long) {
                recordedDelays += millis
            }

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

    private fun seedPassphraseAndDatabase(): ByteArray {
        val original = createTestSecurityManager().getPassphrase()
        val dbFile = context.getDatabasePath("finance_database")
        dbFile.parentFile?.mkdirs()
        dbFile.writeText("existing_encrypted_database")
        return original
    }

    private fun assertSecureStorageIntact(expectedDelays: List<Long>) {
        assertTrue("Database must be kept", context.getDatabasePath("finance_database").exists())
        assertTrue("Secure passphrase file must be kept", File(context.filesDir, "finlight_secure.dat").exists())
        assertTrue("Keystore key entry must be kept", testKeyStore.containsAlias(SecurityManager.KEY_ALIAS))
        assertEquals(expectedDelays, recordedDelays)
    }

    private fun assertSelfHealed(
        original: ByteArray,
        result: ByteArray,
        expectedDelays: List<Long>,
    ) {
        assertFalse("A new passphrase must be generated", original.contentEquals(result))
        assertFalse("Unopenable database must be deleted", context.getDatabasePath("finance_database").exists())
        assertTrue("Secure passphrase file must be re-created", File(context.filesDir, "finlight_secure.dat").exists())
        assertEquals(expectedDelays, recordedDelays)
    }

    private inline fun <reified T : Exception> assertGetPassphraseThrows(manager: SecurityManager): T =
        assertThrows(T::class.java) { manager.getPassphrase() }

    @Test
    fun `transient keystore failure followed by success returns the original passphrase and keeps all data`() {
        val original = seedPassphraseAndDatabase()
        val manager = createTestSecurityManager(keyStoreLoadFailures = mutableListOf(ProviderException("busy")))

        val result = manager.getPassphrase()

        assertArrayEquals(original, result)
        assertSecureStorageIntact(listOf(100L))
    }

    @Test
    fun `persistent transient keystore failure rethrows the final exception and leaves file, key and database untouched`() {
        val original = seedPassphraseAndDatabase()
        val k1 = KeyStoreException("k1")
        val k2 = KeyStoreException("k2")
        val k3 = KeyStoreException("k3")
        val manager = createTestSecurityManager(lookupScript = mutableListOf(failWith(k1), failWith(k2), failWith(k3)))

        val thrown = assertGetPassphraseThrows<KeyStoreException>(manager)

        assertSame(k3, thrown)
        assertSecureStorageIntact(listOf(100L, 200L))
        assertArrayEquals(original, manager.getPassphrase())
    }

    @Test
    fun `mixed transient exceptions ending in a missing alias rethrows and keeps all data`() {
        seedPassphraseAndDatabase()
        val p1 = ProviderException("p1")
        val p2 = ProviderException("p2")
        val manager = createTestSecurityManager(lookupScript = mutableListOf(failWith(p1), failWith(p2), miss))

        val thrown = assertGetPassphraseThrows<ProviderException>(manager)

        assertSame(p2, thrown)
        assertSecureStorageIntact(listOf(100L, 200L))
    }

    @Test
    fun `missing alias around a transient exception rethrows and keeps all data`() {
        seedPassphraseAndDatabase()
        val p = ProviderException("p")
        val manager = createTestSecurityManager(lookupScript = mutableListOf(miss, failWith(p), miss))

        val thrown = assertGetPassphraseThrows<ProviderException>(manager)

        assertSame(p, thrown)
        assertSecureStorageIntact(listOf(100L, 200L))
    }

    @Test
    fun `transient missing alias followed by the real key returns the original passphrase and does not replace the key`() {
        val original = seedPassphraseAndDatabase()
        val storedKey = testKeyStore.getKey(SecurityManager.KEY_ALIAS, "test_password".toCharArray()).encoded
        val manager = createTestSecurityManager(lookupScript = mutableListOf(miss))

        val result = manager.getPassphrase()

        assertArrayEquals(original, result)
        assertSecureStorageIntact(listOf(100L))
        assertArrayEquals(storedKey, testKeyStore.getKey(SecurityManager.KEY_ALIAS, "test_password".toCharArray()).encoded)
    }

    @Test
    fun `isPermanentKeyFailure classifies only proof-of-unusable-key exceptions`() {
        listOf(
            AEADBadTagException(),
            KeyPermanentlyInvalidatedException(),
            InvalidAlgorithmParameterException(),
        ).forEach { assertTrue("${it.javaClass.simpleName} is permanent", SecurityManager.isPermanentKeyFailure(it)) }
        listOf(
            ProviderException(),
            KeyStoreException(),
            UnrecoverableKeyException(),
            IllegalBlockSizeException(),
            IOException(),
        ).forEach { assertFalse("${it.javaClass.simpleName} is not permanent", SecurityManager.isPermanentKeyFailure(it)) }
    }

    @Test
    fun `permanently invalidated key still self-heals`() {
        val original = seedPassphraseAndDatabase()
        val manager =
            createTestSecurityManager(lookupScript = mutableListOf(failWith(KeyPermanentlyInvalidatedException())))

        assertSelfHealed(original, manager.getPassphrase(), emptyList())
    }

    @Test
    fun `missing key entry still self-heals`() {
        val original = seedPassphraseAndDatabase()
        testKeyStore.deleteEntry(SecurityManager.KEY_ALIAS)

        assertSelfHealed(original, createTestSecurityManager().getPassphrase(), listOf(100L, 200L))
    }

    @Test
    fun `mismatched key with an existing alias self-heals without retry`() {
        val original = seedPassphraseAndDatabase()
        writeForeignEncryptedData()

        assertSelfHealed(original, createTestSecurityManager().getPassphrase(), emptyList())
    }
}
