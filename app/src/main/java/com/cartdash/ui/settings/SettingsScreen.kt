package com.cartdash.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cartdash.AppContainer
import com.cartdash.BuildConfig
import com.cartdash.core.AppLog
import com.cartdash.core.LogLevel
import com.cartdash.settings.AppSettings
import com.cartdash.settings.BatterySource
import com.cartdash.settings.Chemistry
import com.cartdash.settings.SpeedUnit
import com.cartdash.settings.ThemeMode
import com.cartdash.settings.WhiteMode
import com.cartdash.settings.ZoneConfig
import com.cartdash.ui.components.DashCard
import com.cartdash.ui.components.LabeledSlider
import com.cartdash.ui.components.SectionLabel
import com.cartdash.ui.components.SelectorDropdown
import com.cartdash.ui.theme.Dash
import com.cartdash.wled.ConnectionStatus
import com.cartdash.wled.WledRepository
import kotlinx.coroutines.launch

private enum class SettingsTab(val label: String, val icon: ImageVector) {
    NETWORK("Network", Icons.Filled.Cable),
    LIGHTING("Lighting", Icons.Filled.Lightbulb),
    GPS("GPS", Icons.Filled.GpsFixed),
    BATTERY("Battery", Icons.Filled.BatteryStd),
    DISPLAY("Display", Icons.Filled.DisplaySettings),
    DIAGNOSTICS("Diagnostics", Icons.Filled.BugReport),
}

@Composable
fun SettingsScreen(container: AppContainer, onClose: () -> Unit) {
    val c = Dash.colors
    val settings by container.store.settings.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(SettingsTab.NETWORK) }
    val scope = rememberCoroutineScope()
    val update: ((AppSettings) -> AppSettings) -> Unit = { f -> scope.launch { container.store.updateSettings(f) } }

    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // Side navigation
        Column(Modifier.width(230.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.size(52.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = c.text, modifier = Modifier.size(30.dp))
                }
                Text("Settings", color = c.text, style = MaterialTheme.typography.headlineMedium)
            }
            Spacer(Modifier.height(8.dp))
            SettingsTab.entries.forEach { t ->
                val sel = t == tab
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if (sel) c.accent.copy(alpha = 0.18f) else c.surface)
                        .clickable { tab = t }.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(t.icon, null, tint = if (sel) c.accent else c.textDim)
                    Spacer(Modifier.width(12.dp))
                    Text(t.label, color = if (sel) c.text else c.textDim, style = MaterialTheme.typography.titleMedium)
                }
            }
            Spacer(Modifier.weight(1f))
            DashCard(Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Demo mode", color = c.text, style = MaterialTheme.typography.titleMedium)
                        Text("Simulated data", color = c.textDim, style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(settings.demoMode, { v -> update { it.copy(demoMode = v) } })
                }
            }
        }
        // Content
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (tab) {
                SettingsTab.NETWORK -> NetworkTab(container, settings, update)
                SettingsTab.LIGHTING -> LightingTab(container, settings, update)
                SettingsTab.GPS -> GpsTab(container, settings, update)
                SettingsTab.BATTERY -> BatteryTab(container, settings, update)
                SettingsTab.DISPLAY -> DisplayTab(settings, update)
                SettingsTab.DIAGNOSTICS -> DiagnosticsTab(container)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private typealias Updater = ((AppSettings) -> AppSettings) -> Unit

// ------------------------------------------------------------------ network

@Composable
private fun NetworkTab(container: AppContainer, s: AppSettings, update: Updater) {
    val c = Dash.colors
    val snap by container.wled.snapshot.collectAsStateWithLifecycle()
    val eth by container.net.ethernet.collectAsStateWithLifecycle()
    val backend by container.wled.backendDescription.collectAsStateWithLifecycle()
    var ipError by remember { mutableStateOf<String?>(null) }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("WLED controller")
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CommitField("WLED IP address", s.wledIp, { v ->
                val ip = v.trim()
                if (WledRepository.isValidHost(ip)) { ipError = null; update { it.copy(wledIp = ip) } } else ipError = "Not a valid IP address"
            }, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Button(onClick = { container.wled.reconnect() }) { Text("Test connection") }
        }
        ipError?.let { Text(it, color = c.bad) }
        Spacer(Modifier.height(10.dp))
        val (statusText, statusColor) = when (val st = snap.status) {
            is ConnectionStatus.Connected -> "Connected (${st.link.name.lowercase().replace('_', ' ')})" to c.good
            is ConnectionStatus.Connecting -> "Connecting… attempt ${st.attempt}" to c.warn
            is ConnectionStatus.Failed -> "Failed: ${st.reason}" + (if (st.retryInSec > 0) " — retrying in ${st.retryInSec}s" else "") to c.bad
            ConnectionStatus.Idle -> "Idle" to c.textDim
        }
        KeyValue("Status", "")
        Text(statusText, color = statusColor, style = MaterialTheme.typography.titleMedium)
        KeyValue("Endpoint", backend.ifBlank { "—" })
        snap.info?.let { KeyValue("Controller", "${it.name} · WLED ${it.version} · ${it.ledCount} LEDs${if (it.rgbw) " · RGBW" else ""}") }
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Tablet Ethernet")
        Spacer(Modifier.height(8.dp))
        KeyValue("Ethernet link", if (eth.network != null) "Up" else "Not detected")
        KeyValue("Interface", eth.interfaceName ?: "—")
        KeyValue("Tablet IP", eth.addresses.joinToString().ifBlank { "—" })
        Text("For a direct cable set the tablet's Ethernet to a static IP on the same subnet as WLED, e.g. 192.168.10.3 / 255.255.255.0.",
            color = c.textDim, style = MaterialTheme.typography.bodyMedium)
        SwitchRow("Send WLED traffic over Ethernet", "Keeps the lights reachable while Wi-Fi or mobile data is connected", s.bindToEthernet) { v -> update { it.copy(bindToEthernet = v) } }
        SwitchRow("Use WebSocket", "Instant updates; falls back to HTTP polling automatically", s.useWebSocket) { v -> update { it.copy(useWebSocket = v) } }
        LabeledSlider("Reconnect interval", s.reconnectSeconds, { v -> update { it.copy(reconnectSeconds = v) } }, range = 1..30, format = { "$it s" })
        LabeledSlider("Polling interval (fallback)", s.pollMillis / 100, { v -> update { it.copy(pollMillis = v * 100) } }, range = 5..50, format = { "${it * 100} ms" })
    }
}

