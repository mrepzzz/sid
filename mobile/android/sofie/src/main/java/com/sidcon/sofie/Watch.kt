package com.sidcon.sofie

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import org.json.JSONObject

class Boot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Protect.lockDown(context)
        Watch.start(context)
    }
}

/** Runs all the time: keeps the line to the relay open and shows what the parent sends. */
class Watch : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: Store
    private lateinit var cover: Cover
    private var line: Line? = null
    private var linkText: String? = null

    /** When the message on the screen goes away by itself, in time since boot. */
    private var until = 0L
    private var savedAt = 0L
    /** While the child makes an emergency call. */
    private var asideUntil = 0L
    private var ringtone: Ringtone? = null
    private var reported = ""

    private val tick = object : Runnable {
        override fun run() {
            step()
            handler.postDelayed(this, if (store.showing != null) 1_000L else 5_000L)
        }
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) line?.check()
            step()
        }
    }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handler.post { line?.check() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        cover = Cover(this, onClose = { end("closed") }, onEmergency = ::emergency)
        Notes.channels(this)
        val n = Notification.Builder(this, Notes.QUIET)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle("Sofie is on")
            .setContentText("Your parent can send messages to this phone.")
            .setContentIntent(Notes.open(this))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
        until = SystemClock.elapsedRealtime() + store.leftMs
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val link = store.link
        if (link == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (link.text != linkText) {
            line?.close()
            linkText = link.text
            line = Line(link, handler, onOpen = ::report, onMessage = ::take).also { it.connect() }
        }
        step()
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        line?.close()
        cover.hide()
        ringtone?.stop()
        unregisterReceiver(screen)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun take(m: Message, ageMs: Long) {
        val t = Take.of(m, store.lastSeq, ageMs)
        if (t == Take.Ignore) return
        store.lastSeq = m.seq
        when (t) {
            is Take.Show -> {
                store.show(m, t.leftMs)
                until = SystemClock.elapsedRealtime() + t.leftMs
                asideUntil = 0
                cover.hide()
                if (Settings.canDrawOverlays(this)) Notes.gone(this) else Notes.message(this, m)
                step()
                if (m.sound) alertChild()
                handler.removeCallbacks(tick)
                handler.post(tick)
            }
            Take.Missed -> { store.gone(); cover.hide(); store.state = "missed"; report() }
            Take.Clear -> end("cleared")
            Take.Remove -> remove()
            Take.Ignore -> Unit
        }
    }

    /** Puts the message up or takes it away, as things are now. */
    private fun step() {
        Protect.closeAppsIfTurnedOff(this, store)
        val m = store.showing
        if (m == null) {
            cover.hide()
        } else {
            val now = SystemClock.elapsedRealtime()
            if (now >= until) {
                end("ended")
                return
            }
            if (now - savedAt > 20_000) {
                savedAt = now
                store.left(until - now)
            }
            val canCover = Settings.canDrawOverlays(this)
            val awake = getSystemService(PowerManager::class.java).isInteractive
            val aside = inCall() || now < asideUntil
            if (canCover && !aside) cover.show(m) else cover.hide()
            store.state = when {
                !canCover -> "notification"
                aside -> "call"
                !awake -> "waiting"
                else -> "showing"
            }
        }
        if (snapshot() != reported) report()
    }

    /** A phone call always comes first. Calls in games and chat apps don't count. */
    private fun inCall(): Boolean {
        val mode = getSystemService(AudioManager::class.java).mode
        return mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL
    }

    private fun end(state: String) {
        store.gone()
        store.state = state
        asideUntil = 0
        cover.hide()
        ringtone?.stop()
        Notes.gone(this)
        report()
    }

    private fun emergency() {
        asideUntil = SystemClock.elapsedRealtime() + ASIDE_MS
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK
        try {
            startActivity(Intent("com.android.phone.EmergencyDialer.DIAL").addFlags(flags))
        } catch (e: Exception) {
            runCatching { startActivity(Intent(Intent.ACTION_DIAL).addFlags(flags)) }
        }
        step()
    }

    private fun alertChild() {
        // As an alarm, so a silenced phone doesn't hide it.
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ringtone?.stop()
        ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.apply {
            audioAttributes = attributes
            play()
        }
        val wave = VibrationEffect.createWaveform(longArrayOf(0, 350, 180, 350, 180, 600), -1)
        @Suppress("DEPRECATION")
        getSystemService(Vibrator::class.java)?.vibrate(wave, attributes)
    }

    /** What the parent sees, without the time, so only changes are sent. */
    private fun snapshot() = JSONObject().apply {
        put("v", 1)
        put("device", Build.MODEL)
        put("seq", store.lastSeq)
        put("state", store.state)
        put("overlay", Settings.canDrawOverlays(this@Watch))
        put("protected", Protect.by(this@Watch) ?: "")
    }.toString()

    private fun report() {
        val line = line?.takeIf { it.open } ?: return
        val now = snapshot()
        reported = now
        line.report(JSONObject(now).put("at", System.currentTimeMillis())) { ok -> if (!ok && reported == now) reported = "" }
    }

    /** The parent removed this phone on their computer: tell them, then let go of it. */
    private fun remove() {
        end("removed")
        val finish = Runnable {
            Protect.release(this, store)
            store.clear()
            stopSelf()
        }
        val body = JSONObject(snapshot()).put("at", System.currentTimeMillis())
        line?.report(body) { finish.run() } ?: finish.run()
    }

    companion object {
        /** Long enough to dial; the message then waits for the call to end. */
        private const val ASIDE_MS = 45_000L

        fun start(ctx: Context) {
            if (Store(ctx).link != null) ctx.startForegroundService(Intent(ctx, Watch::class.java))
        }
    }
}

object Notes {
    const val QUIET = "sofie-on"
    private const val MESSAGES = "sofie-messages"

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(QUIET, "Sofie is on", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(MESSAGES, "Messages from your parent", NotificationManager.IMPORTANCE_HIGH))
    }

    fun open(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
    )

    /** The next best thing while Sofie isn't allowed to cover the screen. */
    fun message(ctx: Context, m: Message) {
        val n = Notification.Builder(ctx, MESSAGES)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(m.title)
            .setContentText(m.text)
            .setStyle(Notification.BigTextStyle().bigText(m.text))
            .setContentIntent(open(ctx))
            .setOngoing(!m.closable)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(2, n)
    }

    fun gone(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(2)
}
