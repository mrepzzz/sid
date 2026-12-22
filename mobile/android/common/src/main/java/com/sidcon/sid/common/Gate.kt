package com.sidcon.sid.common

import java.security.MessageDigest

/**
 * Checks a parent key the way SID does on a computer: the key from just
 * before, now or just after is accepted, each key works once, and after five
 * wrong tries the next try waits a minute, then two, up to 64 minutes.
 */
class Gate(var lastStep: Long = -1, var fails: Int = 0, var lockedUntil: Long = 0) {
    sealed interface Result {
        data object Ok : Result
        data object Wrong : Result
        data class Wait(val seconds: Long) : Result
    }

    fun attempt(secret: ByteArray, input: String, unix: Long): Result {
        if (unix < lockedUntil) return Result.Wait(lockedUntil - unix)
        val code = input.filter { it.isDigit() }
        val step = Math.floorDiv(unix, Totp.PERIOD)
        for (s in step - 1..step + 1) {
            val ok = MessageDigest.isEqual(Totp.code(secret, s * Totp.PERIOD).toByteArray(), code.toByteArray())
            if (ok && s > lastStep) {
                lastStep = s
                fails = 0
                return Result.Ok
            }
        }
        fails++
        if (fails >= FREE_TRIES) lockedUntil = unix + (60L shl minOf(fails - FREE_TRIES, 6))
        return Result.Wrong
    }

    private companion object {
        const val FREE_TRIES = 5
    }
}
