package com.sidcon.sid.parent

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Shows the keys only after the phone's own lock (fingerprint, face or PIN),
 * locks again as soon as the app leaves the screen, and can't be screenshotted.
 */
class MainActivity : FragmentActivity() {
    private val state = mutableStateOf(Screen())
    private var prompting = false
    private var scanning = false
    private lateinit var vault: Vault

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No screenshots of keys. Test builds allow them, so the screens can be checked.
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge()
        vault = Vault(this)
        val version = packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        setContent {
            SidApp(
                screen = state.value,
                version = version,
                actions = Actions(
                    unlock = ::unlock,
                    openSecurity = { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) },
                    scan = ::scan,
                    add = { name, secret -> state.value = state.value.copy(computers = vault.add(name, secret), justAdded = true) },
                    remove = { c -> state.value = state.value.copy(computers = vault.remove(c.id), justAdded = false) },
                ),
            )
        }
    }

    override fun onStart() {
        super.onStart()
        if (!state.value.unlocked) unlock()
    }

    override fun onStop() {
        super.onStop()
        if (!prompting && !scanning && !isChangingConfigurations) state.value = Screen()
    }

    private fun unlock() {
        if (prompting) return
        val auth = if (Build.VERSION.SDK_INT >= 30) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
            state.value = Screen(noLock = true)
            return
        }
        prompting = true
        val prompt = BiometricPrompt(this, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                prompting = false
                state.value = try {
                    Screen(unlocked = true, computers = vault.load())
                } catch (e: Exception) {
                    Screen(unlocked = true, problem = "The saved keys couldn't be read. This happens if the phone's screen lock was removed. Add the computers again.")
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                prompting = false
            }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock SID Parent")
                .setSubtitle("Only you can see your children's keys.")
                .setAllowedAuthenticators(auth)
                .build(),
        )
    }

    private fun scan(done: (String?) -> Unit) {
        scanning = true
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { scanning = false; done(it.rawValue) }
            .addOnCanceledListener { scanning = false; done(null) }
            .addOnFailureListener { scanning = false; done("") }
    }
}
