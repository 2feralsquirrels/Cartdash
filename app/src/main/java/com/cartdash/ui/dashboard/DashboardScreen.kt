package com.cartdash.ui.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cartdash.AppContainer
import com.cartdash.battery.BatteryLink
import com.cartdash.battery.BatteryState
import com.cartdash.gps.GpsLink
import com.cartdash.gps.GpsState
import com.cartdash.settings.AppSettings
import com.cartdash.settings.SpeedUnit
import com.cartdash.settings.ZoneGroup
import com.cartdash.settings.ZoneId
import com.cartdash.ui.components.DashCard
import com.cartdash.ui.components.DashSlider
import com.cartdash.ui.components.PowerButton
import com.cartdash.ui.components.SectionLabel
import com.cartdash.ui.components.SelectorDropdown
import com.cartdash.ui.components.StatusPill
import com.cartdash.ui.theme.Dash
import com.cartdash.wled.ConnectionStatus
import com.cartdash.wled.LinkType
import com.cartdash.wled.WledSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(container: AppContainer, onOpenSettings: () -> Unit) {
    val settings by container.store.settings.collectAsStateWithLifecycle()
    val snap by container.wled.snapshot.collectAsStateWithLifecycle()
    val gps by container.gps.state.collectAsStateWithLifecycle()
    val battery by container.battery.state.collectAsStateWithLifecycle()
    val roofOverride by container.lighting.roofOverrideActive.collectAsStateWithLifecycle()
    var fineTuneZones by remember { mutableStateOf<List<ZoneId>?>(null) }
    val scope = rememberCoroutineScope()

    BoxWithConstraints(Modifier.fillMaxSize().padding(16.dp)) {
        val compact = maxWidth < 1000.dp
        Column(Modifier.fillMaxSize()) {
            TopBar(settings, snap, gps, onOpenSettings, onReconnect = { container.wled.reconnect() }, onCarPlayChosen = { app ->
                scope.launch { container.store.updateSettings { it.copy(carPlayPackage = app.packageName, carPlayLabel = app.label) } }
            })
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                // Left: instruments
                Column(
                    Modifier.weight(if (compact) 0.38f else 0.33f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SpeedCard(gps, settings, Modifier.fillMaxWidth().weight(1f), onResetTrip = { container.gps.resetTrip() })
                    BatteryCard(battery, settings, Modifier.fillMaxWidth())
                }
                // Right: lighting
                Column(
                    Modifier.weight(if (compact) 0.62f else 0.67f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    MasterCard(container, snap, roofOverride, settings)
                    GroupsRow(container, snap, settings, compact, onFineTune = { fineTuneZones = it })
                    ScenesSection(container, snap, settings, onFineTune = { fineTuneZones = it })
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }

    fineTuneZones?.let { zones ->
        FineTuneDialog(container, zones, onDismiss = { fineTuneZones = null })
    }
}

// ------------------------------------------------------------------ top bar

@Composable
private fun TopBar(
    settings: AppSettings, snap: WledSnapshot, gps: GpsState, onOpenSettings: () -> Unit, onReconnect: () -> Unit,
    onCarPlayChosen: (com.cartdash.core.LaunchableApp) -> Unit,
) {
    val c = Dash.colors
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { now = Date(); delay(10_000) } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(SimpleDateFormat("h:mm", Locale.US).format(now), color = c.text, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        Text(SimpleDateFormat("a  ·  EEE MMM d", Locale.US).format(now), color = c.textDim, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(16.dp))
        if (settings.demoMode) {
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(c.warn).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text("DEMO MODE — SIMULATED DATA", color = Color.Black, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.weight(1f))
        val (wledText, wledColor, pulse) = when (val st = snap.status) {
            is ConnectionStatus.Connected -> Triple(
                when (st.link) { LinkType.WEBSOCKET -> "Lights · Live"; LinkType.HTTP_POLLING -> "Lights · Polling"; LinkType.SIMULATED -> "Lights · Simulated"; LinkType.NONE -> "Lights" },
                if (st.link == LinkType.SIMULATED) c.warn else c.good, false)
            is ConnectionStatus.Connecting -> Triple("Lights · Connecting", c.warn, true)
            is ConnectionStatus.Failed -> Triple("Lights · Offline", c.bad, true)
            ConnectionStatus.Idle -> Triple("Lights · Idle", c.textDim, false)
        }
        StatusPill(wledText, wledColor, pulse, onClick = onReconnect)
        Spacer(Modifier.width(10.dp))
        val gpsColor = when {
            gps.link == GpsLink.SIMULATED -> c.warn
            gps.speedAvailable -> c.good
            gps.link == GpsLink.CONNECTED -> c.warn
            else -> c.textDim
        }
        val gpsText = when {
            gps.link == GpsLink.CONNECTED && gps.speedAvailable -> "GPS · ${gps.satellitesUsed} sats"
            gps.link == GpsLink.CONNECTED -> "GPS · Searching"
            gps.link == GpsLink.SIMULATED -> "GPS · Simulated"
            else -> "GPS · ${gps.link.label}"
        }
        StatusPill(gpsText, gpsColor, gps.link == GpsLink.CONNECTED && !gps.speedAvailable)
        Spacer(Modifier.width(10.dp))
        if (settings.showCarPlayButton) {
            CarPlayButton(settings.carPlayPackage, settings.carPlayLabel, onCarPlayChosen)
            Spacer(Modifier.width(10.dp))
        }
        IconButton(onClick = onOpenSettings, modifier = Modifier.size(52.dp).clip(CircleShape).background(c.surfaceHigh)) {
            Icon(Icons.Filled.Settings, "Settings", tint = c.text, modifier = Modifier.size(28.dp))
        }
    }
}

// ------------------------------------------------------------------ speedometer

@Composable
private fun SpeedCard(gps: GpsState, settings: AppSettings, modifier: Modifier, onResetTrip: () -> Unit) {
    val c = Dash.colors
    val kmh = settings.speedUnit == SpeedUnit.KMH
    val factor = if (kmh) 1.609344 else 1.0
    val maxScale = if (kmh) 50f else 30f
    val speed = gps.speedMph * factor
    val animated by animateFloatAsState(
        targetValue = if (gps.speedAvailable) speed.toFloat() else 0f,
        animationSpec = tween(if (Dash.animations) 350 else 0), label = "speed",
    )
    var confirmReset by remember { mutableStateOf(false) }

    DashCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Speed")
            Spacer(Modifier.weight(1f))
            if (gps.link == GpsLink.SIMULATED) Text("SIMULATED", color = c.warn, style = MaterialTheme.typography.labelMedium)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val dim = if (maxWidth < maxHeight) maxWidth else maxHeight
            val arcColor = c.accent
            val track = c.outline
            Canvas(Modifier.size(dim)) {
                val stroke = size.minDimension * 0.06f
                val inset = stroke / 2 + 4f
                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                drawArc(track, 150f, 240f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                val sweep = 240f * (animated / maxScale).coerceIn(0f, 1f)
                if (sweep > 0.5f) drawArc(
                    Brush.sweepGradient(listOf(arcColor.copy(alpha = 0.6f), arcColor, arcColor)),
                    150f, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (gps.speedAvailable) "%.0f".format(animated) else "--",
                    color = c.text, fontSize = (dim.value * 0.36f).coerceIn(48f, 150f).sp, fontWeight = FontWeight.Light,
                )
                Text(settings.speedUnit.label, color = c.textDim, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                val sub = when {
                    gps.link == GpsLink.NO_DEVICE -> "Connect a USB GPS receiver"
                    gps.link == GpsLink.NO_USB_HOST -> "This screen has no USB host support"
                    gps.link == GpsLink.PERMISSION -> "Allow USB access on screen"
                    gps.link == GpsLink.NO_NMEA -> "GPS sends no NMEA data — check baud"
                    gps.link == GpsLink.CONNECTING -> "Connecting to GPS…"
                    !gps.hasFix || gps.stale -> "Waiting for satellite fix (${gps.satellitesInView} in view)"
                    else -> "${gps.satellitesUsed} satellites" + (gps.hdop?.let { " · HDOP %.1f".format(it) } ?: "")
                }
                Text(sub, color = c.textDim, style = MaterialTheme.typography.bodyMedium)
            }
        }
        // Trip
        val unitDist = if (kmh) "km" else "mi"
        val dist = gps.trip.distanceM / if (kmh) 1000.0 else 1609.344
        val moving = gps.trip.movingMs / 1000
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TripStat("Trip", "%.2f %s".format(dist, unitDist))
            TripStat("Max", "%.0f".format(gps.trip.maxMph * factor))
            TripStat("Avg", "%.0f".format(gps.trip.avgMph * factor))
            TripStat("Moving", "%d:%02d".format(moving / 3600, (moving / 60) % 60))
            IconButton(onClick = { confirmReset = true }) { Icon(Icons.Filled.Refresh, "Reset trip", tint = c.textDim) }
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset trip?") },
            text = { Text("Trip distance, max speed, average and moving time go back to zero.") },
            confirmButton = { TextButton(onClick = { confirmReset = false; onResetTrip() }) { Text("Reset") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TripStat(label: String, value: String) {
    Column {
        Text(label.uppercase(), color = Dash.colors.textDim, style = MaterialTheme.typography.labelMedium)
        Text(value, color = Dash.colors.text, style = MaterialTheme.typography.titleMedium)
    }
}

// ------------------------------------------------------------------ battery

@Composable
private fun BatteryCard(b: BatteryState, settings: AppSettings, modifier: Modifier) {
    val c = Dash.colors
    DashCard(modifier, highlight = if (b.lowWarning && b.hasData) c.bad else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Battery")
            Spacer(Modifier.weight(1f))
            if (b.link == BatteryLink.SIMULATED) Text("SIMULATED", color = c.warn, style = MaterialTheme.typography.labelMedium)
            if (b.charging == true) Icon(Icons.Filled.BatteryChargingFull, "Charging", tint = c.good)
        }
        Spacer(Modifier.height(6.dp))
        if (!b.hasData) {
            Text(
                when (b.link) {
                    BatteryLink.NOT_INSTALLED -> "Monitor not installed"
                    BatteryLink.STALE -> "No data from monitor"
                    else -> b.link.label
                },
                color = c.textDim, style = MaterialTheme.typography.titleLarge,
            )
            Text(
                if (b.link == BatteryLink.NOT_INSTALLED) "Voltage and charge will appear here once a monitor is added (Settings › Battery)."
                else b.deviceLabel,
                color = c.textDim, style = MaterialTheme.typography.bodyMedium,
            )
            return@DashCard
        }
        val soc = b.socPct
        val socColor = when {
            soc == null -> c.textDim
            b.lowWarning -> c.bad
            soc < 50 -> c.warn
            else -> c.good
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(soc?.let { "%.0f".format(it) } ?: "--", color = c.text, fontSize = 48.sp, fontWeight = FontWeight.Light)
            Text("%", color = c.textDim, fontSize = 22.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(b.voltage?.let { "%.2f V".format(it) } ?: "-- V", color = c.text, style = MaterialTheme.typography.titleLarge)
                Text(
                    listOfNotNull(b.currentA?.let { "%.1f A".format(it) }, b.powerW?.let { "%.0f W".format(it) }).joinToString("  ·  "),
                    color = c.textDim, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        val frac by animateFloatAsState(((soc ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f), label = "soc")
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(c.outline)) {
            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(socColor))
        }
        Spacer(Modifier.height(6.dp))
        val rangeText = b.rangeMiles?.let {
            if (settings.speedUnit == SpeedUnit.KMH) "≈ %.0f km range".format(it * 1.609344) else "≈ %.0f mi range".format(it)
        } ?: "Range: learning while driving"
        Text("$rangeText  ·  SOC ${b.socSource}", color = if (b.lowWarning) c.bad else c.textDim, style = MaterialTheme.typography.bodyMedium)
        if (b.lowWarning) Text("Low battery — recharge soon", color = c.bad, style = MaterialTheme.typography.labelLarge)
    }
}

// ------------------------------------------------------------------ master

@Composable
private fun MasterCard(container: AppContainer, snap: WledSnapshot, roofOverride: Boolean, settings: AppSettings) {
    val c = Dash.colors
    val scope = rememberCoroutineScope()
    val state = snap.state
    val enabled = snap.connected && state != null
    DashCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PowerButton(state?.on == true, { container.lighting.setMasterPower(!(state?.on ?: false)) }, size = 64.dp, enabled = enabled)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("All lighting", color = c.text, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        when {
                            !snap.connected -> (snap.status as? ConnectionStatus.Failed)?.reason ?: "Not connected"
                            state == null -> "Waiting for state"
                            else -> "${state.segments.size} zones · ${snap.info?.name ?: "WLED"}"
                        },
                        color = if (snap.connected) c.textDim else c.bad, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    )
                }
                DashSlider(state?.bri ?: settings.defaultBrightness, { container.lighting.setMasterBrightness(it) }, Modifier.fillMaxWidth(), 1..255, enabled)
            }
            Spacer(Modifier.width(16.dp))
            RoofWhiteButton(roofOverride, enabled) { scope.launch { container.lighting.toggleRoofOverride() } }
        }
    }
}

@Composable
private fun RoofWhiteButton(active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Dash.colors
    val warmWhite = Color(0xFFFFF4E0)
    val bg by animateColorAsState(if (active) warmWhite else c.surfaceHigh, label = "rw")
    Column(
        Modifier
            .shadow(if (active) 24.dp else 0.dp, RoundedCornerShape(20.dp), ambientColor = warmWhite, spotColor = warmWhite)
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .border(1.dp, if (active) warmWhite else c.outline, RoundedCornerShape(20.dp))
            .clickable(enabled = enabled || active) { onClick() }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.LightMode, null, tint = if (active) Color.Black else c.text, modifier = Modifier.size(28.dp))
        Text(if (active) "Roof white ON" else "Roof white", color = if (active) Color.Black else c.text, style = MaterialTheme.typography.labelLarge)
    }
}

// ------------------------------------------------------------------ groups

@Composable
private fun GroupsRow(container: AppContainer, snap: WledSnapshot, settings: AppSettings, compact: Boolean, onFineTune: (List<ZoneId>) -> Unit) {
    var wheelsExpanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ZoneGroup.entries.forEach { g ->
                GroupCard(
                    container, snap, settings, g, Modifier.weight(1f),
                    expanded = g == ZoneGroup.WHEELS && wheelsExpanded,
                    onToggleExpand = if (g == ZoneGroup.WHEELS) ({ wheelsExpanded = !wheelsExpanded }) else null,
                    onFineTune = onFineTune,
                )
            }
        }
        AnimatedVisibility(wheelsExpanded, enter = expandVertically(), exit = shrinkVertically()) {
            DashCard(Modifier.fillMaxWidth()) {
                SectionLabel("Individual wheels")
                Spacer(Modifier.height(10.dp))
                val wheels = listOf(ZoneId.FRONT_LEFT, ZoneId.FRONT_RIGHT, ZoneId.REAR_LEFT, ZoneId.REAR_RIGHT)
                val rows = if (compact) wheels.chunked(2) else listOf(wheels)
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                        row.forEach { z -> WheelTile(container, snap, settings, z, Modifier.weight(1f), onFineTune) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupCard(
    container: AppContainer, snap: WledSnapshot, settings: AppSettings, group: ZoneGroup, modifier: Modifier,
    expanded: Boolean, onToggleExpand: (() -> Unit)?, onFineTune: (List<ZoneId>) -> Unit,
) {
    val c = Dash.colors
    val zones = container.lighting.groupZones(group)
    val segs = zones.mapNotNull { snap.state?.segment(settings.zone(it).segmentId) }
    val enabled = snap.connected && segs.isNotEmpty()
    val on = segs.any { it.on } && snap.state?.on == true
    val first = segs.firstOrNull()
    val roofLocked = group == ZoneGroup.ROOF && container.lighting.roofOverrideActive.collectAsStateWithLifecycle().value
    val accent = first?.primary?.takeIf { it.r + it.g + it.b + it.w > 30 }?.let { Color(it.displayArgb) } ?: c.accent

    DashCard(modifier, highlight = if (on) accent else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(group.label, color = c.text, style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        !snap.connected -> "Offline"
                        segs.isEmpty() -> "Segment not found"
                        roofLocked -> "White override active"
                        else -> snap.effectName(first!!.fx)
                    },
                    color = c.textDim, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                )
            }
            PowerButton(on, { container.lighting.setPower(zones, !on) }, size = 46.dp, accent = accent, enabled = enabled && !roofLocked)
        }
        Spacer(Modifier.height(6.dp))
        DashSlider(first?.bri ?: 0, { container.lighting.setBrightness(zones, it) }, Modifier.fillMaxWidth(), 0..255, enabled && !roofLocked, accent)
        SelectorDropdown(
            "Effect", snap.selectableEffects, first?.fx, { container.lighting.setEffect(zones, it) },
            Modifier.fillMaxWidth(), enabled = enabled && !roofLocked,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled && !roofLocked) { onFineTune(zones) }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Tune, null, tint = c.accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("Adjust", color = c.accent, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.weight(1f))
            if (onToggleExpand != null) {
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).clickable { onToggleExpand() }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (expanded) "Hide wheels" else "Each wheel", color = c.textDim, style = MaterialTheme.typography.labelLarge)
                    Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = c.textDim)
                }
            }
        }
    }
}

