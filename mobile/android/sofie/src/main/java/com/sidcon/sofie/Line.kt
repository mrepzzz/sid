package com.sidcon.sofie

import android.os.Handler
import android.os.SystemClock
import com.sidcon.sid.common.RemoteLink
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The open line to the relay, so a message shows at once. Everything on it is
 * sealed with the link's key. All calls and callbacks are on [handler]'s thread.
 */
class Line(
    private val link: RemoteLink,
    private val handler: Handler,
    private val onOpen: () -> Unit,
    private val onMessage: (Message, ageMs: Long) -> Unit,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .pingInterval(40, TimeUnit.SECONDS)
        .build()
    private var socket: WebSocket? = null
    private var tries = 0
    private var lastHeard = 0L
    private var closed = false
    private val retry = Runnable { connect() }

    var open = false
        private set

    fun connect() {
        handler.removeCallbacks(retry)
        if (closed) return
        socket?.cancel()
        open = false
        val request = try {
            Request.Builder().url(link.url("live/phone")).build()
        } catch (e: IllegalArgumentException) {
            return
        }
        socket = http.newWebSocket(request, Listener())
    }

    /** The screen came on or the network changed: make sure the line still works. */
    fun check() {
        if (!open) {
            tries = 0
            connect()
            return
        }
        val asked = SystemClock.elapsedRealtime()
        socket?.send("ping")
        handler.postDelayed({ if (lastHeard < asked) connect() }, 4_000)
    }

    fun report(body: JSONObject, done: (Boolean) -> Unit = {}) {
        val sealed = link.seal("report", body.toString().toByteArray())
        val request = Request.Builder().url(link.url("report")).put(sealed.toRequestBody("text/plain".toMediaType())).build()
        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { handler.post { done(false) } }
            override fun onResponse(call: Call, response: Response) {
                val ok = response.use { it.isSuccessful }
                handler.post { done(ok) }
            }
        })
    }

    fun close() {
        closed = true
        open = false
        handler.removeCallbacks(retry)
        socket?.cancel()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    private fun lost(ws: WebSocket) {
        if (ws !== socket || closed) return
        open = false
        handler.removeCallbacks(retry)
        // 2 s, 4 s, 8 s … at most a minute.
        handler.postDelayed(retry, minOf(60_000L, 2_000L shl minOf(tries++, 5)))
    }

    private fun take(text: String) {
        if (text == "pong") return
        try {
            val f = JSONObject(text)
            if (f.optString("kind") != "message") return
            val plain = link.open("message", f.getString("body")) ?: return
            Message.parse(String(plain))?.let { onMessage(it, f.optLong("age").coerceAtLeast(0)) }
        } catch (e: JSONException) {
            android.util.Log.w("Sofie", "the relay sent something else")
        }
    }

    private inner class Listener : WebSocketListener() {
        private fun ifCurrent(ws: WebSocket, run: () -> Unit) {
            handler.post { if (ws === socket && !closed) run() }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) = ifCurrent(webSocket) {
            open = true
            tries = 0
            lastHeard = SystemClock.elapsedRealtime()
            onOpen()
        }

        override fun onMessage(webSocket: WebSocket, text: String) = ifCurrent(webSocket) {
            lastHeard = SystemClock.elapsedRealtime()
            take(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            handler.post { lost(webSocket) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            handler.post { lost(webSocket) }
        }
    }
}
