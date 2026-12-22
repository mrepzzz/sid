package com.sidcon.sid.child

import android.content.Context
import android.os.Build
import com.sidcon.sid.common.RemoteLink
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Remote control: takes new rules the parent sent from a computer, and sends
 * back what the phone is doing. Both go through the relay sealed with the
 * remote link's key, so the relay can't read or change them.
 */
object Sync {
    private const val STATUS_EVERY_MS = 10 * 60_000L

    /** Called by the guard about once a minute, off the main thread. */
    @Synchronized
    fun run(ctx: Context, now: Long = System.currentTimeMillis()) {
        val store = Store(ctx)
        val link = store.remote?.let(RemoteLink::parse) ?: return
        try {
            get(link.url("rules"))?.let { sealed ->
                val plain = link.open("rules", sealed) ?: throw Problem("A message on the relay isn't from your computer.")
                take(ctx, store, JSONObject(String(plain)))
            }
            val status = status(ctx, store, now)
            // Only what changed, and otherwise every few minutes so the computer sees it's on.
            val body = status.toString()
            val same = body == store.remoteLastStatus
            if (!same || now - store.remoteLastSent > STATUS_EVERY_MS) {
                status.put("at", now)
                put(link.url("status"), link.seal("status", status.toString().toByteArray()))
                store.remoteLastStatus = body
                store.remoteLastSent = now
            }
            store.remoteProblem = null
        } catch (e: Problem) {
            store.remoteProblem = e.message
        } catch (e: java.io.IOException) {
            store.remoteProblem = "Can't reach the relay right now. SID keeps trying."
        } catch (e: org.json.JSONException) {
            store.remoteProblem = "The computer sent something this SID doesn't understand. Update SID on the phone."
        }
    }

    private fun take(ctx: Context, store: Store, msg: JSONObject) {
        val seq = msg.optLong("seq")
        if (seq <= store.remoteSeq) return
        val rules = msg.optJSONObject("android") ?: throw Problem("The computer sent rules for another kind of phone.")
        store.config = Config.fromJson(rules.toString())
        store.remoteSeq = seq
        Enforcer.run(ctx)
    }

    fun status(ctx: Context, store: Store, now: Long): JSONObject {
        val c = store.config
        val apps = Apps.launchable(ctx).filter { it.pkg != ctx.packageName }
        val usage = Usage.today(ctx, now)
        return JSONObject().apply {
            put("v", 1)
            put("platform", "android")
            put("device", Build.MODEL)
            put("seq", store.remoteSeq)
            put("config", JSONObject(c.toJson()))
            put("usage", usage != null)
            put("apps", JSONArray().apply { apps.sortedBy { it.name.lowercase() }.forEach { put(JSONObject().put("pkg", it.pkg).put("name", it.name)) } })
            put("used", JSONObject().apply { usage?.forEach { (pkg, ms) -> if (ms >= 60_000) put(pkg, ms / 60_000) } })
        }
    }

    private class Problem(message: String) : Exception(message)

    private fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.useCaches = false
        try {
            return when (c.responseCode) {
                200 -> c.inputStream.bufferedReader().readText()
                404 -> null
                else -> throw Problem("The relay refused (error ${c.responseCode}). Check its address.")
            }
        } finally {
            c.disconnect()
        }
    }

    private fun put(url: String, body: String) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.requestMethod = "PUT"
        c.doOutput = true
        c.setRequestProperty("content-type", "text/plain")
        try {
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode !in 200..299) throw Problem("The relay refused (error ${c.responseCode}). Check its address.")
        } finally {
            c.disconnect()
        }
    }
}