@Composable
private fun WheelTile(container: AppContainer, snap: WledSnapshot, settings: AppSettings, zone: ZoneId, modifier: Modifier, onFineTune: (List<ZoneId>) -> Unit) {
    val c = Dash.colors
    val cfg = settings.zone(zone)
    val seg = snap.state?.segment(cfg.segmentId)
    val enabled = snap.connected && seg != null
    val on = seg?.on == true && snap.state?.on == true
    val accent = seg?.primary?.takeIf { it.r + it.g + it.b + it.w > 30 }?.let { Color(it.displayArgb) } ?: c.accent
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(c.surfaceHigh).border(1.dp, if (on) accent.copy(alpha = 0.5f) else c.outline, RoundedCornerShape(18.dp)).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(cfg.name, color = c.text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                Text(if (seg == null) "Seg ${cfg.segmentId} missing" else snap.effectName(seg.fx), color = c.textDim, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
            PowerButton(on, { container.lighting.setPower(listOf(zone), !on) }, size = 40.dp, accent = accent, enabled = enabled)
        }
        DashSlider(seg?.bri ?: 0, { container.lighting.setBrightness(listOf(zone), it) }, Modifier.fillMaxWidth(), 0..255, enabled, accent)
        SelectorDropdown("Effect", snap.selectableEffects, seg?.fx, { container.lighting.setEffect(listOf(zone), it) }, Modifier.fillMaxWidth(), enabled)
        Spacer(Modifier.height(6.dp))
        Text("Adjust", color = c.accent, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled) { onFineTune(listOf(zone)) }.padding(4.dp))
    }
}
