package io.github.jack4b.leelboxpilot.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.AtomicFile
import io.github.jack4b.leelboxpilot.adb.AdbKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Szyfruje klucz ADB. Osobny interfejs, bo Keystore istnieje tylko na urządzeniu. */
interface Sealer {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray
}

/** AES-256-GCM z kluczem, który nie opuszcza Android Keystore (StrongBox, a gdy go brak, TEE). */
class KeystoreSealer(private val context: Context) : Sealer {
    override fun seal(plain: ByteArray): ByteArray = Cipher.getInstance(TRANSFORMATION).run {
        init(Cipher.ENCRYPT_MODE, key())
        iv + doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray = Cipher.getInstance(TRANSFORMATION).run {
        init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_SIZE))
        doFinal(sealed, IV_SIZE, sealed.size - IV_SIZE)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val strongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        return if (!strongBox) generate(false) else try {
            generate(true)
        } catch (_: StrongBoxUnavailableException) {
            generate(false)
        }
    }

    private fun generate(strongBox: Boolean): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setIsStrongBoxBacked(strongBox)
                .build(),
        )
        generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "adb-key-wrapper"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}

class KeyVault(directory: File, private val sealer: Sealer) {
    private val file = AtomicFile(File(directory, "adb.key"))
    private val mutex = Mutex()
    private var cached: AdbKey? = null

    /** Nazwa widoczna na TV w oknie zgody. */
    val keyName: String = "leelbox-pilot@" + Build.MODEL.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "phone" }

    /** Istniejący klucz albo nowy. Utrata klucza Keystore oznacza tylko ponowną zgodę na TV. */
    suspend fun key(): AdbKey = mutex.withLock {
        cached ?: withContext(Dispatchers.Default) { load() ?: create() }.also { cached = it }
    }

    suspend fun reset() = mutex.withLock {
        file.delete()
        cached = null
    }

    private fun load(): AdbKey? {
        if (!file.baseFile.exists()) return null
        return try {
            AdbKey.decode(sealer.open(file.readFully()))
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun create(): AdbKey = AdbKey.generate().also { key ->
        val stream = file.startWrite()
        try {
            stream.write(sealer.seal(key.encoded()))
            file.finishWrite(stream)
        } catch (e: Throwable) {
            file.failWrite(stream)
            throw e
        }
    }
}
