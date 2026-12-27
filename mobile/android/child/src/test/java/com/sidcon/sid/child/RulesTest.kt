package com.sidcon.sid.child

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val config = Config(
        rules = mapOf(
            "game" to Rule(Mode.LIMIT, 30),
            "video" to Rule(Mode.BLOCK),
            "school" to Rule(Mode.ALLOW),
        ),
    )
    private val all = setOf("game", "video", "school", "phone", "sid")
    private val keep = setOf("phone", "sid")

    @Test
    fun blockedAppsAlwaysClose() {
        assertEquals(setOf("video"), Rules.toSuspend(config, mapOf("game" to 0L), 600, all, keep))
    }

    @Test
    fun limitedAppsCloseWhenTimeIsUp() {
        assertEquals(setOf("video"), Rules.toSuspend(config, mapOf("game" to 29 * 60_000L), 600, all, keep))
        assertEquals(setOf("video", "game"), Rules.toSuspend(config, mapOf("game" to 30 * 60_000L), 600, all, keep))
    }

    @Test
    fun withoutUsageAccessLimitedAppsStayClosed() {
        assertEquals(setOf("video", "game"), Rules.toSuspend(config, null, 600, all, keep))
    }

    @Test
    fun bedtimeClosesEverythingButCallsAndSid() {
        val c = config.copy(bedtime = Bedtime(true, 21 * 60, 6 * 60))
        assertEquals(setOf("game", "video", "school"), Rules.toSuspend(c, emptyMap(), 22 * 60, all, keep))
        assertEquals(setOf("video"), Rules.toSuspend(c, emptyMap(), 12 * 60, all, keep))
    }

    @Test
    fun turningOffSofieClosesEverythingButCallsAndSid() {
        assertEquals(setOf("game", "video", "school"), Rules.toSuspend(config, emptyMap(), 12 * 60, all, keep, sofieOff = true))
    }

    @Test
    fun bedtimeAcrossMidnight() {
        val b = Bedtime(true, 21 * 60, 6 * 60)
        assertTrue(Rules.inBedtime(b, 21 * 60))
        assertTrue(Rules.inBedtime(b, 2 * 60))
        assertFalse(Rules.inBedtime(b, 6 * 60))
        assertFalse(Rules.inBedtime(b.copy(on = false), 2 * 60))
        assertTrue(Rules.inBedtime(Bedtime(true, 13 * 60, 15 * 60), 14 * 60))
    }

    @Test
    fun savesAndLoads() {
        val c = config.copy(bedtime = Bedtime(true, 20 * 60, 7 * 60), blockInstalls = true, installsUntil = 99)
        assertEquals(c, Config.fromJson(c.toJson()))
        assertEquals(Config(), Config.fromJson(null))
    }

    @Test
    fun words() {
        assertEquals("9:00 PM", Rules.clock(21 * 60))
        assertEquals("12:30 AM", Rules.clock(30))
        assertEquals("1 hr 30 min", Rules.duration(90))
        assertEquals("45 min", Rules.duration(45))
    }
}
