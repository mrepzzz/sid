package com.sidcon.sid.child

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import java.time.LocalDate
import java.time.LocalTime

class Boot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Policy.lockDown(context)
        Guard.start(context)
    }
}

/** Runs all the time while SID manages the phone and applies the rules every few seconds. */
class Guard : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var ticks = 0L

    private val tick = object : Runnable {
        override fun run() {
            try {
                Enforcer.run(this@Guard)
            } catch (e: Exception) {
                android.util.Log.e("SID", "enforcing failed", e)
            }
            // About once a minute, see if the parent sent new rules from a computer.
            if (ticks++ % (60_000 / TICK_MS) == 0L) {
                try {
                    Sync.run(this@Guard)
                } catch (e: Exception) {
                    android.util.Log.e("SID", "remote sync failed", e)
                }
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Notes.channels(this)
        val n = Notification.Builder(this, Notes.QUIET)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle("SID is on")
            .setContentText("Your parent set limits for this phone.")
            .setContentIntent(Notes.openSid(this))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) else startForeground(1, n)
        thread = HandlerThread("sid").apply { start() }
        handler = Handler(thread.looper)
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == NOW) handler.post { runCatching { Enforcer.run(this) } }
        if (intent?.action == SYNC) handler.post { runCatching { Sync.run(this) } }
        return START_STICKY
    }

    override fun onDestroy() {
        thread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val TICK_MS = 5_000L
        private const val NOW = "com.sidcon.sid.child.NOW"
        private const val SYNC = "com.sidcon.sid.child.SYNC"

        /** Checks the relay right away, after remote control is turned on. */
        fun sync(ctx: Context) {
            if (Policy.isOwner(ctx)) ctx.startForegroundService(Intent(ctx, Guard::class.java).setAction(SYNC))
        }

        fun start(ctx: Context) {
            if (Policy.isOwner(ctx)) ctx.startForegroundService(Intent(ctx, Guard::class.java))
        }

        /** Applies the rules right away, after the parent changes them. */
        fun now(ctx: Context) {
            if (Policy.isOwner(ctx)) ctx.startForegroundService(Intent(ctx, Guard::class.java).setAction(NOW))
        }
    }
}

object Enforcer {
    @Synchronized
    fun run(ctx: Context, now: Long = System.currentTimeMillis()) {
        if (!Policy.isOwner(ctx)) return
        val store = Store(ctx)
        val c = store.config
        val usage = Usage.today(ctx, now)
        val time = LocalTime.now()
        val launchable = Apps.launchable(ctx).map { it.pkg }.toSet()
        Policy.protectSofie(ctx)
        val want = Rules.toSuspend(c, usage, time.hour * 60 + time.minute, launchable, Apps.kept(ctx), Sofie.turnedOff(ctx))
        val before = store.suspended
        val closed = Policy.suspend(ctx, want, before)
        store.suspended = closed
        Policy.installs(ctx, c, now)
        if (usage != null) warn(ctx, store, c, usage, closed - before)
    }

    /** Tells the child 5 minutes and 1 minute before an app's time is up, and when it is. */
    private fun warn(ctx: Context, store: Store, c: Config, usage: Map<String, Long>, justClosed: Set<String>) {
        val today = LocalDate.now().toString()
        for ((pkg, rule) in c.rules) {
            if (rule.mode != Mode.LIMIT) continue
            val left = Rules.leftMs(rule, usage[pkg] ?: 0)
            val mark = when {
                left <= 0 -> if (pkg in justClosed) "0" else null
                left <= 60_000 -> "1"
                left <= 5 * 60_000 -> "5"
                else -> null
            } ?: continue
            val key = "$today $pkg $mark"
            if (store.warned(key)) continue
            store.markWarned(key, today)
            val name = Apps.name(ctx, pkg)
            if (mark == "0") {
                Notes.show(ctx, pkg.hashCode(), "Time's up for $name", "You need your parent's approval to keep using it today.")
            } else {
                Notes.show(ctx, pkg.hashCode(), "$mark min left on $name", "$name closes when your time is up.")
            }
        }
    }
}

object Notes {
    const val QUIET = "sid-on"
    private const val ALERTS = "sid-alerts"

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(QUIET, "SID is on", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(ALERTS, "Time left", NotificationManager.IMPORTANCE_HIGH))
    }

    fun openSid(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
    )

    fun show(ctx: Context, id: Int, title: String, text: String) {
        channels(ctx)
        val n = Notification.Builder(ctx, ALERTS)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openSid(ctx))
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id, n)
    }
}
