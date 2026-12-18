package com.tsuty.sandboxagentremote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PairingTest {

    private var now = 1_000_000L
    private val pairing = Pairing(clock = { now })

    @Test
    fun `a token is good once and until it expires`() {
        val token = pairing.newToken()
        assertEquals(now + Pairing.TOKEN_LIFETIME_MS, token.expiresAt)
        assertEquals(token.expiresAt, pairing.claim(token.value))
        assertNull(pairing.claim(token.value), "used up")

        val late = pairing.newToken()
        now = late.expiresAt
        assertNull(pairing.currentToken())
        assertNull(pairing.claim(late.value), "expired")
    }

    @Test
    fun `a new token replaces the one before`() {
        val first = pairing.newToken()
        val second = pairing.newToken()
        assertNotEquals(first.value, second.value)
        assertNull(pairing.claim(first.value))
        assertNotNull(pairing.claim(second.value))
    }

    @Test
    fun `wrong tokens drop the current one after the tenth`() {
        val token = pairing.newToken()
        repeat(Pairing.MAX_WRONG_TOKENS - 1) { assertNull(pairing.claim("wrong")) }
        assertNotNull(pairing.currentToken(), "nine wrong ones are forgiven")
        assertNull(pairing.claim("wrong"))
        assertNull(pairing.currentToken())
        assertNull(pairing.claim(token.value))
    }

    @Test
    fun `one device at a time`() {
        val phone = PairedDevice("Phone", "192.168.1.20", now)
        val cookie = pairing.approve(phone)
        assertTrue(pairing.isSession(cookie))
        assertEquals(phone, pairing.device)

        val other = PairedDevice("Other", "192.168.1.21", now)
        val otherCookie = pairing.approve(other)
        assertFalse(pairing.isSession(cookie), "the first one is disconnected")
        assertTrue(pairing.isSession(otherCookie))

        pairing.revoke()
        assertFalse(pairing.isSession(otherCookie))
        assertNull(pairing.device)
        assertFalse(pairing.isSession(null))
    }
}
