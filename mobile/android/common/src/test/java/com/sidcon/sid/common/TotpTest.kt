package com.sidcon.sid.common

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TotpTest {
    private val rfc = "12345678901234567890".toByteArray()

    @Test
    fun rfc6238Vectors() {
        // RFC 6238 appendix B, SHA-1, last 6 of the 8 digits.
        assertEquals("287082", Totp.code(rfc, 59))
        assertEquals("081804", Totp.code(rfc, 1111111109))
        assertEquals("050471", Totp.code(rfc, 1111111111))
        assertEquals("005924", Totp.code(rfc, 1234567890))
        assertEquals("279037", Totp.code(rfc, 2000000000))
        assertEquals("353130", Totp.code(rfc, 20000000000))
    }

    @Test
    fun countdown() {
        assertEquals(30, Totp.secondsLeft(60))
        assertEquals(1, Totp.secondsLeft(89))
    }

    @Test
    fun readsSidsQrCode() {
        // The same link SID's setup shows (src/totp.rs, uri).
        val p = PairingCode.parse("otpauth://totp/SID:Parent%20key?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=SID&algorithm=SHA1&digits=6&period=30")
        assertTrue(p is Pairing.Key)
        assertArrayEquals(rfc, (p as Pairing.Key).secret)
    }

    @Test
    fun readsATypedKey() {
        val p = PairingCode.parse("gezd gnbv gy3t qojq gezd gnbv gy3t qojq")
        assertArrayEquals(rfc, (p as Pairing.Key).secret)
    }

    @Test
    fun refusesOtherCodes() {
        assertTrue(PairingCode.parse("https://example.com") is Pairing.Problem)
        assertTrue(PairingCode.parse("otpauth://totp/X?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&digits=8") is Pairing.Problem)
        assertTrue(PairingCode.parse("otpauth://hotp/X?secret=GEZDGNBVGY3TQOJQ") is Pairing.Problem)
        assertTrue(PairingCode.parse("ABC") is Pairing.Problem)
    }

    @Test
    fun linkRoundTrips() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", Base32.encode(rfc))
        assertEquals("MZXW6", Base32.encode("foo".toByteArray()))
        val p = PairingCode.parse(PairingCode.link(rfc, "Ana's phone"))
        assertArrayEquals(rfc, (p as Pairing.Key).secret)
    }
}
