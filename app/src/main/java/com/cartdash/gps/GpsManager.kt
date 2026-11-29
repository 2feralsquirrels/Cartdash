package com.cartdash.gps

import com.cartdash.core.AppLog
import com.cartdash.settings.AppSettings
import com.cartdash.settings.BatterySource
import com.cartdash.settings.Store
import com.cartdash.usb.UsbSerialHub
import com.cartdash.usb.readLines
import com.hoho.android.usbserial.driver.UsbSerialPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

enum class GpsLink(val label: String) {
    NO_USB_HOST("USB host not supported"),
    NO_DEVICE("No GPS connected"),
    PERMISSION("Waiting for USB permission"),
    CONNECTING("Connecting"),
    NO_NMEA("Device sends no NMEA data"),
    CONNECTED("Connected"),
    SIMULATED("Simulated"),
}

data class TripStats(
    val distanceM: Double = 0.0,
    val maxMph: Double = 0.0,
    val movingMs: Long = 0L,
    val startedAt: Long = System.currentTimeMillis(),
) {
    val avgMph: Double get() = if (movingMs < 5000) 0.0 else (distanceM / 1609.344) / (movingMs / 3_600_000.0)
    fun toJson() = JSONObject().put("d", distanceM).put("max", maxMph).put("mv", movingMs).put("start", startedAt).toString()

    companion object {
        fun fromJson(s: String?): TripStats = try {
            val o = JSONObject(s ?: "")
            TripStats(o.optDouble("d", 0.0), o.optDouble("max", 0.0), o.optLong("mv", 0L), o.optLong("start", System.currentTimeMillis()))
        } catch (e: Exception) {
            TripStats()
        }
    }
}

data class GpsState(
    val link: GpsLink = GpsLink.NO_DEVICE,
    val deviceLabel: String = "",
    val baud: Int = 0,
    val hasFix: Boolean = false,
    val stale: Boolean = true,
    val satellitesUsed: Int = 0,
    val satellitesInView: Int = 0,
    val hdop: Double? = null,
    val speedMph: Double = 0.0,      // smoothed, zeroed when stationary
    val rawSpeedMph: Double = 0.0,
    val lat: Double? = null,
    val lon: Double? = null,
    val altitudeM: Double? = null,
    val lastFixAt: Long = 0L,
    val sentenceCount: Long = 0L,
    val trip: TripStats = TripStats(),
    val error: String? = null,
) {
    /** True when a valid, fresh speed is available to show. */
    val speedAvailable: Boolean get() = (link == GpsLink.CONNECTED || link == GpsLink.SIMULATED) && hasFix && !stale
}

/**
 * USB GPS speedometer. Reads NMEA 0183 from any USB serial receiver, derives speed over ground
 * from RMC (or VTG), smooths it, suppresses stationary drift and tracks a persistent trip.
 * No Google services, network or Android location permission are involved.
 */
