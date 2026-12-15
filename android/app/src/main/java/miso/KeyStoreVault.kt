package miso

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Protects the 256-bit SQLite database master key using a non-exportable
 * AES-256-GCM key stored inside the Android Keystore (StrongBox when available,
 * otherwise hardware TEE).
 *
 * Plaintext key bytes are never written to disk or logged.
 */
object KeyStoreVault {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "miso_db_wrap_key_v1"
    private const val PREFS_NAME = "miso_vault"
    private const val PREF_WRAPPED_KEY = "wrapped_master_key"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val MASTER_KEY_BYTES = 32

    fun databaseFile(context: Context): File = File(context.filesDir, "miso.db")

    @Synchronized
    fun loadOrCreateMasterKey(context: Context): ByteArray {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val encoded = prefs.getString(PREF_WRAPPED_KEY, null)
        if (encoded != null) {
            return unwrapKey(Base64.decode(encoded, Base64.NO_WRAP))
        }

        val masterKey = ByteArray(MASTER_KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val wrapped = wrapKey(context, masterKey)
        prefs.edit().putString(PREF_WRAPPED_KEY, Base64.encodeToString(wrapped, Base64.NO_WRAP)).commit()
        return masterKey
    }

    /**
     * Securely destroys the Keystore wrapping key, the wrapped master key blob,
     * and the SQLite database files (including WAL/SHM journals).
     */
    @Synchronized
    fun destroyAllKeyMaterial(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS)) {
                ks.deleteEntry(KEY_ALIAS)
            }
        }

        val db = databaseFile(context)
        listOf(db, File("${db.path}-wal"), File("${db.path}-shm")).forEach { file ->
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun getOrCreateWrappingKey(context: Context): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val hasStrongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

        fun generate(useStrongBox: Boolean): SecretKey {
            val builder = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
            if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                builder.setIsStrongBoxBacked(true)
            }
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            keyGen.init(builder.build())
            return keyGen.generateKey()
        }

        return if (hasStrongBox) {
            runCatching { generate(true) }.getOrElse { generate(false) }
        } else {
            generate(false)
        }
    }

    private fun wrapKey(context: Context, plaintext: ByteArray): ByteArray {
        val key = getOrCreateWrappingKey(context)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv.size == GCM_IV_BYTES)
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(iv.size + ciphertext.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
        }
    }

    private fun unwrapKey(wrapped: ByteArray): ByteArray {
        require(wrapped.size > GCM_IV_BYTES + 16) { "Corrupted wrapped key" }
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val key = (ks.getKey(KEY_ALIAS, null) as? SecretKey)
            ?: error("Android Keystore wrapping key missing")
        val iv = wrapped.copyOfRange(0, GCM_IV_BYTES)
        val ct = wrapped.copyOfRange(GCM_IV_BYTES, wrapped.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ct)
    }
}
