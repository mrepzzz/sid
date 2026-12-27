package com.sidcon.sid.child

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.UserManager

class Admin : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        Policy.lockDown(context)
        Guard.start(context)
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        Policy.lockDown(context)
        Guard.start(context)
    }
}

/**
 * What SID asks Android to enforce as the phone's Device Owner. These aren't
 * settings the child can turn off: Settings hides or greys them out, and
 * SID itself can't be stopped, disabled or uninstalled.
 */
object Policy {
    /** Always on while SID manages the phone. */
    private val ALWAYS = listOf(
        UserManager.DISALLOW_FACTORY_RESET,
        UserManager.DISALLOW_SAFE_BOOT,
        UserManager.DISALLOW_ADD_USER,
        UserManager.DISALLOW_REMOVE_USER,
        UserManager.DISALLOW_CONFIG_DATE_TIME,
        UserManager.DISALLOW_APPS_CONTROL,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
        UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA,
        UserManager.DISALLOW_USB_FILE_TRANSFER,
    )

    fun admin(ctx: Context) = ComponentName(ctx, Admin::class.java)

    private fun dpm(ctx: Context) = ctx.getSystemService(DevicePolicyManager::class.java)

    fun isOwner(ctx: Context) = dpm(ctx).isDeviceOwnerApp(ctx.packageName)

    /** A debug build keeps USB debugging so it can be tested; a real install doesn't. */
    private fun debuggable(ctx: Context) = ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    fun lockDown(ctx: Context) {
        if (!isOwner(ctx)) return
        val d = dpm(ctx)
        val a = admin(ctx)
        ALWAYS.forEach { d.addUserRestriction(a, it) }
        if (!debuggable(ctx)) d.addUserRestriction(a, UserManager.DISALLOW_DEBUGGING_FEATURES)
        d.setUninstallBlocked(a, ctx.packageName, true)
        if (Build.VERSION.SDK_INT >= 30) d.setAutoTimeEnabled(a, true) else @Suppress("DEPRECATION") d.setAutoTimeRequired(a, true)
        if (Build.VERSION.SDK_INT >= 33) {
            d.setPermissionGrantState(a, ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }
        d.setShortSupportMessage(a, "You need your parent's approval to use this.")
        d.setLongSupportMessage(a, "SID manages this phone for your parent. Ask them if you need more time or a new app.")
    }

    /** Installing new apps: off when the parent says so, except while they allow it for a moment. */
    fun installs(ctx: Context, c: Config, now: Long) {
        val d = dpm(ctx)
        val a = admin(ctx)
        val open = now < c.installsUntil
        if (c.blockInstalls && !open) d.addUserRestriction(a, UserManager.DISALLOW_INSTALL_APPS) else d.clearUserRestriction(a, UserManager.DISALLOW_INSTALL_APPS)
        if (open) d.clearUserRestriction(a, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY)
        else d.addUserRestriction(a, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY)
    }

    /** Sofie shows the parent's messages on this phone, so the child can't remove or stop it either. */
    fun protectSofie(ctx: Context) {
        val d = dpm(ctx)
        val a = admin(ctx)
        val there = Sofie.installed(ctx)
        if (there && !d.isUninstallBlocked(a, Sofie.PACKAGE)) d.setUninstallBlocked(a, Sofie.PACKAGE, true)
        if (Build.VERSION.SDK_INT >= 30) {
            val want = listOfNotNull(ctx.packageName, Sofie.PACKAGE.takeIf { there })
            if (d.getUserControlDisabledPackages(a).toSet() != want.toSet()) d.setUserControlDisabledPackages(a, want)
        }
    }

    /** Closes these apps and opens any others SID closed before. Returns what is closed now. */
    fun suspend(ctx: Context, want: Set<String>, before: Set<String>): Set<String> {
        val d = dpm(ctx)
        val a = admin(ctx)
        val reopen = (before - want).toTypedArray()
        if (reopen.isNotEmpty()) d.setPackagesSuspended(a, reopen, false)
        val failed = if (want.isEmpty()) emptyArray() else d.setPackagesSuspended(a, want.toTypedArray(), true)
        return want - failed.toSet()
    }

    /** Gives the phone back: everything SID set is undone and SID can be uninstalled. */
    fun release(ctx: Context, closed: Set<String>) {
        val d = dpm(ctx)
        val a = admin(ctx)
        if (closed.isNotEmpty()) d.setPackagesSuspended(a, closed.toTypedArray(), false)
        (ALWAYS + UserManager.DISALLOW_DEBUGGING_FEATURES + UserManager.DISALLOW_INSTALL_APPS).forEach { d.clearUserRestriction(a, it) }
        d.setUninstallBlocked(a, ctx.packageName, false)
        d.setUninstallBlocked(a, Sofie.PACKAGE, false)
        if (Build.VERSION.SDK_INT >= 30) d.setUserControlDisabledPackages(a, emptyList())
        @Suppress("DEPRECATION") d.clearDeviceOwnerApp(ctx.packageName)
    }
}
