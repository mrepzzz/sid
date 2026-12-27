package com.sidcon.sid.child

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Telephony
import android.telecom.TelecomManager
import java.time.LocalDate
import java.time.ZoneId

object Usage {
    fun allowed(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }

    /** Milliseconds each app was on screen today, or null if SID may not see it. */
    fun today(ctx: Context, now: Long = System.currentTimeMillis()): Map<String, Long>? {
        if (!allowed(ctx)) return null
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val events = ctx.getSystemService(UsageStatsManager::class.java).queryEvents(start, now)
        val e = UsageEvents.Event()
        val open = HashMap<String, Long>()
        val total = HashMap<String, Long>()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> open.putIfAbsent(e.packageName, e.timeStamp)
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED ->
                    open.remove(e.packageName)?.let { total.merge(e.packageName, e.timeStamp - it, Long::plus) }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    open.forEach { (p, t) -> total.merge(p, e.timeStamp - t, Long::plus) }
                    open.clear()
                }
            }
        }
        open.forEach { (p, t) -> total.merge(p, now - t, Long::plus) }
        return total
    }
}

data class App(val pkg: String, val name: String)

object Apps {
    /** Apps with an icon in the app drawer, by name. */
    fun launchable(ctx: Context): List<App> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, PackageManager.MATCH_ALL)
            .map { App(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.pkg }
            .filter { it.pkg != ctx.packageName }
            .sortedBy { it.name.lowercase() }
    }

    fun name(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    /** Never closed: SID, Sofie, the home screen, calls, messages and Settings. */
    fun kept(ctx: Context): Set<String> {
        val pm = ctx.packageManager
        val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        val dialer = ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        val sms = Telephony.Sms.getDefaultSmsPackage(ctx)
        return setOfNotNull(ctx.packageName, Sofie.PACKAGE.takeIf { Sofie.installed(ctx) }, home, dialer, sms, "com.android.settings", "com.android.emergency", "com.google.android.dialer")
    }
}
