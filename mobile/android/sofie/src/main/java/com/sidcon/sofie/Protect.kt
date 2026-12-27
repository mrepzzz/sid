package com.sidcon.sofie

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager

class Admin : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) = Protect.lockDown(context)
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) = Protect.lockDown(context)
}

/**
 * Keeps the child from removing or stopping Sofie. Android lets only the
 * phone's manager (Device Owner) do that, and there can be only one: SID, on a
 * phone that has it (see Policy.sofie there), or else Sofie itself.
 */
object Protect {
    private val RESTRICTIONS = listOf(
        UserManager.DISALLOW_FACTORY_RESET,
        UserManager.DISALLOW_SAFE_BOOT,
        UserManager.DISALLOW_ADD_USER,
        UserManager.DISALLOW_APPS_CONTROL,
    )

    private fun dpm(ctx: Context) = ctx.getSystemService(DevicePolicyManager::class.java)
    private fun admin(ctx: Context) = ComponentName(ctx, Admin::class.java)

    fun isOwner(ctx: Context) = dpm(ctx).isDeviceOwnerApp(ctx.packageName)

    /** Who keeps Sofie on this phone: "sofie", "sid", or null if the child can remove it. */
    fun by(ctx: Context): String? = when {
        isOwner(ctx) -> "sofie"
        dpm(ctx).isDeviceOwnerApp(SID) && dpm(ctx).isUninstallBlocked(null, ctx.packageName) -> "sid"
        else -> null
    }

    fun lockDown(ctx: Context) {
        if (!isOwner(ctx)) return
        val d = dpm(ctx)
        val a = admin(ctx)
        RESTRICTIONS.forEach { d.addUserRestriction(a, it) }
        // A debug build keeps USB debugging so it can be tested; a real install doesn't.
        if (!BuildConfig.DEBUG) d.addUserRestriction(a, UserManager.DISALLOW_DEBUGGING_FEATURES)
        d.setUninstallBlocked(a, ctx.packageName, true)
        if (Build.VERSION.SDK_INT >= 30) d.setUserControlDisabledPackages(a, listOf(ctx.packageName))
        if (Build.VERSION.SDK_INT >= 33) {
            d.setPermissionGrantState(a, ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }
        d.setShortSupportMessage(a, "You need your parent's approval to change this.")
    }

    /**
     * Android lets nobody lock "Display over other apps", so if it's turned
     * off, every app but calls, messages and Settings closes until it's on again.
     */
    fun closeAppsIfTurnedOff(ctx: Context, store: Store) {
        if (!isOwner(ctx)) return
        val want = if (store.link == null || Settings.canDrawOverlays(ctx)) emptySet() else launchable(ctx) - kept(ctx)
        val before = store.suspended
        if (want == before) return
        val d = dpm(ctx)
        (before - want).toTypedArray().let { if (it.isNotEmpty()) d.setPackagesSuspended(admin(ctx), it, false) }
        val failed = if (want.isEmpty()) emptySet() else d.setPackagesSuspended(admin(ctx), want.toTypedArray(), true).toSet()
        store.suspended = want - failed
    }

    /** Gives the phone back, when the parent removes it on their computer. */
    fun release(ctx: Context, store: Store) {
        if (!isOwner(ctx)) return
        val d = dpm(ctx)
        val a = admin(ctx)
        store.suspended.toTypedArray().let { if (it.isNotEmpty()) d.setPackagesSuspended(a, it, false) }
        (RESTRICTIONS + UserManager.DISALLOW_DEBUGGING_FEATURES).forEach { d.clearUserRestriction(a, it) }
        if (Build.VERSION.SDK_INT >= 30) d.setUserControlDisabledPackages(a, emptyList())
        d.setUninstallBlocked(a, ctx.packageName, false)
        @Suppress("DEPRECATION") d.clearDeviceOwnerApp(ctx.packageName)
    }

    private fun launchable(ctx: Context): Set<String> = ctx.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
        .map { it.activityInfo.packageName }.toSet()

    private fun kept(ctx: Context): Set<String> {
        val home = ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        val dialer = ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        return setOfNotNull(ctx.packageName, home, dialer, Telephony.Sms.getDefaultSmsPackage(ctx), "com.android.settings", "com.android.emergency", "com.google.android.dialer")
    }

    private const val SID = "com.sidcon.sid.child"
}
