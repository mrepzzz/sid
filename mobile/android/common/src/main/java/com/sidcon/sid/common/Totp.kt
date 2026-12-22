package com.sidcon.sid.common

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** SID's key: RFC 6238, SHA-1, 6 digits, a new one every 30 seconds. */
object Totp {
    const val PERIOD = 30L

    fun code(secret: ByteArray, unixSeconds: Long): String {
        val step = Math.floorDiv(unixSeconds, PERIOD)
        val msg = ByteArray(8) { i -> (step ushr (56 - 8 * i)).toByte() }
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret, "HmacSHA1"))
        val h = mac.doFinal(msg)
        val o = h[19].toInt() and 15
        val bin = ((h[o].toInt() and 0x7f) shl 24) or
            ((h[o + 1].toInt() and 0xff) shl 16) or
            ((h[o + 2].toInt() and 0xff) shl 8) or
            (h[o + 3].toInt() and 0xff)
        return (bin % 1_000_000).toString().padStart(6, '0')
    }

    fun secondsLeft(unixSeconds: Long): Long = PERIOD - Math.floorMod(unixSeconds, PERIOD)
}

object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun encode(data: ByteArray): String {
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                out.append(ALPHABET[(buffer shr bits) and 31])
            }
        }
        if (bits > 0) out.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }

    /** Null if the text isn't a base32 key. Spaces, dashes and padding are ignored. */
    fun decode(text: String): ByteArray? {
        val s = text.uppercase().filterNot { it == ' ' || it == '-' || it == '=' }
        if (s.isEmpty()) return null
        val out = ArrayList<Byte>(s.length * 5 / 8)
        var buffer = 0
        var bits = 0
        for (ch in s) {
            val v = ALPHABET.indexOf(ch)
            if (v < 0) return null
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.add((buffer shr bits).toByte())
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return out.toByteArray()
    }
}

/** What a scanned QR code or a typed key turned out to be. */
sealed interface Pairing {
    data class Key(val secret: ByteArray) : Pairing
    data class Problem(val message: String) : Pairing
}

object PairingCode {
    /** The link SID shows as a QR code when it is set up; SID Parent reads it. */
    fun link(secret: ByteArray, device: String): String =
        "otpauth://totp/SID:${java.net.URLEncoder.encode(device, "UTF-8").replace("+", "%20")}?secret=${Base32.encode(secret)}&issuer=SID&algorithm=SHA1&digits=6&period=30"


    /** SID's QR code holds an otpauth://totp/ link; the key can also be typed. */
    fun parse(text: String): Pairing {
        val t = text.trim()
        if (!t.startsWith("otpauth://", ignoreCase = true)) {
            val key = Base32.decode(t) ?: return Pairing.Problem("That isn't a SID key. Check it against the computer and try again.")
            return if (key.size < 10) Pairing.Problem("That key is too short. Type all of it.") else Pairing.Key(key)
        }
        val uri = try {
            java.net.URI(t)
        } catch (e: java.net.URISyntaxException) {
            return Pairing.Problem("This QR code isn't from SID.")
        }
        if (!uri.host.equals("totp", ignoreCase = true)) return Pairing.Problem("This QR code isn't from SID.")
        val q = (uri.rawQuery ?: "").split('&').mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else it.substring(0, i).lowercase() to java.net.URLDecoder.decode(it.substring(i + 1), "UTF-8")
        }.toMap()
        if ((q["algorithm"] ?: "SHA1").uppercase() != "SHA1" || (q["digits"] ?: "6") != "6" || (q["period"] ?: "30") != "30") {
            return Pairing.Problem("This QR code is for a different kind of key, not SID's.")
        }
        val key = q["secret"]?.let(Base32::decode)
        return if (key == null || key.size < 10) Pairing.Problem("This QR code has no key in it.") else Pairing.Key(key)
    }
}
