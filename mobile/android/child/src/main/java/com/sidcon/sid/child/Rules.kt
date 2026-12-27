package com.sidcon.sid.child

import org.json.JSONObject

enum class Mode { ALLOW, LIMIT, BLOCK }

data class Rule(val mode: Mode, val minutes: Int = 60)

/** Bedtime: every app but calls, messages and SID closes. Times are minutes after midnight. */
data class Bedtime(val on: Boolean = false, val from: Int = 21 * 60, val until: Int = 6 * 60)

data class Config(
    val rules: Map<String, Rule> = emptyMap(),
    val bedtime: Bedtime = Bedtime(),
    /** No new apps from Google Play or anywhere else. */
    val blockInstalls: Boolean = false,
    /** Until when installing is allowed anyway, so the parent can update SID or add an app. */
    val installsUntil: Long = 0,
) {
    fun toJson(): String = JSONObject().apply {
        put("rules", JSONObject().apply { rules.forEach { (p, r) -> put(p, JSONObject().put("mode", r.mode.name).put("minutes", r.minutes)) } })
        put("bedtime", JSONObject().put("on", bedtime.on).put("from", bedtime.from).put("until", bedtime.until))
        put("blockInstalls", blockInstalls)
        put("installsUntil", installsUntil)
    }.toString()

    companion object {
        fun fromJson(text: String?): Config {
            if (text.isNullOrEmpty()) return Config()
            val o = JSONObject(text)
            val r = o.optJSONObject("rules") ?: JSONObject()
            val rules = r.keys().asSequence().associateWith {
                val x = r.getJSONObject(it)
                Rule(Mode.valueOf(x.getString("mode")), x.optInt("minutes", 60))
            }
            val b = o.optJSONObject("bedtime") ?: JSONObject()
            return Config(
                rules = rules,
                bedtime = Bedtime(b.optBoolean("on"), b.optInt("from", 21 * 60), b.optInt("until", 6 * 60)),
                blockInstalls = o.optBoolean("blockInstalls"),
                installsUntil = o.optLong("installsUntil"),
            )
        }
    }
}

object Rules {
    fun inBedtime(b: Bedtime, minuteOfDay: Int): Boolean {
        if (!b.on || b.from == b.until) return false
        return if (b.from < b.until) minuteOfDay in b.from until b.until else minuteOfDay >= b.from || minuteOfDay < b.until
    }

    fun leftMs(rule: Rule, usedMs: Long): Long = rule.minutes * 60_000L - usedMs

    /**
     * The apps to close now. Without usage access SID can't count time, so
     * every app with a limit stays closed until it can. If Sofie's messages
     * were turned off in Settings, everything closes as at bedtime.
     */
    fun toSuspend(c: Config, usage: Map<String, Long>?, minuteOfDay: Int, launchable: Set<String>, keep: Set<String>, sofieOff: Boolean = false): Set<String> {
        val out = HashSet<String>()
        for ((p, r) in c.rules) {
            when (r.mode) {
                Mode.BLOCK -> out += p
                Mode.LIMIT -> if (usage == null || leftMs(r, usage[p] ?: 0) <= 0) out += p
                Mode.ALLOW -> Unit
            }
        }
        if (sofieOff || inBedtime(c.bedtime, minuteOfDay)) out += launchable
        return out - keep
    }

    fun clock(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "%d:%02d %s".format(h12, m, if (h < 12) "AM" else "PM")
    }

    fun duration(minutes: Long): String = when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} hr"
        else -> "${minutes / 60} hr ${minutes % 60} min"
    }
}
