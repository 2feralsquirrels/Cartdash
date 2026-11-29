package com.cartdash

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context

/**
 * Optional. Only used if you provision CartDash as *device owner* (README › Full kiosk lock),
 * which allows true lock-task mode: no Home/Recents escape, no status-bar pull-down.
 */
class AdminReceiver : DeviceAdminReceiver() {
    companion object {
        fun component(context: Context) = ComponentName(context, AdminReceiver::class.java)

        fun isDeviceOwner(context: Context): Boolean {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return false
            return dpm.isDeviceOwnerApp(context.packageName)
        }

        /** Gives up device-owner status so the app can be uninstalled or kiosk lock removed for good. */
        @Suppress("DEPRECATION")
        fun releaseDeviceOwner(context: Context) {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
            if (dpm.isDeviceOwnerApp(context.packageName)) {
                runCatching { dpm.setLockTaskPackages(component(context), emptyArray()) }
                dpm.clearDeviceOwnerApp(context.packageName)
            }
        }
    }
}
