package com.sidcon.sid.child

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.UserManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on an emulator where SID was made Device Owner with
 * `adb shell dpm set-device-owner com.sidcon.sid.child/.Admin`.
 */
@RunWith(AndroidJUnit4::class)
class DeviceOwnerTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
    private val users = ctx.getSystemService(UserManager::class.java)

    /** An app the child could open, that isn't SID or one SID keeps open. */
    private fun someApp(): String = Apps.launchable(ctx).map { it.pkg }.first { it !in Apps.kept(ctx) }

    private fun suspended(pkg: String) = ctx.packageManager.isPackageSuspended(pkg)

    @Test
    fun sidManagesThePhone() {
        assertTrue("SID isn't Device Owner", Policy.isOwner(ctx))
        Policy.lockDown(ctx)
        for (r in listOf(
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_CONFIG_DATE_TIME,
            UserManager.DISALLOW_APPS_CONTROL,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
        )) {
            assertTrue("$r isn't set", users.hasUserRestriction(r))
        }
        assertTrue("SID can be uninstalled", dpm.isUninstallBlocked(Policy.admin(ctx), ctx.packageName))
    }

    @Test
    fun closesAndReopensApps() {
        val app = someApp()
        val closed = Policy.suspend(ctx, setOf(app), emptySet())
        assertEquals(setOf(app), closed)
        assertTrue(suspended(app))
        assertEquals(emptySet<String>(), Policy.suspend(ctx, emptySet(), closed))
        assertFalse(suspended(app))
    }

    @Test
    fun guardAppliesSavedRules() {
        val app = someApp()
        val store = Store(ctx)
        store.config = Config(rules = mapOf(app to Rule(Mode.BLOCK)))
        Guard.start(ctx)
        val deadline = System.currentTimeMillis() + 20_000
        while (!suspended(app) && System.currentTimeMillis() < deadline) Thread.sleep(500)
        assertTrue("Guard didn't close the blocked app within 20 s", suspended(app))

        store.config = Config()
        val back = System.currentTimeMillis() + 20_000
        while (suspended(app) && System.currentTimeMillis() < back) Thread.sleep(500)
        assertFalse("Guard didn't reopen the app within 20 s", suspended(app))
    }

    @Test
    fun keyIsStoredEncrypted() {
        val store = Store(ctx)
        val key = ByteArray(20) { it.toByte() }
        store.secret = key
        assertNotNull(store.secret)
        assertTrue(key.contentEquals(store.secret))
        val raw = ctx.getSharedPreferences("sid", Context.MODE_PRIVATE).getString("secret", "")!!
        assertFalse(raw.contains(android.util.Base64.encodeToString(key, android.util.Base64.NO_WRAP)))
        store.secret = null
    }
}
