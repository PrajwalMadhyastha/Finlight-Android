// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/security/SecurityManager.kt
// REASON: NEW FILE - This class encapsulates all logic for database encryption.
// It handles the generation of a secure passphrase and its storage within the
// hardware-backed Android Keystore, providing a secure, transparent method for
// encrypting the Room database at rest.
// =================================================================================
package io.pm.finlight.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages the creation, storage, and retrieval of the database encryption key.
 * This class uses the Android Keystore system to securely store the key,
 * making the encryption process transparent to the user.
 */
open class SecurityManager(private val context: Context) {
    companion object {
        private const val TAG = "SecurityManager"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        internal const val KEY_ALIAS = "finlight_db_key" // Made internal for test access
        private const val LEGACY_PREFS_NAME = "finlight_secure_prefs"
        private const val PREF_ENCRYPTED_PASSPHRASE = "db_passphrase"
        private const val SECURE_STORAGE_FILE = "finlight_secure.dat"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }

    internal open val keyStoreProvider: String = ANDROID_KEYSTORE
    internal open val protectionParameter: KeyStore.ProtectionParameter? = null
    private val keyStore: KeyStore by lazy { getKeyStore() }

    /**
     * Executes [block] with the database passphrase and deterministically zeroizes
     * the passphrase buffer in memory once [block] completes or throws.
     */
    inline fun <T> useTemporaryPassphrase(block: (ByteArray) -> T): T {
        val passphrase = getPassphrase()
        return try {
            block(passphrase)
        } finally {
            passphrase.fill(0)
        }
    }

    /**
     * Retrieves the database passphrase. If it doesn't exist, it generates a new one.
     * @return The passphrase as a ByteArray.
     */
    fun getPassphrase(): ByteArray {
        val encryptedPassphrase = getEncryptedPassphrase()
        if (encryptedPassphrase != null) {
            try {
                return decrypt(encryptedPassphrase)
            } catch (e: Exception) {
                // If the key in Keystore cannot decrypt the data (e.g. after a device transfer,
                // backup restore on a different device, or key invalidation), defensively clean
                // up the unreadable file, stale Keystore entry, and delete any database file
                // that cannot be opened with the foreign key.
                Log.w(
                    TAG,
                    "Failed to decrypt existing passphrase. Possible device transfer or key invalidation. Resetting secure storage.",
                    e,
                )
                val fileDeleted = getStorageFile().delete()
                if (!fileDeleted) {
                    Log.w(TAG, "Failed to delete secure storage file during reset.")
                }
                try {
                    deleteKeyEntry()
                } catch (deleteEntryException: Exception) {
                    Log.w(TAG, "Failed to delete key alias from Keystore", deleteEntryException)
                }
                if (!context.deleteDatabase("finance_database")) {
                    Log.w(TAG, "Failed to delete foreign database during reset.")
                }
            }
        }

        val dbFile = context.getDatabasePath("finance_database")
        if (dbFile.exists()) {
            Log.w(
                TAG,
                "Database exists but encryption key file is missing (possible partial restore or transfer). Deleting orphaned database.",
            )
            if (!context.deleteDatabase("finance_database")) {
                Log.w(TAG, "Failed to delete orphaned database.")
            }
        }
        val newPassphrase = generateRandomPassphrase()
        return try {
            val newEncryptedPassphrase = encrypt(newPassphrase)
            saveEncryptedPassphrase(newEncryptedPassphrase)
            newPassphrase
        } catch (t: Throwable) {
            newPassphrase.fill(0)
            throw t
        }
    }

    /**
     * Lazily gets or creates the KeyStore instance. Made open to allow overriding in tests.
     */
    internal open fun getKeyStore(): KeyStore {
        return KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    /**
     * Generates a SecretKey for encryption/decryption, creating it if it doesn't already exist.
     */
    private fun getSecretKey(): SecretKey {
        val existingKey = keyStore.getEntry(KEY_ALIAS, protectionParameter) as? KeyStore.SecretKeyEntry
        return existingKey?.secretKey ?: generateSecretKey()
    }

    /**
     * Generates a new AES key and stores it in the Android Keystore.
     * Made open to allow overriding in tests.
     */
    internal open fun generateSecretKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, keyStoreProvider)
        val parameterSpec =
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).apply {
                setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                setKeySize(256)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    setUnlockedDeviceRequired(false)
                    setIsStrongBoxBacked(false)
                }
                // Explicitly set to false to allow background DB access (e.g. WorkManager) without user prompt
                setUserAuthenticationRequired(false)
            }.build()
        keyGenerator.init(parameterSpec)
        return keyGenerator.generateKey()
    }

    /**
     * Generates a new 32-byte random passphrase.
     * Made open to allow deterministic inspection in tests.
     */
    internal open fun generateRandomPassphrase(): ByteArray {
        val key = ByteArray(32)
        java.security.SecureRandom().nextBytes(key)
        return key
    }

    /**
     * Encrypts the given data using the key from the Keystore.
     * @param data The ByteArray to encrypt.
     * @return A map containing the encrypted data and the initialization vector (IV).
     */
    private fun encrypt(data: ByteArray): Map<String, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getSecretKey())
        val encryptedData = cipher.doFinal(data)
        return mapOf("data" to encryptedData, "iv" to cipher.iv)
    }

    /**
     * Decrypts the given encrypted data using the key from the Keystore.
     * @param encryptedData A map containing the encrypted data and the IV.
     * @return The decrypted ByteArray.
     */
    private fun decrypt(encryptedData: Map<String, ByteArray>): ByteArray {
        val data = encryptedData["data"] ?: return ByteArray(0)
        val iv = encryptedData["iv"] ?: return ByteArray(0)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.DECRYPT_MODE, getSecretKey(), spec)
        return cipher.doFinal(data)
    }

    internal open fun getStorageFile(): File = File(context.filesDir, SECURE_STORAGE_FILE)

    internal open fun deleteKeyEntry() {
        keyStore.deleteEntry(KEY_ALIAS)
    }

    /**
     * Saves the encrypted passphrase and its IV to a private file.
     */
    private fun saveEncryptedPassphrase(encryptedData: Map<String, ByteArray>) {
        val dataBase64 = Base64.encodeToString(encryptedData["data"], Base64.NO_WRAP)
        val ivBase64 = Base64.encodeToString(encryptedData["iv"], Base64.NO_WRAP)
        val file = getStorageFile()
        file.parentFile?.mkdirs()
        file.writeText("$dataBase64,$ivBase64")
    }

    /**
     * Retrieves the encrypted passphrase and IV from the private file,
     * migrating from legacy SharedPreferences if needed.
     * @return A map containing the encrypted data and IV, or null if not found.
     */
    private fun getEncryptedPassphrase(): Map<String, ByteArray>? {
        val file = getStorageFile()
        val savedString =
            if (file.exists()) {
                file.readText().trim()
            } else {
                migrateFromLegacySharedPreferences()
            } ?: return null

        val parts = savedString.split(",")
        if (parts.size != 2) return null
        return try {
            val data = Base64.decode(parts[0], Base64.DEFAULT)
            val iv = Base64.decode(parts[1], Base64.DEFAULT)
            mapOf("data" to data, "iv" to iv)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun migrateFromLegacySharedPreferences(): String? {
        val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val legacyData = legacyPrefs.getString(PREF_ENCRYPTED_PASSPHRASE, null) ?: return null
        val file = getStorageFile()
        file.parentFile?.mkdirs()
        file.writeText(legacyData)
        legacyPrefs.edit().clear().apply()
        return legacyData
    }
}
