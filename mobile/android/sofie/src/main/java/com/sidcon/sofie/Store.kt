package com.sidcon.sofie

import android.content.Context
import com.sidcon.sid.common.RemoteLink

/** What Sofie remembers on this phone. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("sofie", Context.MODE_PRIVATE)

    /** The link to the parent's computer. Null until it's set up. */
    var link: RemoteLink?
        get() = prefs.getString("link", null)?.let(::parseLink)
        set(value) = prefs.edit().putString("link", value?.text).apply()

    var lastSeq: Long
        get() = prefs.getLong("seq", 0)
        set(value) = prefs.edit().putLong("seq", value).apply()

    /** The message on the screen, kept so it comes back if the phone restarts. */
    val showing: Message? get() = prefs.getString("showing", null)?.let(Message::parse)
    val leftMs: Long get() = prefs.getLong("left", 0)

    fun show(m: Message, leftMs: Long) = prefs.edit().putString("showing", m.toJson()).putLong("left", leftMs).apply()
    fun left(ms: Long) = prefs.edit().putLong("left", ms).apply()
    fun gone() = prefs.edit().remove("showing").remove("left").apply()

    /** What happened with the last message, for the parent. */
    var state: String
        get() = prefs.getString("state", "ready")!!
        set(value) = prefs.edit().putString("state", value).apply()

    /** The apps Sofie closed because its messages were turned off. */
    var suspended: Set<String>
        get() = prefs.getStringSet("suspended", emptySet())!!.toSet()
        set(value) = prefs.edit().putStringSet("suspended", value).apply()

    fun clear() = prefs.edit().clear().commit()

    companion object {
        /** Test builds may also use a relay on the computer they're plugged into. */
        fun parseLink(text: String): RemoteLink? = RemoteLink.parse(text, allowLocal = BuildConfig.DEBUG)
    }
}
