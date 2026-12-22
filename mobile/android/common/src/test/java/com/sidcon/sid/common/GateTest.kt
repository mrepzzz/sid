package com.sidcon.sid.common

import org.junit.Assert.assertEquals
import org.junit.Test

class GateTest {
    private val key = "12345678901234567890".toByteArray()
    private val now = 1_800_000_000L

    @Test
    fun acceptsTheKeyOnce() {
        val g = Gate()
        assertEquals(Gate.Result.Ok, g.attempt(key, Totp.code(key, now), now))
        assertEquals(Gate.Result.Wrong, g.attempt(key, Totp.code(key, now), now + 1))
    }

    @Test
    fun acceptsTheKeyNextToNow() {
        assertEquals(Gate.Result.Ok, Gate().attempt(key, Totp.code(key, now - 30), now))
        assertEquals(Gate.Result.Ok, Gate().attempt(key, Totp.code(key, now + 30), now))
        assertEquals(Gate.Result.Wrong, Gate().attempt(key, Totp.code(key, now - 90), now))
    }

    @Test
    fun slowsDownGuessing() {
        val g = Gate()
        repeat(4) { assertEquals(Gate.Result.Wrong, g.attempt(key, "000000", now)) }
        assertEquals(Gate.Result.Wrong, g.attempt(key, "000000", now))
        assertEquals(Gate.Result.Wait(60), g.attempt(key, Totp.code(key, now), now))
        assertEquals(Gate.Result.Wrong, g.attempt(key, "000000", now + 60))
        assertEquals(Gate.Result.Wait(120), g.attempt(key, "000000", now + 60))
        assertEquals(Gate.Result.Ok, g.attempt(key, Totp.code(key, now + 180), now + 180))
        assertEquals(0, g.fails)
    }
}
