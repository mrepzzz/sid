package com.sidcon.sid.child

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.sidcon.sid.common.Gate
import java.security.SecureRandom

/** What the screen shows: set by the activity, drawn by [SidChild]. */
data class View(
    val owner: Boolean = false,
    val paired: Boolean = false,
    val usage: Boolean = false,
    val unlocked: Boolean = false,
    val config: Config = Config(),
    val apps: List<App> = emptyList(),
    val used: Map<String, Long> = emptyMap(),
    val closed: Set<String> = emptySet(),
    val pairing: ByteArray? = null,
)

class MainActivity : ComponentActivity() {
    private val view = mutableStateOf(View())
    private lateinit var store: Store
    private var unlockedUntil = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No screenshots of keys. Test builds allow them, so the screens can be checked.
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge()
        store = Store(this)
        val version = packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        setContent {
            SidChild(view.value, version, ChildActions(
                key = ::tryKey,
                pair = ::pair,
                save = ::save,
                lock = ::lock,
                remove = ::remove,
                openUsage = { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                touch = ::touch,
            ))
        }
    }

    override fun onResume() {
        super.onResume()
        Policy.lockDown(this)
        Guard.start(this)
        refresh()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) lock()
    }

    private fun refresh() {
        val owner = Policy.isOwner(this)
        val paired = store.secret != null
        if (System.currentTimeMillis() > unlockedUntil) unlockedUntil = 0
        view.value = View(
            owner = owner,
            paired = paired,
            usage = Usage.allowed(this),
            unlocked = unlockedUntil > 0,
            config = store.config,
            apps = if (owner) Apps.launchable(this) else emptyList(),
            used = Usage.today(this) ?: emptyMap(),
            closed = store.suspended,
            pairing = if (owner && !paired) view.value.pairing ?: ByteArray(20).also(SecureRandom()::nextBytes) else null,
        )
    }

    /** Keeps the parent's session open for 5 minutes after their last change. */
    private fun touch(): Boolean {
        if (System.currentTimeMillis() > unlockedUntil) {
            lock()
            return false
        }
        unlockedUntil = System.currentTimeMillis() + SESSION_MS
        return true
    }

    private fun check(code: String): String? {
        val secret = store.secret ?: return "SID isn't set up yet."
        val gate = store.gate()
        val r = gate.attempt(secret, code, System.currentTimeMillis() / 1000)
        store.save(gate)
        return when (r) {
            Gate.Result.Ok -> null
            Gate.Result.Wrong -> "That key is wrong or already used. Enter the one showing in SID Parent now."
            is Gate.Result.Wait -> "Too many wrong keys. Try again in ${(r.seconds + 59) / 60} min."
        }
    }

    private fun tryKey(code: String): String? {
        check(code)?.let { return it }
        unlockedUntil = System.currentTimeMillis() + SESSION_MS
        refresh()
        return null
    }

    private fun pair(code: String): String? {
        val secret = view.value.pairing ?: return null
        val gate = Gate()
        if (gate.attempt(secret, code, System.currentTimeMillis() / 1000) != Gate.Result.Ok) {
            return "That key doesn't match. Scan the QR code again, then type the key SID Parent shows."
        }
        store.secret = secret
        store.save(gate)
        unlockedUntil = System.currentTimeMillis() + SESSION_MS
        refresh()
        return null
    }

    private fun save(c: Config) {
        if (!touch()) return
        store.config = c
        Enforcer.run(this)
        refresh()
    }

    private fun lock() {
        unlockedUntil = 0
        refresh()
    }

    /** Needs a new key even while unlocked: removing SID can't be undone by the child. */
    private fun remove(code: String): String? {
        check(code)?.let { return it }
        Policy.release(this, store.suspended)
        store.clear()
        stopService(Intent(this, Guard::class.java))
        startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")))
        refresh()
        return null
    }

    private companion object {
        const val SESSION_MS = 5 * 60_000L
    }
}
