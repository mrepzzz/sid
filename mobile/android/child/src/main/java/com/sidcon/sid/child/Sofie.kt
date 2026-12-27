package com.sidcon.sid.child

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager

/** Sofie, the app that shows the parent's messages over other apps. SID keeps it in place. */
object Sofie {
    const val PACKAGE = "com.sidcon.sofie"

    /** Only the real one: it's signed with the same key as SID. */
    fun installed(ctx: Context): Boolean =
        ctx.packageManager.checkSignatures(ctx.packageName, PACKAGE) == PackageManager.SIGNATURE_MATCH

    /**
     * Android has no way to lock "Display over other apps", so SID closes
     * the child's apps for as long as it's off.
     */
    fun turnedOff(ctx: Context): Boolean {
        if (!installed(ctx)) return false
        val uid = ctx.packageManager.getPackageUid(PACKAGE, 0)
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, PACKAGE) != AppOpsManager.MODE_ALLOWED
    }
}
