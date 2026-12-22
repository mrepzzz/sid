package com.sidcon.sid.common

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same values as SID on the computer (src/remote.rs), so the two agree. */
class RemoteTest {
    private val link = RemoteLink("https://relay.example", ByteArray(32) { it.toByte() })

    @Test
    fun matchesTheComputer() {
        assertEquals("https://relay.example#AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQTCQKRMFYYDENBWHA5DYPQ", link.text)
        assertEquals("0226413f066eee9c7a3fc31361a69804", link.mailbox)
        val sealed = link.seal("rules", """{"seq":1}""".toByteArray(), ByteArray(12) { 7 })
        assertEquals("BwcHBwcHBwcHBwcHolSsa1/Fssb8hpdcrReMtPi/+LxE/Jheag==", sealed)
        assertArrayEquals("""{"seq":1}""".toByteArray(), link.open("rules", sealed))
    }

    @Test
    fun refusesTheWrongKindOrKey() {
        val sealed = link.seal("rules", "hello".toByteArray())
        assertNull(link.open("status", sealed))
        assertNull(RemoteLink(link.relay, ByteArray(32) { 9 }).open("rules", sealed))
    }

    @Test
    fun parsesLinks() {
        val back = RemoteLink.parse(" https://relay.example/ # aaaqeayeaudaocajbifqydiob4ibceqtcqkrmfyydenbwha5dypq ")!!
        assertEquals(link.text, back.text)
        assertNull(RemoteLink.parse("https://relay.example"))
        assertNull(RemoteLink.parse("http://relay.example#AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQTCQKRMFYYDENBWHA5DYPQ"))
        assertEquals("The relay's address must start with https://", RemoteLink.problem("relay.example"))
    }
}
