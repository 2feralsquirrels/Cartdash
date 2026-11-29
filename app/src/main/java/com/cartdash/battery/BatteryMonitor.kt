package com.cartdash.battery

import com.cartdash.core.AppLog
import com.cartdash.gps.GpsState
import com.cartdash.settings.AppSettings
import com.cartdash.settings.BatterySource
import com.cartdash.settings.Chemistry
import com.cartdash.settings.Store
import com.cartdash.usb.UsbSerialHub
import com.cartdash.usb.readLines
import com.hoho.android.usbserial.driver.UsbSerialPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** One raw measurement from a monitor. Current: positive = discharging (draw), negative = charging. */
data class RawBatterySample(
    val voltage: Double?,
    val currentA: Double?,
    val socPct: Double? = null,     // only if the monitor computes it itself (e.g. SmartShunt)
    val temperatureC: Double? = null,
    val timeToGoMin: Int? = null,
)

enum class BatteryLink(val label: String) {
    NOT_INSTALLED("Not installed"),
    NO_DEVICE("Monitor not connected"),
    PERMISSION("Waiting for USB permission"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    STALE("No data from monitor"),
    SIMULATED("Simulated"),
}

data class BatteryState(
    val link: BatteryLink = BatteryLink.NOT_INSTALLED,
    val deviceLabel: String = "",
    val voltage: Double? = null,
    val currentA: Double? = null,
    val powerW: Double? = null,
    val socPct: Double? = null,
    val socSource: String = "",
    val remainingAh: Double? = null,
    val rangeMiles: Double? = null,
    val charging: Boolean? = null,
    val lowWarning: Boolean = false,
    val temperatureC: Double? = null,
    val lastUpdate: Long = 0L,
) {
    val hasData: Boolean get() = (link == BatteryLink.CONNECTED || link == BatteryLink.SIMULATED) && voltage != null
}

/**
 * Battery monitoring. Hardware is optional: with no monitor the dashboard shows
 * "Not installed" — readings are never invented. Two real protocols are supported over USB
 * serial, plus a clearly-labelled simulation for demo mode:
 *
 *  - Victron VE.Direct text protocol (SmartShunt / BMV via VE.Direct-USB cable, 19200 baud)
 *  - Newline-delimited JSON, e.g. {"v":50.92,"i":31.4,"t":24.0} from a custom ESP32 monitor
 *
 * State of charge uses the monitor's own SOC if it reports one, otherwise Peukert-corrected
 * coulomb counting, re-anchored to the resting-voltage curve after the pack has rested.
 */
class BatteryMonitor(
    private val scope: CoroutineScope,
    private val hub: UsbSerialHub,
    private val settings: StateFlow<AppSettings>,
    private val gps: StateFlow<GpsState>,
    private val store: Store,
) {
    private val _state = MutableStateFlow(BatteryState())
    val state: StateFlow<BatteryState> = _state.asStateFlow()

    private val _rawLog = MutableStateFlow<List<String>>(emptyList())
    val rawLog: StateFlow<List<String>> = _rawLog.asStateFlow()

    // Coulomb counter
    private var socFraction: Double? = null
    private var lastSampleAt = 0L
    private var restingSince = 0L
    private var avgDrawA = 0.0
    private var avgMph = 0.0
    private var lastPersist = 0L

    init {
        runCatching {
            val o = JSONObject(store.batterySocJson ?: "")
            // Trust a saved SOC only if it is recent (lead-acid recovers while parked).
            if (System.currentTimeMillis() - o.optLong("t") < 12 * 3600_000L) socFraction = o.optDouble("soc")
        }
    }

    fun start() {
        scope.launch {
            settings.map { Triple(it.demoMode, it.batterySource, it.batteryDeviceKey to it.batteryBaud) }.distinctUntilChanged()
                .collectLatest { (demo, source, dev) ->
                    when {
                        demo -> runDemo()
                        source == BatterySource.NONE -> { _state.value = BatteryState(link = BatteryLink.NOT_INSTALLED) }
                        else -> runSerial(source, dev.first, dev.second)
                    }
                }
        }
        scope.launch {
            while (true) {
                delay(2000)
                val st = _state.value
                if (st.link == BatteryLink.CONNECTED && System.currentTimeMillis() - st.lastUpdate > 10_000) {
                    _state.update { it.copy(link = BatteryLink.STALE) }
                }
            }
        }
    }

    /** Sets the coulomb counter to 100 % (e.g. after a full charge). */
    fun markFull() {
        socFraction = 1.0
        persistSoc(force = true)
        _state.update { it.copy(socPct = 100.0) }
    }

    // ----------------------------------------------------------- serial providers

    private suspend fun runSerial(source: BatterySource, deviceKey: String, baud: Int) {
        _state.value = BatteryState(link = BatteryLink.NO_DEVICE)
        if (!hub.usbHostSupported) return
        if (deviceKey.isBlank()) {
            _state.value = BatteryState(link = BatteryLink.NO_DEVICE, deviceLabel = "Select the monitor's USB device in Settings › Battery")
            return
        }
        while (true) {
            val dev = hub.candidates(deviceKey).firstOrNull()
            if (dev == null) {
                _state.update { it.copy(link = BatteryLink.NO_DEVICE) }
                val c = hub.changes.value
                withTimeoutOrNull(3000) { hub.changes.first { it != c } }
                hub.refresh()
                continue
            }
            if (!dev.hasPermission) {
                _state.update { it.copy(link = BatteryLink.PERMISSION, deviceLabel = dev.label) }
                hub.requestPermission(dev.key)
                hub.refresh()
                delay(1000)
                continue
            }
            var port: UsbSerialPort? = null
            try {
                _state.update { it.copy(link = BatteryLink.CONNECTING, deviceLabel = dev.label) }
                port = hub.open(dev.key, if (source == BatterySource.VE_DIRECT) 19200 else baud)
                AppLog.i("Battery", "Reading ${source.label} from ${dev.label}")
                val ve = VeDirectParser()
                readLines(port) { line ->
                    _rawLog.update { (if (it.size >= 60) it.drop(it.size - 59) else it) + line }
                    val sample = when (source) {
                        BatterySource.VE_DIRECT -> ve.feed(line)
                        BatterySource.JSON_SERIAL -> parseJsonLine(line)
                        BatterySource.NONE -> null
                    }
                    if (sample != null) onSample(sample, dev.label)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Battery", "Monitor disconnected: ${e.message}")
                _state.update { it.copy(link = BatteryLink.CONNECTING) }
                delay(2000)
            } finally {
                hub.release(dev.key, port)
            }
        }
    }

    private fun parseJsonLine(line: String): RawBatterySample? = try {
        val o = JSONObject(line)
        RawBatterySample(
            voltage = if (o.has("v")) o.getDouble("v") else null,
            currentA = if (o.has("i")) o.getDouble("i") else null,
            socPct = if (o.has("soc")) o.getDouble("soc") else null,
            temperatureC = if (o.has("t")) o.getDouble("t") else null,
        )
    } catch (e: Exception) {
        null
    }

    // ----------------------------------------------------------- estimation

    private fun onSample(raw: RawBatterySample, label: String, simulated: Boolean = false) {
        val s = settings.value
        val now = System.currentTimeMillis()
        val v = raw.voltage?.let { it * s.voltageScale + s.voltageOffset }
        val i = raw.currentA?.let { (it + s.currentOffset) * if (s.invertCurrent) -1 else 1 }
        val capacity = s.capacityAh.toDouble()

        val dtH = if (lastSampleAt == 0L) 0.0 else ((now - lastSampleAt).coerceIn(0, 10_000)) / 3_600_000.0
        lastSampleAt = now

        var socSource: String
        var soc: Double? = null
        if (raw.socPct != null) {
            soc = raw.socPct.coerceIn(0.0, 100.0)
            socFraction = soc / 100.0
            socSource = "from monitor"
        } else {
            // Re-anchor to voltage after 10 minutes at rest (|I| < 1 A)
            if (i != null && abs(i) < 1.0) {
                if (restingSince == 0L) restingSince = now
            } else restingSince = 0L
            val rested = restingSince != 0L && now - restingSince > 10 * 60_000L
            if (v != null && (socFraction == null || rested || i == null)) {
                socFraction = restingVoltageSoc(v, s)
            }
            if (i != null && socFraction != null && dtH > 0) {
                val ah = if (i > 0) {
                    val i20 = capacity / 20.0
                    val eff = i * (i / i20).coerceAtLeast(1.0).pow(s.peukert - 1.0) // Peukert correction
                    -eff * dtH
                } else {
                    -i * dtH * if (s.chemistry == Chemistry.LIFEPO4) 0.99 else 0.90 // charge efficiency
                }
                socFraction = (socFraction!! + ah / capacity).coerceIn(0.0, 1.0)
            }
            soc = socFraction?.times(100)
            socSource = when {
                i == null -> "estimated from voltage"
                rested -> "voltage (rested) + current"
                else -> "current integration"
            }
        }

        // Range: remaining usable Ah to a reserve floor, at the recent average draw per mile.
        val g = gps.value
        if (i != null && i > 2 && g.speedAvailable && g.speedMph > 3) {
            avgDrawA = if (avgDrawA == 0.0) i else avgDrawA * 0.98 + i * 0.02
            avgMph = if (avgMph == 0.0) g.speedMph else avgMph * 0.98 + g.speedMph * 0.02
        }
        val reserve = if (s.chemistry == Chemistry.LIFEPO4) 0.10 else 0.20
        val remainingAh = soc?.let { (it / 100.0) * capacity }
        val usableAh = soc?.let { ((it / 100.0) - reserve).coerceAtLeast(0.0) * capacity }
        val range = if (usableAh != null && avgDrawA > 2 && avgMph > 3) usableAh * avgMph / avgDrawA else null

        _state.value = BatteryState(
            link = if (simulated) BatteryLink.SIMULATED else BatteryLink.CONNECTED,
            deviceLabel = label,
            voltage = v,
            currentA = i,
            powerW = if (v != null && i != null) v * i else null,
            socPct = soc,
            socSource = socSource,
            remainingAh = remainingAh,
            rangeMiles = range,
            charging = i?.let { it < -0.5 },
            lowWarning = (soc != null && soc < s.lowSocWarning) || (v != null && v < s.nominalVoltage * 0.94 && (i ?: 0.0) < 20),
            temperatureC = raw.temperatureC,
            lastUpdate = now,
        )
        if (!simulated) persistSoc()
    }

    private fun persistSoc(force: Boolean = false) {
        val f = socFraction ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastPersist < 30_000) return
        lastPersist = now
        scope.launch { store.saveBatterySoc(JSONObject().put("soc", f).put("t", now).toString()) }
    }

    /** Open-circuit voltage → SOC (0..1). Only accurate after the pack has rested. */
    private fun restingVoltageSoc(packV: Double, s: AppSettings): Double {
        val lithium = s.chemistry == Chemistry.LIFEPO4
        val cells = if (lithium) (s.nominalVoltage / 3.2f).roundToInt().coerceAtLeast(1) else (s.nominalVoltage / 2f).roundToInt().coerceAtLeast(1)
        val cellV = packV / cells
        val table: List<Pair<Double, Double>> = when (s.chemistry) {
            Chemistry.FLOODED -> LEAD_FLOODED
            Chemistry.AGM -> LEAD_FLOODED.map { (v, soc) -> (v + 0.015) to soc }
            Chemistry.LIFEPO4 -> LIFEPO4
        }
        if (cellV <= table.first().first) return table.first().second
        if (cellV >= table.last().first) return table.last().second
        for (k in 1 until table.size) {
            val (v1, s1) = table[k - 1]
            val (v2, s2) = table[k]
            if (cellV <= v2) return s1 + (s2 - s1) * (cellV - v1) / (v2 - v1)
        }
        return table.last().second
    }

    // ----------------------------------------------------------- demo

    private suspend fun runDemo() {
        socFraction = 0.82
        lastSampleAt = 0L
        var t = 0.0
        while (true) {
            delay(1000)
            t += 1
            val draw = (gps.value.speedMph * 3.2 + 6 + 4 * sin(t / 7)).coerceAtLeast(0.0)
            val volts = 50.6 - draw * 0.018 - (1 - (socFraction ?: 0.8)) * 2.0
            onSample(RawBatterySample(volts, draw), "Simulated battery", simulated = true)
        }
    }

    companion object {
        // Per-cell resting voltage → SOC fraction
        private val LEAD_FLOODED = listOf(
            1.950 to 0.0, 1.970 to 0.10, 1.987 to 0.20, 2.003 to 0.30, 2.020 to 0.40, 2.037 to 0.50,
            2.053 to 0.60, 2.070 to 0.70, 2.087 to 0.80, 2.103 to 0.90, 2.120 to 1.0,
        )
        private val LIFEPO4 = listOf(
            2.80 to 0.0, 3.10 to 0.10, 3.20 to 0.20, 3.22 to 0.30, 3.25 to 0.40, 3.26 to 0.50,
            3.28 to 0.60, 3.30 to 0.70, 3.32 to 0.80, 3.33 to 0.90, 3.40 to 1.0,
        )
    }
}

/**
 * Victron VE.Direct text protocol: blocks of "LABEL<TAB>VALUE" lines ending in a Checksum line.
 * V = mV, I = mA (negative = discharge), SOC = per-mille, TTG = minutes, T = °C.
 */
class VeDirectParser {
    private val block = HashMap<String, String>()

    fun feed(line: String): RawBatterySample? {
        val tab = line.indexOf('\t')
        if (tab <= 0) return null
        val key = line.substring(0, tab).trim()
        val value = line.substring(tab + 1).trim()
        if (key.equals("Checksum", ignoreCase = true)) {
            val v = block["V"]?.toDoubleOrNull()?.div(1000.0)
            val i = block["I"]?.toDoubleOrNull()?.div(1000.0)?.let { -it } // to "positive = draw"
            val soc = block["SOC"]?.toDoubleOrNull()?.div(10.0)
            val t = block["T"]?.toDoubleOrNull()
            val ttg = block["TTG"]?.toIntOrNull()?.takeIf { it >= 0 }
            block.clear()
            return if (v != null || i != null) RawBatterySample(v, i, soc, t, ttg) else null
        }
        block[key] = value
        return null
    }
}
