package com.yourfriendowen.budget

import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * An optional PIN for opening the tool. Only a salted hash is kept, in [file], which must be
 * outside the shared folder so it is never listed in Tool Manager or backed up.
 *
 * This keeps someone holding the phone out of the budget. It doesn't encrypt the budget files.
 */
class PinLock(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    sealed interface Result {
        data object Correct : Result
        data object Wrong : Result
        data class Wait(val seconds: Long) : Result
    }

    private class Saved(val salt: ByteArray, val hash: ByteArray, val failures: Int, val waitUntil: Long)

    val isSet: Boolean get() = read() != null

    fun set(pin: String) {
        require(isValid(pin))
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        write(Saved(salt, hash(pin, salt), 0, 0))
    }

    fun clear() { file.delete() }

    fun check(pin: String): Result {
        val saved = read() ?: return Result.Correct
        // the upper bound keeps a changed phone clock from locking the budget for years
        val wait = (saved.waitUntil - now()).coerceAtMost(MAX_WAIT_MS)
        if (wait > 0) return Result.Wait((wait + 999) / 1000)
        if (MessageDigest.isEqual(hash(pin, saved.salt), saved.hash)) {
            if (saved.failures > 0) write(Saved(saved.salt, saved.hash, 0, 0))
            return Result.Correct
        }
        val failures = saved.failures + 1
        val pause = if (failures < FREE_TRIES) 0 else minOf(FIRST_WAIT_MS shl minOf(failures - FREE_TRIES, 10), MAX_WAIT_MS)
        write(Saved(saved.salt, saved.hash, failures, if (pause > 0) now() + pause else 0))
        return if (pause > 0) Result.Wait(pause / 1000) else Result.Wrong
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 20_000, 256)).encoded

    private fun read(): Saved? = runCatching {
        val (salt, hash, failures, until) = file.readText().trim().split(":")
        Saved(Base64.getDecoder().decode(salt), Base64.getDecoder().decode(hash), failures.toInt(), until.toLong())
    }.getOrNull()

    private fun write(saved: Saved) {
        val encode = Base64.getEncoder()::encodeToString
        val temp = File(file.path + ".tmp")
        temp.writeText(listOf(encode(saved.salt), encode(saved.hash), saved.failures, saved.waitUntil).joinToString(":"))
        check(temp.renameTo(file)) { "Could not save the PIN" }
    }

    companion object {
        const val FREE_TRIES = 5
        const val FIRST_WAIT_MS = 30_000L
        const val MAX_WAIT_MS = 15 * 60_000L
        fun isValid(pin: String) = pin.length in 4..8 && pin.all { it in '0'..'9' }
    }
}
