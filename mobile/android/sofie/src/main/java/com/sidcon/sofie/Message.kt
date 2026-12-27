package com.sidcon.sofie

import org.json.JSONObject

/**
 * What the parent's computer sends. [seq] only goes up, so an old message
 * can't be shown again. A shown message stays for [minutes] at most.
 */
data class Message(
    val seq: Long,
    val act: Act,
    val title: String = "",
    val text: String = "",
    /** Whether the child can close it, or it stays until the parent takes it down. */
    val closable: Boolean = false,
    val minutes: Int = 60,
    val sound: Boolean = true,
    val asleep: Boolean = false,
) {
    enum class Act { SHOW, CLEAR, REMOVE }

    fun toJson(): String = JSONObject().apply {
        put("v", 1)
        put("seq", seq)
        put("act", act.name.lowercase())
        put("title", title)
        put("text", text)
        put("closable", closable)
        put("minutes", minutes)
        put("sound", sound)
        put("asleep", asleep)
    }.toString()

    companion object {
        const val MAX_MINUTES = 12 * 60

        /** Null if it isn't something this Sofie understands. */
        fun parse(json: String): Message? = try {
            val o = JSONObject(json)
            val act = Act.entries.firstOrNull { it.name.equals(o.getString("act"), ignoreCase = true) }
            act?.let {
                Message(
                    seq = o.getLong("seq"),
                    act = it,
                    title = o.optString("title").take(80),
                    text = o.optString("text").take(300),
                    closable = o.optBoolean("closable"),
                    minutes = o.optInt("minutes", 60).coerceIn(1, MAX_MINUTES),
                    sound = o.optBoolean("sound", true),
                    asleep = o.optBoolean("asleep"),
                )
            }
        } catch (e: org.json.JSONException) {
            null
        }
    }
}

/** What to do with a message that just came. */
sealed interface Take {
    /** Seen before. */
    data object Ignore : Take
    data class Show(val leftMs: Long) : Take
    /** It came after its time was over, for example because the phone was off. */
    data object Missed : Take
    data object Clear : Take
    data object Remove : Take

    companion object {
        fun of(m: Message, lastSeq: Long, ageMs: Long): Take {
            if (m.seq <= lastSeq) return Ignore
            return when (m.act) {
                Message.Act.CLEAR -> Clear
                Message.Act.REMOVE -> Remove
                Message.Act.SHOW -> {
                    val left = m.minutes * 60_000L - ageMs
                    if (left > 0) Show(left) else Missed
                }
            }
        }
    }
}
