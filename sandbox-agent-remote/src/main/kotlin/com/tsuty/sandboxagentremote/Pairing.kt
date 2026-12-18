package com.tsuty.sandboxagentremote

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** The phone that was allowed to operate the chats, as the IDE shows it. */
data class PairedDevice(val userAgent: String, val address: String, val pairedAt: Long)

/** A pairing token on display: what the QR code carries, and until when it is good. */
data class PairingToken(val value: String, val expiresAt: Long)

/**
 * The pairing of one phone (docs/development/REMOTE_COMPANION.md §5), in memory only.
 *
 * A token is valid once and for [TOKEN_LIFETIME_MS]; a new one replaces the previous one, and
 * [MAX_WRONG_TOKENS] wrong ones drop the current one. Approving a device gives it the session
 * cookie and takes it from the device paired before: one device at a time.
 *
 * Thread safe: the HTTP threads and the EDT (the dialog) use it at once.
 */
class Pairing(
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private var token: PairingToken? = null
    private var wrongTokens = 0
    private var cookie: String? = null

    /** The paired device, while there is one. */
    @get:Synchronized
    var device: PairedDevice? = null
        private set

    /** A fresh token for the QR code; the previous one stops working. */
    @Synchronized
    fun newToken(): PairingToken {
        val fresh = PairingToken(randomValue(), clock() + TOKEN_LIFETIME_MS)
        token = fresh
        wrongTokens = 0
        return fresh
    }

    /** The token on display, while it is still good. */
    @Synchronized
    fun currentToken(): PairingToken? = token?.takeIf { clock() < it.expiresAt }

    /**
     * Takes [value] from a phone. When it is the current token, the token is used up and the
     * deadline of the approval (the token's expiry) is returned; otherwise `null`, and the
     * [MAX_WRONG_TOKENS]th wrong one drops the current token.
     */
    @Synchronized
    fun claim(value: String): Long? {
        val current = currentToken()
        if (current != null && sameSecret(current.value, value)) {
            token = null
            wrongTokens = 0
            return current.expiresAt
        }
        if (current != null && ++wrongTokens >= MAX_WRONG_TOKENS) token = null
        return null
    }

    /** [device] was approved: it gets a new session cookie, and the one paired before loses its own. */
    @Synchronized
    fun approve(device: PairedDevice): String {
        val fresh = randomValue()
        cookie = fresh
        this.device = device
        return fresh
    }

    /** Whether [value] is the session cookie of the paired device. */
    @Synchronized
    fun isSession(value: String?): Boolean {
        val current = cookie ?: return false
        return value != null && sameSecret(current, value)
    }

    /** Disconnects the paired device; a new token has to be shown to pair again. */
    @Synchronized
    fun revoke() {
        cookie = null
        device = null
    }

    private fun randomValue(): String {
        val bytes = ByteArray(SECRET_BYTES)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** In constant time, so the time of a refusal does not tell how much of a guess was right. */
    private fun sameSecret(expected: String, actual: String): Boolean =
        MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())

    companion object {
        const val SECRET_BYTES = 32
        const val TOKEN_LIFETIME_MS = 5 * 60 * 1000L
        const val MAX_WRONG_TOKENS = 10
    }
}
