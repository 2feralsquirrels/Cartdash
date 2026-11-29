package com.cartdash

import android.app.Application
import com.cartdash.battery.BatteryMonitor
import com.cartdash.core.AppLog
import com.cartdash.gps.GpsManager
import com.cartdash.lighting.LightingController
import com.cartdash.lighting.SceneRepository
import com.cartdash.settings.Store
import com.cartdash.usb.UsbSerialHub
import com.cartdash.wled.NetworkBinder
import com.cartdash.wled.WledRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Simple manual dependency container; every module is optional and fails independently. */
class AppContainer(app: Application) {
    private val handler = CoroutineExceptionHandler { _, t -> AppLog.e("App", "Background task failed", t) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + handler)

    val store = Store(app, scope)
    val net = NetworkBinder(app)
    val usb = UsbSerialHub(app)
    val wled = WledRepository(scope, store.settings, net)
    val scenes = SceneRepository(store, scope)
    val lighting = LightingController(scope, wled, store.settings, store, scenes)
    val gps = GpsManager(scope, usb, store.settings, store)
    val battery = BatteryMonitor(scope, usb, store.settings, gps.state, store)

    fun start() {
        net.start()
        usb.start()
        wled.start()
        lighting.start()
        gps.start()
        battery.start()
    }
}

class CartDashApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        AppLog.i("App", "CartDash ${BuildConfig.VERSION_NAME} starting")
        container = AppContainer(this)
        container.start()
    }
}
