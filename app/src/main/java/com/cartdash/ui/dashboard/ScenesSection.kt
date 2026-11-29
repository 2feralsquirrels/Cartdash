package com.cartdash.ui.dashboard

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cartdash.AppContainer
import com.cartdash.lighting.PreviewStyle
import com.cartdash.lighting.Scene
import com.cartdash.lighting.SceneRow
import com.cartdash.settings.AppSettings
import com.cartdash.settings.ZoneGroup
import com.cartdash.settings.ZoneId
import com.cartdash.ui.components.DashCard
import com.cartdash.ui.components.LabeledSlider
import com.cartdash.ui.components.RgbwPicker
import com.cartdash.ui.components.SectionLabel
import com.cartdash.ui.components.SelectorDropdown
import com.cartdash.ui.theme.Dash
import com.cartdash.wled.DemoData
import com.cartdash.wled.Rgbw
import com.cartdash.wled.WledSegment
import com.cartdash.wled.WledSnapshot
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

// ------------------------------------------------------------------ section

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ScenesSection(container: AppContainer, snap: WledSnapshot, settings: AppSettings, onFineTune: (List<ZoneId>) -> Unit) {
    val c = Dash.colors
    val custom by container.scenes.customScenes.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var targetNames by rememberSaveable { mutableStateOf(ZoneId.entries.map { it.name }) }
    val targets = targetNames.mapNotNull { n -> ZoneId.entries.firstOrNull { it.name == n } }
    var editing by remember { mutableStateOf<Pair<Scene, Boolean>?>(null) } // scene, isNew
    val scope = rememberCoroutineScope()

    DashCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Scenes", color = c.text, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.width(16.dp))
            TabRow(selectedTabIndex = tab, modifier = Modifier.width(300.dp), containerColor = Color.Transparent, contentColor = c.accent) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Scenes") })
                Tab(tab == 1, { tab = 1 }, text = { Text("WLED presets") })
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onFineTune(targets) }, enabled = targets.isNotEmpty() && snap.connected) {
                Icon(Icons.Filled.Tune, null); Spacer(Modifier.width(6.dp)); Text("Fine-tune selected")
            }
        }
        Spacer(Modifier.height(8.dp))

        // Target zones
        SectionLabel("Apply to")
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                val all = targets.size == ZoneId.entries.size
                FilterChip(all, { targetNames = if (all) emptyList() else ZoneId.entries.map { it.name } }, label = { Text("All zones") }, colors = chipColors())
            }
            item {
                val wheels = ZoneId.entries.filter { it.group == ZoneGroup.WHEELS }
                val sel = targets.containsAll(wheels) && targets.size == wheels.size
                FilterChip(sel, { targetNames = if (sel) emptyList() else wheels.map { it.name } }, label = { Text("All wheels") }, colors = chipColors())
            }
            items(ZoneId.entries.toList()) { z ->
                val sel = z in targets
                FilterChip(
                    sel,
                    { targetNames = if (sel) targetNames - z.name else targetNames + z.name },
                    label = { Text(settings.zone(z).name) },
                    colors = chipColors(),
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        if (tab == 0) {
            val dynamic = container.scenes.allScenes().filter { it.row == SceneRow.DYNAMIC }
            val holiday = container.scenes.allScenes().filter { it.row == SceneRow.HOLIDAY } + custom
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(dynamic, key = { it.id }) { s ->
                    SceneTile(s, container.lighting.isSceneActive(s, targets, snap), settings.animations,
                        onClick = { container.lighting.applyScene(s, targets) }, onLongClick = null)
                }
            }
            Spacer(Modifier.height(12.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(holiday, key = { it.id }) { s ->
                    SceneTile(s, container.lighting.isSceneActive(s, targets, snap), settings.animations,
                        onClick = { container.lighting.applyScene(s, targets) },
                        onLongClick = if (!s.builtIn) ({ editing = s to false }) else null)
                }
                item {
                    NewSceneTile {
                        val seg = targets.firstOrNull()?.let { snap.state?.segment(settings.zone(it).segmentId) }
                        editing = (if (seg != null) sceneFromSegment(seg, snap, "My scene") else blankScene()) to true
                    }
                }
            }
            if (custom.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("Long-press a custom scene to edit or delete it.", color = c.textDim, style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Presets stored on the WLED controller apply to the whole controller.", color = c.textDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { scope.launch { container.wled.refreshPresets() } }) { Icon(Icons.Filled.Refresh, "Refresh presets", tint = c.textDim) }
            }
            if (snap.presets.isEmpty()) {
                Text(if (snap.connected) "No presets saved on the controller." else "Not connected.", color = c.textDim, style = MaterialTheme.typography.titleMedium)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(snap.presets.entries.toList(), key = { it.key }) { (id, name) ->
                        val selected = snap.state?.preset == id
                        Column(
                            Modifier.width(170.dp).clip(RoundedCornerShape(18.dp)).background(c.surfaceHigh)
                                .border(2.dp, if (selected) c.accent else c.outline, RoundedCornerShape(18.dp))
                                .clickable(enabled = snap.connected) { container.lighting.applyPreset(id) }.padding(14.dp),
                        ) {
                            Text("Preset $id", color = c.textDim, style = MaterialTheme.typography.labelMedium)
                            Text(name, color = c.text, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    editing?.let { (scene, isNew) ->
        SceneEditorDialog(container, scene, isNew, targets, onDismiss = { editing = null })
    }
}

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = Dash.colors.accent.copy(alpha = 0.22f),
    selectedLabelColor = Dash.colors.text,
    labelColor = Dash.colors.textDim,
)

// ------------------------------------------------------------------ tiles

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SceneTile(scene: Scene, selected: Boolean, animate: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val c = Dash.colors
    Column(
        Modifier
            .width(150.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(c.surfaceHigh)
            .border(2.dp, if (selected) c.accent else c.outline, RoundedCornerShape(20.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Box(Modifier.fillMaxWidth().height(86.dp)) {
            ScenePreview(scene.tileColors.map { Color(it.toInt()) }, scene.preview, animate, Modifier.fillMaxSize())
            if (selected) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).clip(CircleShape).background(c.accent),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Check, "Active", tint = Color.Black, modifier = Modifier.size(18.dp)) }
            }
            if (!scene.builtIn) {
                Text("CUSTOM", color = Color.White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        Text(scene.name, color = c.text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
    }
}

@Composable
private fun NewSceneTile(onClick: () -> Unit) {
    val c = Dash.colors
    Column(
        Modifier.width(150.dp).height(126.dp).clip(RoundedCornerShape(20.dp)).border(2.dp, c.outline, RoundedCornerShape(20.dp))
            .clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Add, null, tint = c.accent, modifier = Modifier.size(34.dp))
        Text("New scene", color = c.accent, style = MaterialTheme.typography.labelLarge)
        Text("from current lights", color = c.textDim, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Animated preview. Cosmetic only — what the strip actually does comes from WLED. */
@Composable
fun ScenePreview(colors: List<Color>, style: PreviewStyle, animate: Boolean, modifier: Modifier) {
    val cols = if (colors.size >= 2) colors else listOf(colors.firstOrNull() ?: Color.Gray, colors.firstOrNull() ?: Color.Gray)
    val phase = if (animate) {
        val t = rememberInfiniteTransition(label = "preview")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(if (style == PreviewStyle.STROBE) 900 else 3200, easing = LinearEasing), RepeatMode.Restart), label = "p").value
    } else 0.25f
    Canvas(modifier.background(Color(0xFF05070A))) {
        val w = size.width
        val h = size.height
        when (style) {
            PreviewStyle.FLOW -> drawRect(
                Brush.linearGradient(cols + cols.first(), start = Offset(-phase * w, 0f), end = Offset(w - phase * w, 0f), tileMode = TileMode.Repeated),
            )
            PreviewStyle.SOLID -> drawRect(cols[0])
            PreviewStyle.PULSE -> {
                val a = 0.35f + 0.65f * (0.5f + 0.5f * sin(phase * 2 * PI).toFloat())
                drawRect(Brush.horizontalGradient(cols.map { it.copy(alpha = a) }))
            }
            PreviewStyle.FLICKER -> {
                val bands = 14
                for (i in 0 until bands) {
                    val f = 0.55f + 0.45f * abs(sin((phase * 6 + i * 0.73) * PI)).toFloat()
                    val col = cols[i % cols.size]
                    drawRect(Brush.verticalGradient(listOf(col.copy(alpha = f), Color.Transparent), startY = h, endY = h * (1 - f)),
                        topLeft = Offset(i * w / bands, 0f), size = Size(w / bands + 1, h))
                }
            }
            PreviewStyle.TWINKLE -> {
                val n = 26
                for (i in 0 until n) {
                    val x = ((i * 37) % 100) / 100f * w
                    val y = ((i * 61) % 100) / 100f * h
                    val a = (0.5f + 0.5f * sin((phase + i * 0.13f) * 2 * PI).toFloat()).coerceIn(0f, 1f)
                    drawCircle(cols[i % cols.size].copy(alpha = a), radius = 3.5f + 3f * a, center = Offset(x, y))
                }
            }
            PreviewStyle.STROBE -> {
                val half = phase < 0.5f
                val flash = (phase * 4).toInt() % 2 == 0
                drawRect(if (flash) cols[0] else cols[0].copy(alpha = 0.08f), size = Size(w / 2, h))
                drawRect(if (!flash) cols[1] else cols[1].copy(alpha = 0.08f), topLeft = Offset(w / 2, 0f), size = Size(w / 2, h))
                if (half && cols.size == 2 && cols[1].red < 0.3f && cols[1].blue < 0.3f) drawRect(cols[0].copy(alpha = 0.2f))
            }
            PreviewStyle.METEOR -> {
                val head = phase * (w * 1.4f) - w * 0.2f
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, cols[0].copy(alpha = 0.7f), cols[0]), startX = head - w * 0.6f, endX = head),
                    topLeft = Offset(0f, h * 0.38f), size = Size(w, h * 0.24f))
                drawCircle(Color.White, radius = h * 0.13f, center = Offset(head, h / 2))
            }
            PreviewStyle.CHASE -> {
                val stripe = w / 8
                val off = phase * stripe * cols.size
                var x = -stripe * cols.size + off
                var i = 0
                while (x < w) {
                    drawRect(cols[i % cols.size], topLeft = Offset(x, 0f), size = Size(stripe * 0.82f, h))
                    x += stripe; i++
                }
            }
        }
    }
}

// ------------------------------------------------------------------ helpers

private fun effectOptions(snap: WledSnapshot): List<Pair<Int, String>> =
    if (snap.effects.isNotEmpty()) snap.selectableEffects
    else DemoData.effects.mapIndexed { i, n -> i to n }.filter { it.second != "RSVD" }

private fun paletteOptions(snap: WledSnapshot): List<Pair<Int, String>> =
    if (snap.palettes.isNotEmpty()) snap.selectablePalettes else DemoData.palettes.mapIndexed { i, n -> i to n }

private fun effectNameFor(snap: WledSnapshot, id: Int) = if (snap.effects.isNotEmpty()) snap.effectName(id) else DemoData.effects.getOrElse(id) { "Solid" }
private fun paletteNameFor(snap: WledSnapshot, id: Int) = if (snap.palettes.isNotEmpty()) snap.paletteName(id) else DemoData.palettes.getOrElse(id) { "Default" }

private fun guessPreview(effect: String): PreviewStyle {
    val e = effect.lowercase()
    return when {
        e == "solid" -> PreviewStyle.SOLID
        "fire" in e || "candle" in e -> PreviewStyle.FLICKER
        "twinkle" in e || "sparkle" in e || "glitter" in e -> PreviewStyle.TWINKLE
        "breathe" in e || "heartbeat" in e || "fade" in e -> PreviewStyle.PULSE
        "strobe" in e || "lightning" in e || "police" in e || "blink" in e -> PreviewStyle.STROBE
        "meteor" in e || "comet" in e || "scanner" in e -> PreviewStyle.METEOR
        "chase" in e || "running" in e || "theater" in e || "wipe" in e -> PreviewStyle.CHASE
        else -> PreviewStyle.FLOW
    }
}

private fun sceneFromSegment(seg: WledSegment, snap: WledSnapshot, name: String): Scene {
    val fxName = effectNameFor(snap, seg.fx)
    return Scene(
        id = Scene.newId(), name = name, row = SceneRow.CUSTOM, builtIn = false,
        effectNames = listOf(fxName), paletteNames = listOf(paletteNameFor(snap, seg.pal)),
        colors = (seg.colors + List(3) { Rgbw.BLACK }).take(3), speed = seg.sx, intensity = seg.ix, brightness = seg.bri,
        preview = guessPreview(fxName), fallbackEffectId = seg.fx, fallbackPaletteId = seg.pal,
    )
}

private fun blankScene() = Scene(
    id = Scene.newId(), name = "My scene", row = SceneRow.CUSTOM, builtIn = false,
    effectNames = listOf("Solid"), colors = listOf(Rgbw(0, 160, 255), Rgbw.BLACK, Rgbw.BLACK), preview = PreviewStyle.SOLID,
)

@Composable
private fun BigDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.widthIn(max = 900.dp).fillMaxWidth(0.94f).fillMaxHeight(0.94f),
            shape = RoundedCornerShape(28.dp), color = Dash.colors.surface,
        ) { content() }
    }
}

// ------------------------------------------------------------------ fine tune

@Composable
fun FineTuneDialog(container: AppContainer, zones: List<ZoneId>, onDismiss: () -> Unit) {
    val c = Dash.colors
    val snap by container.wled.snapshot.collectAsStateWithLifecycle()
    val settings by container.store.settings.collectAsStateWithLifecycle()
    val seg = zones.firstNotNullOfOrNull { snap.state?.segment(settings.zone(it).segmentId) }
    val lighting = container.lighting
    var slot by remember { mutableIntStateOf(0) }
    var saveAs by remember { mutableStateOf<Scene?>(null) }

    BigDialog(onDismiss) {
        Column(Modifier.padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Fine-tune", color = c.text, style = MaterialTheme.typography.headlineMedium)
                    Text(zones.joinToString(", ") { settings.zone(it).name }, color = c.textDim, style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedButton(onClick = { seg?.let { saveAs = sceneFromSegment(it, snap, "My scene") } }, enabled = seg != null) { Text("Save as scene") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onDismiss) { Text("Done") }
            }
            Spacer(Modifier.height(16.dp))
            if (seg == null) {
                Text(if (snap.connected) "These zones' WLED segments were not found. Check Settings › Lighting." else "Not connected to the lights.",
                    color = c.bad, style = MaterialTheme.typography.titleMedium)
            } else Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SelectorDropdown("Effect", effectOptions(snap), seg.fx, { lighting.setEffect(zones, it) }, Modifier.fillMaxWidth())
                    SelectorDropdown("Palette", paletteOptions(snap), seg.pal, { lighting.setPalette(zones, it) }, Modifier.fillMaxWidth())
                    LabeledSlider("Brightness", seg.bri, { lighting.setBrightness(zones, it) })
                    LabeledSlider("Speed", seg.sx, { lighting.setSpeed(zones, it) })
                    LabeledSlider("Intensity", seg.ix, { lighting.setIntensity(zones, it) })
                    Text("Effects use the colors and palette differently; \"* Colors 1&2\" palettes follow your chosen colors.",
                        color = c.textDim, style = MaterialTheme.typography.bodyMedium)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    TabRow(selectedTabIndex = slot, containerColor = Color.Transparent, contentColor = c.accent) {
                        listOf("Primary", "Secondary", "Third").forEachIndexed { i, label ->
                            Tab(slot == i, { slot = i }, text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val col = seg.colors.getOrElse(i) { Rgbw.BLACK }
                                    Box(Modifier.size(14.dp).clip(CircleShape).background(Color(col.displayArgb)))
                                    Spacer(Modifier.width(6.dp)); Text(label)
                                }
                            })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    key(slot, zones) {
                        RgbwPicker(seg.colors.getOrElse(slot) { Rgbw.BLACK }, { lighting.setColor(zones, slot, it) }, showWhite = snap.info?.rgbw != false)
                    }
                }
            }
        }
    }

    saveAs?.let { s -> SceneEditorDialog(container, s, true, zones, onDismiss = { saveAs = null }) }
}

// ------------------------------------------------------------------ scene editor

@Composable
fun SceneEditorDialog(container: AppContainer, initial: Scene, isNew: Boolean, targets: List<ZoneId>, onDismiss: () -> Unit) {
    val c = Dash.colors
    val snap by container.wled.snapshot.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial.name) }
    val initialFx = remember { initial.resolve(snap).fx }
    var fxId by remember { mutableIntStateOf(initialFx) }
    var fxName by remember { mutableStateOf(initial.effectNames.firstOrNull() ?: "Solid") }
    var palId by remember { mutableIntStateOf(initial.resolve(snap).pal) }
    var palName by remember { mutableStateOf(initial.paletteNames.firstOrNull() ?: "Default") }
    var speed by remember { mutableIntStateOf(initial.speed) }
    var intensity by remember { mutableIntStateOf(initial.intensity) }
    var useBri by remember { mutableStateOf(initial.brightness != null) }
    var bri by remember { mutableIntStateOf(initial.brightness ?: 255) }
    var colors by remember { mutableStateOf((initial.colors + List(3) { Rgbw.BLACK }).take(3)) }
    var preview by remember { mutableStateOf(initial.preview) }
    var slot by remember { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun build() = initial.copy(
        name = name.trim().ifBlank { "My scene" },
        effectNames = listOf(fxName), paletteNames = listOf(palName), colors = colors,
        speed = speed, intensity = intensity, brightness = if (useBri) bri else null, preview = preview,
        fallbackEffectId = fxId, fallbackPaletteId = palId, row = SceneRow.CUSTOM, builtIn = false,
    )

    BigDialog(onDismiss) {
        Column(Modifier.padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (isNew) "New scene" else "Edit scene", color = c.text, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                if (!isNew) {
                    TextButton(onClick = { confirmDelete = true }, colors = ButtonDefaults.textButtonColors(contentColor = c.bad)) { Text("Delete") }
                }
                OutlinedButton(onClick = { container.lighting.applyScene(build(), targets) }, enabled = snap.connected && targets.isNotEmpty()) { Text("Try on lights") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = { scope.launch { container.scenes.save(build()); onDismiss() } }) { Text("Save") }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(name, { name = it.take(32) }, label = { Text("Scene name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    SelectorDropdown("Effect", effectOptions(snap), fxId, { id ->
                        fxId = id; fxName = effectNameFor(snap, id); preview = guessPreview(fxName)
                    }, Modifier.fillMaxWidth())
                    SelectorDropdown("Palette", paletteOptions(snap), palId, { id -> palId = id; palName = paletteNameFor(snap, id) }, Modifier.fillMaxWidth())
                    LabeledSlider("Speed", speed, { speed = it })
                    LabeledSlider("Intensity", intensity, { intensity = it })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Set zone brightness", color = c.text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Switch(useBri, { useBri = it })
                    }
                    if (useBri) LabeledSlider("Brightness", bri, { bri = it })
                    SelectorDropdown("Tile animation", PreviewStyle.entries.map { it.ordinal to it.name.lowercase().replaceFirstChar { ch -> ch.uppercase() } },
                        preview.ordinal, { preview = PreviewStyle.entries[it] }, Modifier.fillMaxWidth())
                    Box(Modifier.fillMaxWidth().height(70.dp).clip(RoundedCornerShape(16.dp))) {
                        ScenePreview(colors.filter { it != Rgbw.BLACK }.map { Color(it.displayArgb) }.ifEmpty { listOf(Color.Gray) }, preview, true, Modifier.fillMaxSize())
                    }
                    if (snap.effects.isEmpty()) Text("Offline: showing standard WLED effect names.", color = c.warn, style = MaterialTheme.typography.bodyMedium)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    TabRow(selectedTabIndex = slot, containerColor = Color.Transparent, contentColor = c.accent) {
                        listOf("Primary", "Secondary", "Third").forEachIndexed { i, label ->
                            Tab(slot == i, { slot = i }, text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(14.dp).clip(CircleShape).background(Color(colors[i].displayArgb)))
                                    Spacer(Modifier.width(6.dp)); Text(label, fontWeight = if (slot == i) FontWeight.Bold else FontWeight.Normal)
                                }
                            })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    key(slot) {
                        RgbwPicker(colors[slot], { col -> colors = colors.toMutableList().also { it[slot] = col } })
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"${initial.name}\"?") },
            text = { Text("This custom scene will be removed. Lights currently showing it are not changed.") },
            confirmButton = { TextButton(onClick = { scope.launch { container.scenes.delete(initial.id); confirmDelete = false; onDismiss() } }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
