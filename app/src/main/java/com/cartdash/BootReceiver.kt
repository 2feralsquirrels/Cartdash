package com.cartdash

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.cartdash.core.AppLog

/**
 * Launches the dashboard when the head unit boots (ignition on).
 *
 * Android 10+ blocks most background activity launches, so on newer firmware the reliable
 * method is to set CartDash as the default Home app (see README). Many RK3399 car units
 * run Android 8–10 builds that still allow this receiver to start the activity directly.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? CartDashApp ?: return
        if (!app.container.store.settings.value.autoStart) return
        AppLog.i("Boot", "Boot completed (${intent.action}), launching dashboard")
        try {
            context.startActivity(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
        } catch (e: Exception) {
            AppLog.w("Boot", "Android blocked auto-launch; set CartDash as the Home app instead")
        }
    }
}
