package com.sidcon.sofie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageTest {
    private val bed = Message(10, Message.Act.SHOW, "Time for bed", "Enough with cellphones.", minutes = 30, asleep = true)

    @Test
    fun savesAndLoads() {
        assertEquals(bed, Message.parse(bed.toJson()))
        assertNull(Message.parse("{}"))
        assertNull(Message.parse("""{"seq":1,"act":"dance"}"""))
    }

    @Test
    fun neverStaysLongerThanTwelveHours() {
        assertEquals(Message.MAX_MINUTES, Message.parse(bed.copy(minutes = 99_999).toJson())!!.minutes)
    }

    @Test
    fun showsOnlyNewMessages() {
        assertEquals(Take.Show(30 * 60_000L), Take.of(bed, 9, 0))
        assertEquals(Take.Ignore, Take.of(bed, 10, 0))
        assertEquals(Take.Ignore, Take.of(bed, 11, 0))
    }

    @Test
    fun aLateMessageStaysOnlyForTheRest() {
        assertEquals(Take.Show(60_000L), Take.of(bed, 0, 29 * 60_000L))
        assertEquals(Take.Missed, Take.of(bed, 0, 30 * 60_000L))
    }

    @Test
    fun takingDownWorksHoweverLateItComes() {
        assertEquals(Take.Clear, Take.of(bed.copy(act = Message.Act.CLEAR), 9, 90 * 60_000L))
        assertEquals(Take.Remove, Take.of(bed.copy(act = Message.Act.REMOVE), 9, 90 * 60_000L))
    }
}