// ------------------------------------------------------------------ lighting

@Composable
private fun LightingTab(container: AppContainer, s: AppSettings, update: Updater) {
    val c = Dash.colors
    val snap by container.wled.snapshot.collectAsStateWithLifecycle()
    val custom by container.scenes.customScenes.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmWrite by remember { mutableStateOf(false) }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Zones → WLED segments")
        Text("Each zone controls one WLED segment. GPIO and LED count are reference values; WLED's own LED hardware settings are never changed by this app.",
            color = c.textDim, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        s.zones.forEach { z ->
            ZoneEditor(z, snap.state?.segment(z.segmentId)?.let { "LEDs ${it.start}–${it.stop - 1}" } ?: "segment not on WLED") { nz ->
                update { st -> st.copy(zones = st.zones.map { if (it.id == nz.id) nz else it }) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = {
                scope.launch {
                    val imported = container.lighting.importZonesFromWled()
                    if (imported != null) update { it.copy(zones = imported) }
                }
            }, enabled = snap.connected) { Text("Import from WLED") }
            OutlinedButton(onClick = { confirmWrite = true }, enabled = snap.connected) { Text("Write segment layout to WLED…") }
        }
        Spacer(Modifier.height(8.dp))
        Text("Segments currently on WLED:", color = c.textDim, style = MaterialTheme.typography.bodyMedium)
        snap.state?.segments?.forEach { seg ->
            KeyValue("Segment ${seg.id}${seg.name?.let { " \"$it\"" } ?: ""}", "LEDs ${seg.start}–${seg.stop - 1} (${seg.length})")
        } ?: Text("—", color = c.textDim)
        snap.hardware?.let { hw ->
            Spacer(Modifier.height(6.dp))
            Text("Outputs reported by WLED:", color = c.textDim, style = MaterialTheme.typography.bodyMedium)
            hw.buses.forEach { b -> KeyValue("Output ${b.index + 1}", "GPIO ${b.pins.joinToString("/")} · ${b.length} LEDs from ${b.start} · type ${b.type}") }
        }
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Defaults")
        LabeledSlider("Default brightness", s.defaultBrightness, { v -> update { it.copy(defaultBrightness = v) } }, range = 1..255)
        SwitchRow("Apply a scene at startup", "Runs once each time the dashboard connects after power-on, together with the default brightness", s.applyStartupScene) { v ->
            update { it.copy(applyStartupScene = v) }
        }
        if (s.applyStartupScene) {
            val all = container.scenes.allScenes()
            SelectorDropdown("Startup scene", all.mapIndexed { i, sc -> i to sc.name }, all.indexOfFirst { it.id == s.startupSceneId }.takeIf { it >= 0 },
                { i -> update { it.copy(startupSceneId = all[i].id) } }, Modifier.fillMaxWidth())
        }
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Roof white-light override")
        LabeledSlider("White brightness", s.roofWhiteBrightness, { v -> update { it.copy(roofWhiteBrightness = v) } }, range = 1..255)
        SelectorDropdown("How white is produced", WhiteMode.entries.map { it.ordinal to it.label }, s.whiteMode.ordinal,
            { i -> update { it.copy(whiteMode = WhiteMode.entries[i]) } }, Modifier.fillMaxWidth())
        val detected = container.lighting.detectAutoWhite()
        val names = mapOf(0 to "None", 1 to "Brighter", 2 to "Accurate", 3 to "Dual", 4 to "Max")
        Text("WLED auto-white mode on the roof output: ${detected?.let { names[it] ?: "#$it" } ?: "unknown (not connected)"}. " +
            "Override will send RGBW ${container.lighting.whiteColor().let { "${it.r},${it.g},${it.b},${it.w}" }}.",
            color = c.textDim, style = MaterialTheme.typography.bodyMedium)
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Custom scenes")
        if (custom.isEmpty()) Text("None yet. Create one with \"New scene\" on the dashboard.", color = c.textDim)
        custom.forEach { sc ->
            SettingRow(sc.name, "${sc.effectNames.firstOrNull()} · ${sc.paletteNames.firstOrNull()}") {
                TextButton(onClick = { scope.launch { container.scenes.delete(sc.id) } }) { Text("Delete", color = c.bad) }
            }
        }
    }

    if (confirmWrite) {
        AlertDialog(
            onDismissRequest = { confirmWrite = false },
            title = { Text("Write segment layout?") },
            text = {
                Text("Segments " + s.zones.joinToString { "${it.segmentId}" } + " will be resized to the LED counts above, laid out in zone order " +
                    "(Front left → Roof), and renamed to the zone names. Only segments are changed; WLED's LED outputs and GPIO settings are not touched.")
            },
            confirmButton = { TextButton(onClick = { confirmWrite = false; scope.launch { container.lighting.writeSegmentLayout() } }) { Text("Write") } },
            dismissButton = { TextButton(onClick = { confirmWrite = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ZoneEditor(z: ZoneConfig, live: String, onChange: (ZoneConfig) -> Unit) {
    val c = Dash.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        CommitField("${z.id.shortName} name", z.name, { onChange(z.copy(name = it.trim().ifBlank { z.id.defaultName })) }, Modifier.weight(2.2f))
        CommitField("Segment", z.segmentId.toString(), { v -> v.toIntOrNull()?.takeIf { it in 0..31 }?.let { onChange(z.copy(segmentId = it)) } }, Modifier.weight(1f), numeric = true)
        CommitField("LEDs (ICs)", z.ledCount.toString(), { v -> v.toIntOrNull()?.takeIf { it in 1..2000 }?.let { onChange(z.copy(ledCount = it)) } }, Modifier.weight(1f), numeric = true)
        CommitField("GPIO", if (z.gpio < 0) "" else z.gpio.toString(), { v -> onChange(z.copy(gpio = v.toIntOrNull() ?: -1)) }, Modifier.weight(0.9f), numeric = true)
        Text(live, color = c.textDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.4f))
    }
}

// ------------------------------------------------------------------ GPS

@Composable
private fun GpsTab(container: AppContainer, s: AppSettings, update: Updater) {
    val c = Dash.colors
    val gps by container.gps.state.collectAsStateWithLifecycle()
    val devices by container.usb.devices.collectAsStateWithLifecycle()

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Receiver")
        if (!container.usb.usbHostSupported) Text("This device reports no USB host support. A USB GPS cannot be used.", color = c.bad)
        val opts = listOf(0 to "Auto-detect (first device sending NMEA)") + devices.mapIndexed { i, d -> (i + 1) to "${d.label} (${d.vidPid}, ${d.driverName})" }
        val selected = if (s.gpsDeviceKey.isBlank()) 0 else devices.indexOfFirst { it.key == s.gpsDeviceKey }.let { if (it >= 0) it + 1 else -1 }
        SelectorDropdown("USB device", opts, selected.takeIf { it >= 0 }, { i ->
            update { it.copy(gpsDeviceKey = if (i == 0) "" else devices[i - 1].key) }
        }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        val bauds = listOf(0, 4800, 9600, 19200, 38400, 57600, 115200)
        SelectorDropdown("Baud rate", bauds.map { it to if (it == 0) "Auto-detect" else "$it" }, s.gpsBaud, { v -> update { it.copy(gpsBaud = v) } }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SpeedUnit.entries.forEach { u -> FilterChip(s.speedUnit == u, { update { it.copy(speedUnit = u) } }, label = { Text(u.label) }) }
        }
        LabeledSlider("Speed smoothing", (s.speedSmoothing * 100).toInt(), { v -> update { it.copy(speedSmoothing = v / 100f) } }, range = 0..90,
            format = { if (it == 0) "Off" else "$it%" })
        LabeledSlider("Stationary threshold", (s.stationaryThresholdMph * 10).toInt(), { v -> update { it.copy(stationaryThresholdMph = v / 10f) } },
            range = 0..30, format = { "%.1f mph".format(it / 10f) })
        OutlinedButton(onClick = { container.gps.resetTrip() }) { Text("Reset trip") }
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Live GPS diagnostics")
        KeyValue("Link", gps.link.label + (gps.error?.let { " — $it" } ?: ""))
        KeyValue("Device", gps.deviceLabel.ifBlank { "—" })
        KeyValue("Baud", if (gps.baud > 0) "${gps.baud}" else "—")
        KeyValue("Fix", if (gps.hasFix && !gps.stale) "Yes" else if (gps.stale) "No (data stale)" else "No")
        KeyValue("Satellites used / in view", "${gps.satellitesUsed} / ${gps.satellitesInView}")
        KeyValue("HDOP", gps.hdop?.let { "%.1f".format(it) } ?: "—")
        KeyValue("Raw speed", "%.2f mph".format(gps.rawSpeedMph))
        KeyValue("Position", if (gps.lat != null && gps.lon != null) "%.6f, %.6f".format(gps.lat, gps.lon) else "—")
        KeyValue("Sentences parsed", "${gps.sentenceCount}")
        Text("Detected USB serial devices:", color = c.textDim, style = MaterialTheme.typography.bodyMedium)
        if (devices.isEmpty()) Text("None", color = c.textDim)
        devices.forEach { d -> KeyValue(d.label, "${d.vidPid} · ${d.driverName} · ${if (d.hasPermission) "permitted" else "no permission"}") }
        OutlinedButton(onClick = { container.usb.refresh() }) { Text("Rescan USB") }
    }
}

// ------------------------------------------------------------------ battery

@Composable
private fun BatteryTab(container: AppContainer, s: AppSettings, update: Updater) {
    val c = Dash.colors
    val b by container.battery.state.collectAsStateWithLifecycle()
    val raw by container.battery.rawLog.collectAsStateWithLifecycle()
    val devices by container.usb.devices.collectAsStateWithLifecycle()

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Monitor hardware")
        SelectorDropdown("Monitor type", BatterySource.entries.map { it.ordinal to it.label }, s.batterySource.ordinal,
            { i -> update { it.copy(batterySource = BatterySource.entries[i]) } }, Modifier.fillMaxWidth())
        if (s.batterySource != BatterySource.NONE) {
            Spacer(Modifier.height(8.dp))
            val sel = devices.indexOfFirst { it.key == s.batteryDeviceKey }
            SelectorDropdown("USB device", devices.mapIndexed { i, d -> i to "${d.label} (${d.vidPid})" }, sel.takeIf { it >= 0 },
                { i -> update { it.copy(batteryDeviceKey = devices[i].key) } }, Modifier.fillMaxWidth())
            if (s.batterySource == BatterySource.JSON_SERIAL) {
                Spacer(Modifier.height(8.dp))
                val bauds = listOf(9600, 19200, 38400, 57600, 115200)
                SelectorDropdown("Baud rate", bauds.map { it to "$it" }, s.batteryBaud, { v -> update { it.copy(batteryBaud = v) } }, Modifier.fillMaxWidth())
                Text("Expected format, one JSON object per line: {\"v\":50.92,\"i\":31.4,\"t\":24.0}  (i positive = discharging; optional \"soc\")",
                    color = c.textDim, style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("VE.Direct runs at 19200 baud via the Victron VE.Direct-to-USB cable.", color = c.textDim, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Battery pack")
        SelectorDropdown("Chemistry", Chemistry.entries.map { it.ordinal to it.label }, s.chemistry.ordinal,
            { i -> update { it.copy(chemistry = Chemistry.entries[i]) } }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CommitField("Nominal voltage (V)", "%.1f".format(s.nominalVoltage), { v -> v.toFloatOrNull()?.takeIf { it in 6f..120f }?.let { f -> update { it.copy(nominalVoltage = f) } } },
                Modifier.weight(1f), decimal = true)
            CommitField("Capacity (Ah, 20 h rate)", "%.0f".format(s.capacityAh), { v -> v.toFloatOrNull()?.takeIf { it in 1f..2000f }?.let { f -> update { it.copy(capacityAh = f) } } },
                Modifier.weight(1f), decimal = true)
        }
        Text("Trojan T-875: 8 V, 170 Ah — six in series = 48 V, 170 Ah.", color = c.textDim, style = MaterialTheme.typography.bodyMedium)
        LabeledSlider("Peukert exponent", (s.peukert * 100).toInt(), { v -> update { it.copy(peukert = v / 100f) } }, range = 100..160, format = { "%.2f".format(it / 100f) })
        LabeledSlider("Low-battery warning", s.lowSocWarning, { v -> update { it.copy(lowSocWarning = v) } }, range = 5..90, format = { "$it%" })
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Calibration")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CommitField("Voltage scale", "%.4f".format(s.voltageScale), { v -> v.toFloatOrNull()?.let { f -> update { it.copy(voltageScale = f) } } }, Modifier.weight(1f), decimal = true)
            CommitField("Voltage offset (V)", "%.3f".format(s.voltageOffset), { v -> v.toFloatOrNull()?.let { f -> update { it.copy(voltageOffset = f) } } }, Modifier.weight(1f), decimal = true)
            CommitField("Current offset (A)", "%.2f".format(s.currentOffset), { v -> v.toFloatOrNull()?.let { f -> update { it.copy(currentOffset = f) } } }, Modifier.weight(1f), decimal = true)
        }
        SwitchRow("Invert current direction", "Use if charging shows as a draw", s.invertCurrent) { v -> update { it.copy(invertCurrent = v) } }
        OutlinedButton(onClick = { container.battery.markFull() }, enabled = b.hasData) { Text("Set charge to 100% (just finished charging)") }
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Live readings")
        KeyValue("Status", b.link.label)
        KeyValue("Voltage", b.voltage?.let { "%.2f V".format(it) } ?: "—")
        KeyValue("Current", b.currentA?.let { "%.2f A".format(it) } ?: "—")
        KeyValue("Power", b.powerW?.let { "%.0f W".format(it) } ?: "—")
        KeyValue("State of charge", b.socPct?.let { "%.1f%% (${b.socSource})".format(it) } ?: "—")
        KeyValue("Remaining", b.remainingAh?.let { "%.0f Ah".format(it) } ?: "—")
        KeyValue("Range", b.rangeMiles?.let { "%.1f mi".format(it) } ?: "—")
        Spacer(Modifier.height(6.dp))
        Text("Raw data from monitor:", color = c.textDim, style = MaterialTheme.typography.bodyMedium)
        MonoBox(raw.takeLast(30).joinToString("\n"), maxHeight = 220)
    }
}

// ------------------------------------------------------------------ display

@Composable
private fun DisplayTab(s: AppSettings, update: Updater) {
    val c = Dash.colors
    val context = LocalContext.current
    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Screen")
        SwitchRow("Use system brightness", null, s.screenBrightness < 0f) { v -> update { it.copy(screenBrightness = if (v) -1f else 0.8f) } }
        if (s.screenBrightness >= 0f) {
            LabeledSlider("Screen brightness", (s.screenBrightness * 100).toInt(), { v -> update { it.copy(screenBrightness = v / 100f) } }, range = 2..100, format = { "$it%" })
        }
        Text("Theme", color = c.text, style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { m -> FilterChip(s.themeMode == m, { update { it.copy(themeMode = m) } }, label = { Text(m.label) }) }
        }
        SwitchRow("Keep screen on", "Screen stays on while the dashboard is open (the cart's ignition switches it off)", s.keepScreenOn) { v -> update { it.copy(keepScreenOn = v) } }
        SwitchRow("Animations", "Animated scene previews and transitions", s.animations) { v -> update { it.copy(animations = v) } }
    }
    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Apple CarPlay")
        var picking by remember { mutableStateOf(false) }
        val installed = com.cartdash.core.AppLauncher.isInstalled(context, s.carPlayPackage)
        Text("CarPlay on this screen uses a USB CarPlay dongle made for Android head units (for example Carlinkit CPC200-CCPA) " +
            "and its companion app (AutoKit). Plug the dongle into the screen, install its app, then choose it here. " +
            "The CarPlay button on the dashboard opens it; press Home to come back.",
            color = c.textDim, style = MaterialTheme.typography.bodyMedium)
        SettingRow(
            "CarPlay app",
            when {
                s.carPlayPackage.isBlank() -> "Not chosen"
                installed -> "${s.carPlayLabel.ifBlank { s.carPlayPackage }} (${s.carPlayPackage})"
                else -> "${s.carPlayLabel.ifBlank { s.carPlayPackage }} — not installed"
            },
        ) {
            OutlinedButton(onClick = { picking = true }) { Text("Choose…") }
        }
        SwitchRow("Show CarPlay button on dashboard", null, s.showCarPlayButton) { v -> update { it.copy(showCarPlayButton = v) } }
        if (picking) {
            com.cartdash.ui.dashboard.CarPlayPickerDialog(s.carPlayPackage, onDismiss = { picking = false }, onPick = { app ->
                picking = false
                update { it.copy(carPlayPackage = app.packageName, carPlayLabel = app.label) }
            })
        }
    }
    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Startup & kiosk")
        SwitchRow("Launch on boot", "Start the dashboard when the screen powers up", s.autoStart) { v -> update { it.copy(autoStart = v) } }
        SwitchRow("Kiosk mode", "Hide Android's status and navigation bars; Back stays on the dashboard", s.kioskMode) { v -> update { it.copy(kioskMode = v) } }
        Text("Most reliable auto-start: make CartDash the default Home app. Android will then open it after every boot and when Home is pressed.",
            color = c.textDim, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = {
                val i = Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(i) }.onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }) { Text("Choose Home app…") }
            OutlinedButton(onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text("Open Android settings") }
        }
        Spacer(Modifier.height(10.dp))
        var owner by remember { mutableStateOf(com.cartdash.AdminReceiver.isDeviceOwner(context)) }
        var confirmRelease by remember { mutableStateOf(false) }
        SettingRow(
            "Full kiosk lock (device owner)",
            if (owner) "Active — Home, Recents and the status bar are locked while kiosk mode is on"
            else "Not provisioned. Optional; set up with one adb command (see README).",
        ) {
            if (owner) OutlinedButton(onClick = { confirmRelease = true }) { Text("Release") }
        }
        if (confirmRelease) {
            AlertDialog(
                onDismissRequest = { confirmRelease = false },
                title = { Text("Release device owner?") },
                text = { Text("CartDash will stop being device owner. Kiosk lock can then only be restored with adb. Needed before uninstalling.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmRelease = false
                        runCatching { (context as? android.app.Activity)?.stopLockTask() }
                        com.cartdash.AdminReceiver.releaseDeviceOwner(context)
                        owner = com.cartdash.AdminReceiver.isDeviceOwner(context)
                    }) { Text("Release") }
                },
                dismissButton = { TextButton(onClick = { confirmRelease = false }) { Text("Cancel") } },
            )
        }
    }
}

