package com.sidcon.sofie

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Setting Sofie up. Once it's connected there is nothing here to turn off:
 * only the parent's Mac can remove the phone.
 */
class MainActivity : ComponentActivity() {
    private val setup = mutableStateOf(Setup())
    private lateinit var store: Store
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = Store(this)
        setContent { SetupScreen(setup.value, SetupActions(::scan, ::link, ::allowOverlay, ::allowBattery)) }
    }

    override fun onResume() {
        super.onResume()
        Protect.lockDown(this)
        Watch.start(this)
        refresh()
    }

    private fun refresh() {
        setup.value = Setup(
            linked = store.link != null,
            overlay = Settings.canDrawOverlays(this),
            battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
            protectedBy = Protect.by(this),
        )
    }

    private fun link(text: String): String? {
        if (store.link != null) return null
        store.link = Store.parseLink(text) ?: return "That isn't a link from Sofie. Try again with the code on your Mac."
        store.lastSeq = 0
        store.state = "ready"
        Watch.start(this)
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        refresh()
        return null
    }

    private fun allowOverlay() = open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)

    @SuppressLint("BatteryLife")
    private fun allowBattery() = open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)

    private fun open(action: String) {
        try {
            startActivity(Intent(action, Uri.parse("package:$packageName")))
        } catch (e: android.content.ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun scan(done: (String?) -> Unit) {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { done(it.rawValue) }
            .addOnCanceledListener { done(null) }
            .addOnFailureListener { done("") }
    }
}
