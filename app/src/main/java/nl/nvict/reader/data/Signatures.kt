package nl.nvict.reader.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Soort handtekening; [widthFraction] is de standaardbreedte op de pagina (deel van de paginabreedte). */
enum class SignatureKind(val baseName: String, val widthFraction: Float) {
    SIGNATURE("handtekening", 0.35f),
    INITIALS("paraaf", 0.14f),
}

/**
 * Eén vaste handtekening en één vaste paraaf, als PNG met transparante achtergrond in de privé-opslag
 * van de app. Ze blijven bewaard tot de gebruiker ze vervangt of verwijdert.
 *
 * Sinds 1.0.2x staan ze versleuteld (AES-256-GCM) op schijf, met een sleutel in de Android Keystore die
 * het toestel niet verlaat. Een losse kopie van de bestanden (back-up, ander toestel) is dus onleesbaar.
 * Oude, onversleutelde PNG's worden bij het laden omgezet.
 */
class Signatures private constructor(context: Context) {

    private val dir = File(context.filesDir, "signatures").apply { mkdirs() }
    private val _state = MutableStateFlow<Map<SignatureKind, Bitmap>>(emptyMap())
    val state: StateFlow<Map<SignatureKind, Bitmap>> = _state.asStateFlow()

    private fun file(kind: SignatureKind) = File(dir, "${kind.baseName}.enc")
    private fun plainFile(kind: SignatureKind) = File(dir, "${kind.baseName}.png")

    suspend fun load() = withContext(Dispatchers.IO) {
        migrateOld()
        _state.value = SignatureKind.entries.mapNotNull { kind ->
            readEncrypted(kind)?.let { kind to it }
        }.toMap()
    }

    suspend fun save(kind: SignatureKind, bitmap: Bitmap) = withContext(Dispatchers.IO) {
        writeEncrypted(kind, bitmap)
        _state.value = _state.value + (kind to bitmap)
    }

    suspend fun delete(kind: SignatureKind) = withContext(Dispatchers.IO) {
        file(kind).delete()
        plainFile(kind).delete()
        _state.value = _state.value - kind
    }

    // ------------------------------------------------------------ versleuteling

    private fun readEncrypted(kind: SignatureKind): Bitmap? {
        val f = file(kind)
        if (!f.exists()) return null
        return runCatching {
            val data = f.readBytes()
            val ivLen = data[0].toInt()
            val iv = data.copyOfRange(1, 1 + ivLen)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val png = cipher.doFinal(data, 1 + ivLen, data.size - 1 - ivLen)
            BitmapFactory.decodeByteArray(png, 0, png.size)
        }.getOrElse {
            // Onleesbaar (bijv. teruggezet op een ander toestel): weggooien, de gebruiker tekent opnieuw
            f.delete()
            null
        }
    }

    private fun writeEncrypted(kind: SignatureKind, bitmap: Bitmap) {
        val png = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val enc = cipher.doFinal(png)
        val tmp = File(dir, "${kind.baseName}.tmp")
        tmp.outputStream().use { out ->
            out.write(iv.size)
            out.write(iv)
            out.write(enc)
        }
        if (!tmp.renameTo(file(kind))) {
            file(kind).delete()
            tmp.renameTo(file(kind))
        }
        plainFile(kind).delete()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    // ------------------------------------------------------------ oude opslag omzetten

    private fun migrateOld() {
        // Versie 1.0.10 bewaarde meerdere losse handtekeningen; de nieuwste wordt de vaste handtekening.
        val old = dir.listFiles { f -> f.name.startsWith("handtekening_") && f.extension == "png" }.orEmpty()
        if (old.isNotEmpty()) {
            val target = plainFile(SignatureKind.SIGNATURE)
            if (!target.exists() && !file(SignatureKind.SIGNATURE).exists()) {
                old.maxByOrNull { it.lastModified() }?.renameTo(target)
            }
            old.filter { it.exists() }.forEach { it.delete() }
        }
        // Onversleutelde PNG's (tot en met 1.0.2x) versleutelen
        SignatureKind.entries.forEach { kind ->
            val plain = plainFile(kind)
            if (!plain.exists()) return@forEach
            if (!file(kind).exists()) {
                BitmapFactory.decodeFile(plain.absolutePath)?.let { runCatching { writeEncrypted(kind, it) } }
            }
            if (file(kind).exists()) plain.delete()
        }
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "nvict_reader_signatures"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        @Volatile private var instance: Signatures? = null
        fun get(context: Context): Signatures =
            instance ?: synchronized(this) { instance ?: Signatures(context.applicationContext).also { instance = it } }
    }
}
