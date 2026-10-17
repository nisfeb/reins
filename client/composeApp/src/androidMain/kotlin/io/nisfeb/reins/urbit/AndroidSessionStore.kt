package io.nisfeb.reins.urbit

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * AES-GCM with a key that lives in the Android Keystore and never leaves it,
 * so the saved state (urbauth cookies included) is not readable at rest. A
 * sealed value is base64 of the 12-byte IV followed by the ciphertext and tag.
 */
private object Sealer {
    private const val ALIAS = "reins-sessions"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    @Volatile private var cached: SecretKey? = null

    /** The Keystore key, made on first use. */
    private fun key(): SecretKey = cached ?: synchronized(this) {
        cached ?: run {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator
                .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .apply {
                    init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build())
                }.generateKey()
        }.also { cached = it }
    }

    fun seal(plain: String): String {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) } // the Keystore picks the IV
        return Base64.encodeToString(c.iv + c.doFinal(plain.encodeToByteArray()), Base64.NO_WRAP)
    }

    /** Throws when [sealed] was not sealed by this key (a reset Keystore, a restored install). */
    fun open(sealed: String): String {
        val b = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, b, 0, IV_BYTES))
        return c.doFinal(b, IV_BYTES, b.size - IV_BYTES).decodeToString()
    }
}

/**
 * Android SessionStore backed by SharedPreferences: one JSON blob, sealed
 * with [Sealer]. An older install's plaintext blob is sealed on first read.
 */
class AndroidSessionStore(context: Context) : SessionStore {

    @Serializable
    private data class State(
        val sessions: List<SavedSession> = emptyList(),
        val active: String? = null,
    )

    private val prefs = context.getSharedPreferences("reins-sessions", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private fun read(): State {
        prefs.getString(SEALED, null)?.let { sealed ->
            // a blob this key cannot open is as good as logged out
            return runCatching { json.decodeFromString<State>(Sealer.open(sealed)) }.getOrDefault(State())
        }
        // migrate: an older install kept the blob in plaintext
        val plain = prefs.getString(PLAIN, null) ?: return State()
        return runCatching { json.decodeFromString<State>(plain) }.getOrDefault(State()).also(::write)
    }

    /** Seals [state] and drops any plaintext; if sealing fails, nothing is kept (never plaintext). */
    private fun write(state: State) {
        val sealed = runCatching { Sealer.seal(json.encodeToString(State.serializer(), state)) }.getOrNull()
        prefs.edit().remove(PLAIN).apply { if (sealed != null) putString(SEALED, sealed) else remove(SEALED) }.apply()
    }

    private companion object {
        const val PLAIN = "state"
        const val SEALED = "state.sealed"
    }

    override fun all(): List<SavedSession> = read().sessions.sortedBy { it.ship }

    override fun active(): SavedSession? {
        val s = read()
        return s.sessions.firstOrNull { it.ship == s.active } ?: s.sessions.firstOrNull()
    }

    override fun activeShip(): String? = active()?.ship

    override fun save(entry: SavedSession, makeActive: Boolean) {
        val s = read()
        val others = s.sessions.filterNot { it.ship == entry.ship }
        write(State(others + entry, if (makeActive) entry.ship else s.active))
    }

    override fun setActive(ship: String) {
        val s = read()
        if (s.sessions.any { it.ship == ship }) write(s.copy(active = ship))
    }

    override fun remove(ship: String) {
        val s = read()
        val left = s.sessions.filterNot { it.ship == ship }
        val active = if (s.active == ship) left.firstOrNull()?.ship else s.active
        write(State(left, active))
    }

    override fun clearAll() = write(State())
}
