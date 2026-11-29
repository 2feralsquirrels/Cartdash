package com.cartdash.core

import android.content.Context
import android.content.Intent

data class LaunchableApp(val packageName: String, val label: String, val likelyCarPlay: Boolean)

/**
 * Lists and opens other installed apps. Used for CarPlay: on an Android head unit CarPlay
 * runs in the companion app of a USB CarPlay dongle (e.g. Carlinkit "AutoKit"), which
 * CartDash opens. Pressing Home returns to CartDash when it is the default Home app.
 */
object AppLauncher {
    private val carPlayHints = listOf("carplay", "autokit", "carlink", "zlink", "ccpa", "tlink", "smartlink", "phonelink", "easyconn", "carbit")

    fun list(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            pm.queryIntentActivities(intent, 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .filter { (pkg, _) -> pkg != context.packageName }
                .distinctBy { it.first }
                .map { (pkg, label) ->
                    val hay = (pkg + " " + label).lowercase()
                    LaunchableApp(pkg, label, carPlayHints.any { it in hay })
                }
                .sortedWith(compareBy({ !it.likelyCarPlay }, { it.label.lowercase() }))
        } catch (e: Exception) {
            AppLog.e("Launcher", "Could not list apps", e)
            emptyList()
        }
    }

    fun isInstalled(context: Context, pkg: String): Boolean =
        pkg.isNotBlank() && context.packageManager.getLaunchIntentForPackage(pkg) != null

    fun launch(context: Context, pkg: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            AppLog.i("Launcher", "Opened $pkg")
            true
        } catch (e: Exception) {
            AppLog.e("Launcher", "Could not open $pkg", e)
            false
        }
    }
}
