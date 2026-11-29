package com.cartdash.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.cartdash.core.AppLog
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

data class UsbSerialDevice(
    val key: String,          // "VID:PID:deviceName" – stable while plugged into the same port
    val vendorId: Int,
    val productId: Int,
    val label: String,
    val driverName: String,
    val hasPermission: Boolean,
) {
    val vidPid: String get() = "%04X:%04X".format(vendorId, productId)
}

/**
 * Finds USB serial adapters (GPS pucks, battery monitors), handles Android's USB permission
 * prompt, and opens ports. Shared by the GPS and battery modules; a device opened by one
 * module is not offered to the other.
 */
class UsbSerialHub(private val context: Context) {
    private val usb = context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val _devices = MutableStateFlow<List<UsbSerialDevice>>(emptyList())
    val devices: StateFlow<List<UsbSerialDevice>> = _devices.asStateFlow()

    /** Incremented on every attach/detach so readers can react immediately. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    val usbHostSupported: Boolean =
        usb != null && context.packageManager.hasSystemFeature("android.hardware.usb.host")

    private val claimed = mutableSetOf<String>()
    private var pendingPermission: CompletableDeferred<Boolean>? = null

    private val prober: UsbSerialProber by lazy {
        val table = UsbSerialProber.getDefaultProbeTable()
        // u-blox receivers enumerate as CDC-ACM
        listOf(0x01A4, 0x01A5, 0x01A6, 0x01A7, 0x01A8, 0x01A9).forEach { table.addProduct(0x1546, it, CdcAcmSerialDriver::class.java) }
        UsbSerialProber(table)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    pendingPermission?.complete(granted)
                    refresh()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    AppLog.i("USB", if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) "Device attached" else "Device detached")
                    refresh()
                    _changes.value++
                }
            }
        }
    }

    fun start() {
        if (usb == null) {
            AppLog.w("USB", "This device has no USB host service")
            return
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
        val sys = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, receiver, sys, ContextCompat.RECEIVER_EXPORTED)
        refresh()
    }

    /** Called by MainActivity when Android launches it for a newly attached device. */
    fun onDeviceAttachedIntent() {
        refresh()
        _changes.value++
    }

    fun refresh() {
        _devices.value = findDrivers().map { d ->
            val dev = d.device
            UsbSerialDevice(
                key = keyOf(dev),
                vendorId = dev.vendorId,
                productId = dev.productId,
                label = listOfNotNull(dev.manufacturerNameSafe(), dev.productNameSafe()).joinToString(" ").ifBlank { "USB serial device" },
                driverName = d.javaClass.simpleName.removeSuffix("SerialDriver"),
                hasPermission = usb?.hasPermission(dev) == true,
            )
        }
    }

    private fun findDrivers(): List<UsbSerialDriver> {
        val m = usb ?: return emptyList()
        val found = try { prober.findAllDrivers(m) } catch (e: Exception) { emptyList() }
        val knownDevices = found.map { it.device.deviceName }.toSet()
        // Any other device exposing a CDC communications interface is treated as CDC-ACM.
        val extra = m.deviceList.values.filter { it.deviceName !in knownDevices && it.hasCdcInterface() }
            .map { CdcAcmSerialDriver(it) }
        return found + extra
    }

    fun isClaimed(key: String) = synchronized(claimed) { key in claimed }

    /** Device keys not in use by another module, optionally restricted to [preferredKey]. */
    fun candidates(preferredKey: String, excludeOthers: Boolean = true): List<UsbSerialDevice> {
        val list = _devices.value.filter { !excludeOthers || !isClaimed(it.key) }
        if (preferredKey.isBlank()) return list
        // Match exact key first, then same VID:PID (device name changes if moved to another port)
        val exact = list.filter { it.key == preferredKey }
        if (exact.isNotEmpty()) return exact
        val vidPid = preferredKey.split(":").take(2).joinToString(":")
        return list.filter { "%04X:%04X".format(it.vendorId, it.productId) == vidPid }
    }

    suspend fun requestPermission(key: String): Boolean {
        val m = usb ?: return false
        val dev = m.deviceList.values.firstOrNull { keyOf(it) == key } ?: return false
        if (m.hasPermission(dev)) return true
        val deferred = CompletableDeferred<Boolean>()
        pendingPermission = deferred
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(context, 0, Intent(ACTION_PERMISSION).setPackage(context.packageName), flags)
        m.requestPermission(dev, pi)
        AppLog.i("USB", "Asked for permission to use $key")
        return withTimeoutOrNull(60_000) { deferred.await() } ?: false
    }

    /** Opens the first port of [key] at [baud]. Caller must call [release] when done. */
    suspend fun open(key: String, baud: Int): UsbSerialPort = withContext(Dispatchers.IO) {
        val m = usb ?: throw IOException("USB host not supported")
        val driver = findDrivers().firstOrNull { keyOf(it.device) == key } ?: throw IOException("Device $key not found")
        if (!m.hasPermission(driver.device)) throw IOException("No USB permission for $key")
        val conn = m.openDevice(driver.device) ?: throw IOException("Could not open $key")
        val port = driver.ports.firstOrNull() ?: throw IOException("$key has no serial port")
        port.open(conn)
        port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        runCatching { port.setDTR(true) }
        runCatching { port.setRTS(true) }
        synchronized(claimed) { claimed += key }
        port
    }

    fun release(key: String, port: UsbSerialPort?) {
        runCatching { port?.close() }
        synchronized(claimed) { claimed -= key }
    }

    /** Re-applies the baud rate on an open port (used by auto-baud detection). */
    fun setBaud(port: UsbSerialPort, baud: Int) {
        port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
    }

    companion object {
        private const val ACTION_PERMISSION = "com.cartdash.USB_PERMISSION"

        fun keyOf(d: UsbDevice) = "%04X:%04X:%s".format(d.vendorId, d.productId, d.deviceName)

        private fun UsbDevice.hasCdcInterface(): Boolean =
            (0 until interfaceCount).any { getInterface(it).interfaceClass == UsbConstants.USB_CLASS_COMM }

        private fun UsbDevice.manufacturerNameSafe(): String? = try { manufacturerName } catch (e: Exception) { null }
        private fun UsbDevice.productNameSafe(): String? = try { productName } catch (e: Exception) { null }
    }
}

/**
 * Reads ASCII lines from a serial port until cancelled or the port fails.
 * [onLine] is called on the IO thread for every complete line (CR/LF stripped).
 */
suspend fun readLines(port: UsbSerialPort, onLine: (String) -> Unit) = withContext(Dispatchers.IO) {
    val buf = ByteArray(4096)
    val sb = StringBuilder()
    while (currentCoroutineContext().isActive) {
        val n = port.read(buf, 500)
        if (n < 0) throw IOException("Port closed")
        for (i in 0 until n) {
            val c = (buf[i].toInt() and 0xFF).toChar()
            when (c) {
                '\n' -> {
                    val line = sb.toString().trim('\r', ' ')
                    sb.setLength(0)
                    if (line.isNotEmpty()) onLine(line)
                }
                else -> if (sb.length < 512) sb.append(c) else sb.setLength(0)
            }
        }
    }
}
