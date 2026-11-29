package com.cartdash

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.cartdash.core.AppLog
import com.cartdash.settings.AppSettings
import com.cartdash.ui.CartDashRoot
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val container get() = (application as CartDashApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        handleIntent(intent)

        setContent { CartDashRoot(container) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                container.store.settings
                    .map { listOf(it.kioskMode, it.keepScreenOn, it.screenBrightness, it.carPlayPackage) }
                    .distinctUntilChanged()
                    .collect { applyWindowSettings(container.store.settings.value) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Re-hide the bars after dialogs/permission prompts.
        if (hasFocus) applyWindowSettings(container.store.settings.value)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            AppLog.i("USB", "Launched for attached USB device")
            container.usb.onDeviceAttachedIntent()
        }
    }

    private fun applyWindowSettings(s: AppSettings) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (s.kioskMode) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            tryStartLockTask()
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            runCatching { stopLockTask() }
        }

        if (s.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val lp = window.attributes
        lp.screenBrightness = if (s.screenBrightness < 0f) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        else s.screenBrightness.coerceIn(0.02f, 1f)
        window.attributes = lp
    }

    /**
     * Full lock-task (true kiosk) only works when CartDash is provisioned as device owner
     * (see README). Otherwise the app relies on being the Home app plus hidden system bars.
     */
    private fun tryStartLockTask() {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
        if (dpm.isDeviceOwnerApp(packageName)) {
            // The CarPlay app must be allowed too, or lock-task mode would block opening it.
            val allowed = listOf(packageName, container.store.settings.value.carPlayPackage).filter { it.isNotBlank() }
            runCatching { dpm.setLockTaskPackages(AdminReceiver.component(this), allowed.toTypedArray()) }
        }
        if (dpm.isLockTaskPermitted(packageName)) {
            runCatching { startLockTask() }
        }
    }
}