// ------------------------------------------------------------------ diagnostics

@Composable
private fun DiagnosticsTab(container: AppContainer) {
    val c = Dash.colors
    val scope = rememberCoroutineScope()
    val snap by container.wled.snapshot.collectAsStateWithLifecycle()
    val lastRaw by container.wled.lastRaw.collectAsStateWithLifecycle()
    val nmea by container.gps.nmeaLog.collectAsStateWithLifecycle()
    val gps by container.gps.state.collectAsStateWithLifecycle()
    val bat by container.battery.state.collectAsStateWithLifecycle()
    val eth by container.net.ethernet.collectAsStateWithLifecycle()
    val devices by container.usb.devices.collectAsStateWithLifecycle()
    val log by AppLog.entries.collectAsStateWithLifecycle()
    var endpoint by remember { mutableStateOf("/json/state") }
    var response by remember { mutableStateOf("") }
    var nmeaPaused by remember { mutableStateOf(false) }
    var nmeaFrozen by remember { mutableStateOf<List<String>>(emptyList()) }
    var logFilter by remember { mutableIntStateOf(0) }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Device status")
        KeyValue("Lights (WLED)", when (val st = snap.status) {
            is ConnectionStatus.Connected -> "Connected · ${st.link.name.lowercase()}"
            is ConnectionStatus.Connecting -> "Connecting"
            is ConnectionStatus.Failed -> "Offline · ${st.reason}"
            ConnectionStatus.Idle -> "Idle"
        })
        KeyValue("GPS", gps.link.label)
        KeyValue("Battery monitor", bat.link.label)
        KeyValue("Ethernet", if (eth.network != null) "Up ${eth.addresses.joinToString()}" else "Not detected")
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("WLED API viewer")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("/json/state", "/json/info", "/json/eff", "/json/pal", "/presets.json", "/json/cfg").forEach { e ->
                FilterChip(endpoint == e, { endpoint = e }, label = { Text(e) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { scope.launch { response = "Loading…"; response = container.wled.fetchRaw(endpoint) } }) { Text("GET $endpoint") }
            OutlinedButton(onClick = { response = runCatching { org.json.JSONObject(lastRaw).toString(2) }.getOrDefault(lastRaw) }) { Text("Show last pushed message") }
        }
        Spacer(Modifier.height(8.dp))
        MonoBox(response)
    }

    DashCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("GPS NMEA data", Modifier.weight(1f))
            TextButton(onClick = { nmeaPaused = !nmeaPaused; nmeaFrozen = nmea }) { Text(if (nmeaPaused) "Resume" else "Pause") }
        }
        MonoBox((if (nmeaPaused) nmeaFrozen else nmea).takeLast(40).joinToString("\n"), maxHeight = 260)
    }

    DashCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Event log", Modifier.weight(1f))
            listOf("All", "Warnings+", "Errors").forEachIndexed { i, l -> FilterChip(logFilter == i, { logFilter = i }, label = { Text(l) }); Spacer(Modifier.width(6.dp)) }
            TextButton(onClick = { AppLog.clear() }) { Text("Clear") }
        }
        val filtered = log.filter {
            when (logFilter) { 1 -> it.level != LogLevel.INFO; 2 -> it.level == LogLevel.ERROR; else -> true }
        }
        MonoBox(filtered.takeLast(150).reversed().joinToString("\n") { it.format() }, maxHeight = 300)
    }

    DashCard(Modifier.fillMaxWidth()) {
        SectionLabel("Hardware compatibility")
        KeyValue("App version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        KeyValue("Device", "${Build.MANUFACTURER} ${Build.MODEL} (${Build.HARDWARE})")
        KeyValue("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        KeyValue("CPU ABIs", Build.SUPPORTED_ABIS.joinToString())
        KeyValue("USB host", if (container.usb.usbHostSupported) "Supported" else "NOT supported")
        KeyValue("USB serial devices", if (devices.isEmpty()) "None" else devices.joinToString { "${it.vidPid} ${it.driverName}" })
        KeyValue("Ethernet interface", eth.interfaceName ?: "Not detected")
        snap.info?.let { KeyValue("WLED", "${it.version} · ${it.arch} · ${it.ledCount} LEDs · ${it.fps} fps · ~${it.powerMa} mA") }
    }
}