class GpsManager(
    private val scope: CoroutineScope,
    private val hub: UsbSerialHub,
    private val settings: StateFlow<AppSettings>,
    private val store: Store,
) {
    private val _state = MutableStateFlow(GpsState(trip = TripStats.fromJson(store.tripJson)))
    val state: StateFlow<GpsState> = _state.asStateFlow()

    private val _nmeaLog = MutableStateFlow<List<String>>(emptyList())
    val nmeaLog: StateFlow<List<String>> = _nmeaLog.asStateFlow()

    private var smoothed = 0.0
    private var moving = false
    private var lastPosLat: Double? = null
    private var lastPosLon: Double? = null
    private var lastPosTime = 0L
    private var lastValidAt = 0L
    private val permissionAsked = mutableSetOf<String>()
    private val inViewByTalker = java.util.concurrent.ConcurrentHashMap<String, Int>()

    fun start() {
        scope.launch {
            settings.map { Triple(it.demoMode, it.gpsDeviceKey, it.gpsBaud) }.distinctUntilChanged()
                .collectLatest { (demo, _, _) -> if (demo) runDemo() else runUsb() }
        }
        // Staleness watchdog and periodic trip persistence (survives ignition power cuts).
        scope.launch {
            var lastSave = 0L
            var savedTrip: TripStats? = null
            while (true) {
                delay(500)
                val now = System.currentTimeMillis()
                if (now - lastValidAt > STALE_MS && !_state.value.stale) {
                    _state.update { it.copy(stale = true, speedMph = 0.0) }
                    smoothed = 0.0; moving = false
                }
                val trip = _state.value.trip
                if (now - lastSave > 15_000 && trip != savedTrip) {
                    store.saveTrip(trip.toJson()); savedTrip = trip; lastSave = now
                }
            }
        }
    }

    fun resetTrip() {
        _state.update { it.copy(trip = TripStats()) }
        scope.launch { store.saveTrip(TripStats().toJson()) }
        AppLog.i("GPS", "Trip reset")
    }

    // ------------------------------------------------------------------ USB

    private suspend fun runUsb() {
        if (!hub.usbHostSupported) {
            _state.update { it.copy(link = GpsLink.NO_USB_HOST, deviceLabel = "") }
            return
        }
        while (true) {
            val s = settings.value
            val batteryKey = if (s.batterySource != BatterySource.NONE) s.batteryDeviceKey else ""
            val candidates = hub.candidates(s.gpsDeviceKey)
                .filter { batteryKey.isBlank() || it.key != batteryKey }
            if (candidates.isEmpty()) {
                _state.update { it.copy(link = GpsLink.NO_DEVICE, deviceLabel = "", hasFix = false, stale = true, speedMph = 0.0) }
                waitForUsbChange(3000)
                continue
            }
            var connectedAny = false
            for (dev in candidates) {
                if (!dev.hasPermission) {
                    _state.update { it.copy(link = GpsLink.PERMISSION, deviceLabel = dev.label) }
                    if (dev.key !in permissionAsked) {
                        permissionAsked += dev.key
                        hub.requestPermission(dev.key)
                        hub.refresh()
                    }
                    continue
                }
                connectedAny = runDevice(dev.key, dev.label) || connectedAny
            }
            if (!connectedAny) waitForUsbChange(3000) else delay(1500)
        }
    }

    /** Returns true if NMEA was received from the device before it failed. */
    private suspend fun runDevice(key: String, label: String): Boolean {
        var port: UsbSerialPort? = null
        var gotData = false
        try {
            _state.update { it.copy(link = GpsLink.CONNECTING, deviceLabel = label, error = null) }
            val configured = settings.value.gpsBaud
            val bauds = if (configured > 0) listOf(configured) else AUTO_BAUDS
            port = hub.open(key, bauds.first())
            val p = port
            var baud = 0
            for (b in bauds) {
                if (b != bauds.first()) hub.setBaud(p, b)
                if (probeNmea(p, 2500)) { baud = b; break }
            }
            if (baud == 0) {
                _state.update { it.copy(link = GpsLink.NO_NMEA, error = "No NMEA sentences at ${bauds.joinToString("/")} baud") }
                AppLog.w("GPS", "$label: no NMEA data detected")
                delay(3000)
                return false
            }
            gotData = true
            AppLog.i("GPS", "Receiving NMEA from $label at $baud baud")
            _state.update { it.copy(link = GpsLink.CONNECTED, baud = baud, deviceLabel = label) }
            readLines(p) { line -> onLine(line) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("GPS", "$label disconnected: ${e.message}")
            _state.update { it.copy(link = GpsLink.CONNECTING, error = e.message, hasFix = false) }
            delay(1000)
        } finally {
            hub.release(key, port)
        }
        return gotData
    }

    private suspend fun probeNmea(port: UsbSerialPort, ms: Long): Boolean = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + ms
        val buf = ByteArray(1024)
        val sb = StringBuilder()
        while (System.currentTimeMillis() < deadline) {
            val n = port.read(buf, 300)
            for (i in 0 until max(n, 0)) {
                val c = (buf[i].toInt() and 0xFF).toChar()
                if (c == '\n') {
                    val line = sb.toString().trim()
                    sb.setLength(0)
                    if (line.startsWith("$") && Nmea.parse(line) != null) return@withContext true
                    if (line.startsWith("\$G") && line.contains('*')) return@withContext true
                } else if (sb.length < 300) sb.append(c) else sb.setLength(0)
            }
        }
        false
    }

    private suspend fun waitForUsbChange(timeoutMs: Long) {
        val current = hub.changes.value
        withTimeoutOrNull(timeoutMs) { hub.changes.first { it != current } }
        hub.refresh()
    }

    // ------------------------------------------------------------------ processing

    private fun onLine(line: String) {
        _nmeaLog.update { (if (it.size >= 80) it.drop(it.size - 79) else it) + line }
        val sentence = Nmea.parse(line) ?: return
        _state.update { it.copy(sentenceCount = it.sentenceCount + 1) }
        when (sentence) {
            is NmeaSentence.Rmc -> {
                if (sentence.valid) {
                    sentence.speedKnots?.let { onSpeed(it * Nmea.KNOTS_TO_MPH) }
                    if (sentence.lat != null && sentence.lon != null) onPosition(sentence.lat, sentence.lon)
                } else {
                    _state.update { it.copy(hasFix = false) }
                }
            }
            is NmeaSentence.Vtg -> {
                // Only used when no RMC speed arrives (some receivers are configured for VTG only)
                if (sentence.valid && System.currentTimeMillis() - lastValidAt > 1500) {
                    val mph = sentence.speedKnots?.times(Nmea.KNOTS_TO_MPH) ?: sentence.speedKmh?.times(Nmea.KMH_TO_MPH)
                    mph?.let { onSpeed(it) }
                }
            }
            is NmeaSentence.Gga -> _state.update {
                it.copy(satellitesUsed = sentence.satellites, hdop = sentence.hdop, altitudeM = sentence.altitudeM,
                    hasFix = sentence.fixQuality > 0)
            }
            is NmeaSentence.Gsv -> {
                // One GSV group per constellation (GP, GL, GA, GB...); total = sum of the latest of each.
                inViewByTalker[sentence.talker] = sentence.inView
                _state.update { it.copy(satellitesInView = inViewByTalker.values.sum()) }
            }
        }
    }

    private fun onSpeed(rawMph: Double) {
        val now = System.currentTimeMillis()
        lastValidAt = now
        val s = settings.value
        val alpha = s.speedSmoothing.toDouble()
        smoothed = if (smoothed == 0.0 && rawMph > 0) rawMph * (1 - alpha) else alpha * smoothed + (1 - alpha) * rawMph
        // Hysteresis: start moving above threshold + 0.5 mph, stop below threshold.
        val th = s.stationaryThresholdMph.toDouble()
        moving = if (moving) smoothed >= th else smoothed >= th + 0.5
        val display = if (moving) smoothed else 0.0
        _state.update {
            it.copy(hasFix = true, stale = false, rawSpeedMph = rawMph, speedMph = display, lastFixAt = now,
                trip = it.trip.copy(maxMph = max(it.trip.maxMph, display)))
        }
    }

    private fun onPosition(lat: Double, lon: Double) {
        val now = System.currentTimeMillis()
        val pLat = lastPosLat
        val pLon = lastPosLon
        val dt = now - lastPosTime
        if (pLat != null && pLon != null && dt in 1..5000 && moving) {
            val d = Nmea.haversineM(pLat, pLon, lat, lon)
            // Reject GPS jumps faster than 60 mph equivalent
            if (d / (dt / 1000.0) < 27.0) {
                _state.update { it.copy(trip = it.trip.copy(distanceM = it.trip.distanceM + d, movingMs = it.trip.movingMs + dt)) }
            }
        }
        lastPosLat = lat; lastPosLon = lon; lastPosTime = now
        _state.update { it.copy(lat = lat, lon = lon) }
    }

    // ------------------------------------------------------------------ demo

    private suspend fun runDemo() {
        _state.update { it.copy(link = GpsLink.SIMULATED, deviceLabel = "Simulated GPS", baud = 0, error = null) }
        var t = 0.0
        var lat = 33.4484
        var lon = -112.0740
        val start = System.currentTimeMillis()
        while (true) {
            delay(200)
            t += 0.2
            val mph = max(0.0, 9.0 + 10.0 * sin(2 * PI * t / 40.0))
            lat += (mph * 0.44704 * 0.2) / 111_320.0
            val sentenceTime = ((System.currentTimeMillis() - start) / 1000) % 86400
            onLine("\$GPSIM,simulated,%.1f mph,t=%d".format(mph, sentenceTime))
            _state.update { it.copy(satellitesUsed = 9, satellitesInView = 14, hdop = 0.9, altitudeM = 331.0) }
            onSpeed(mph)
            onPosition(lat, lon)
        }
    }

    companion object {
        private const val STALE_MS = 3000L
        private val AUTO_BAUDS = listOf(9600, 4800, 38400, 115200, 57600, 19200)
    }
}
