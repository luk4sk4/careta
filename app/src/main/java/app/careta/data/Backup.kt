package app.careta.data

import app.careta.core.Generator
import app.careta.core.Identity
import kotlinx.serialization.Serializable
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Identities and rules in a file only the password opens. Photos are not included. */
object Backup {
    @Serializable
    private data class Content(val seed: Long, val identities: List<Identity>, val settings: Settings, val rules: Map<String, Int>)

    private val MAGIC = "CARETA1".toByteArray()
    private const val ROUNDS = 310_000

    fun write(state: AppState, password: String): ByteArray {
        val content = Content(state.seed, state.identities, state.settings, state.rules)
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        return MAGIC + salt + iv + cipher(Cipher.ENCRYPT_MODE, password, salt, iv)
            .doFinal(json.encodeToString(Content.serializer(), content).toByteArray())
    }

    /** Throws if the password is wrong or the file was changed. */
    fun read(bytes: ByteArray, password: String, into: AppState): AppState {
        require(bytes.size > 35 && bytes.copyOf(7).contentEquals(MAGIC)) { "Not a Careta backup" }
        val plain = cipher(Cipher.DECRYPT_MODE, password, bytes.copyOfRange(7, 23), bytes.copyOfRange(23, 35))
            .doFinal(bytes, 35, bytes.size - 35)
        val c = json.decodeFromString(Content.serializer(), plain.decodeToString())
        require(c.identities.map { it.slot }.sorted() == (0..11).toList()) { "Incomplete backup" }
        return into.copy(seed = c.seed, identities = Generator.named(c.identities, c.seed), settings = c.settings, rules = c.rules)
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray): Cipher {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        }
    }
}
