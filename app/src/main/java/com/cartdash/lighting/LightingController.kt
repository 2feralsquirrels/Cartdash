package com.cartdash.lighting

import com.cartdash.core.AppLog
import com.cartdash.settings.AppSettings
import com.cartdash.settings.Store
import com.cartdash.settings.WhiteMode
import com.cartdash.settings.ZoneConfig
import com.cartdash.settings.ZoneGroup
import com.cartdash.settings.ZoneId
import com.cartdash.wled.Rgbw
import com.cartdash.wled.WledCommands
import com.cartdash.wled.WledRepository
import com.cartdash.wled.WledSegment
import com.cartdash.wled.WledSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** High-level lighting operations used by the UI. Every command addresses only the zones it changes. */
class LightingController(
    private val scope: CoroutineScope,
    private val repo: WledRepository,
    private val settings: StateFlow<AppSettings>,
    private val store: Store,
    private val scenes: SceneRepository,
) {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val roofOverrideActive: StateFlow<Boolean> = store.roofOverrideJson.map { it != null }
        .stateIn(scope, SharingStarted.Eagerly, store.roofOverrideJson.value != null)

    private val overrideLock = Mutex()

    private val snap: WledSnapshot get() = repo.snapshot.value
    private fun segIds(zones: Collection<ZoneId>): List<Int> = zones.map { settings.value.zone(it).segmentId }.distinct()

    fun start() {
        // Optional startup scene: applied once, after the first successful connection.
        scope.launch {
            repo.snapshot.first { it.connected && it.state != null }
            val s = settings.value
            if (s.applyStartupScene && !roofOverrideActive.value) {
                val scene = scenes.find(s.startupSceneId)
                if (scene != null) {
                    AppLog.i("Lighting", "Applying startup scene ${scene.name}")
                    val patch = WledCommands.segments(segIds(ZoneId.entries).map { scene.segmentPatch(it, snap) })
                        .put("on", true).put("bri", s.defaultBrightness)
                    repo.sendNow(patch)
                }
            }
        }
    }

    // ------------------------------------------------------------ master

    fun setMasterPower(on: Boolean) = repo.send("master_on", JSONObject().put("on", on))
    fun setMasterBrightness(bri: Int) = repo.send("master_bri", JSONObject().put("bri", bri.coerceIn(1, 255)))

    // ------------------------------------------------------------ zones

    fun setPower(zones: Collection<ZoneId>, on: Boolean) {
        if (zones.isEmpty()) return
        val ids = segIds(zones)
        val patches = ids.map { WledCommands.seg(it).put("on", on) }.toMutableList()
        val patch = if (on) wakeMaster(ids, patches) else WledCommands.segments(patches)
        repo.send("pwr_" + key(zones), patch)
    }

    fun setBrightness(zones: Collection<ZoneId>, bri: Int) {
        if (zones.isEmpty()) return
        repo.send("bri_" + key(zones), WledCommands.segments(segIds(zones).map { WledCommands.seg(it).put("bri", bri.coerceIn(0, 255)) }))
    }

    fun setEffect(zones: Collection<ZoneId>, fx: Int) {
        if (zones.isEmpty()) return
        val ids = segIds(zones)
        repo.send("fx_" + key(zones), wakeMaster(ids, ids.map { WledCommands.seg(it).put("fx", fx).put("on", true) }.toMutableList()))
    }

    fun setSpeed(zones: Collection<ZoneId>, v: Int) = param(zones, "sx", v)
    fun setIntensity(zones: Collection<ZoneId>, v: Int) = param(zones, "ix", v)
    fun setPalette(zones: Collection<ZoneId>, v: Int) = param(zones, "pal", v)

    private fun param(zones: Collection<ZoneId>, name: String, v: Int) {
        if (zones.isEmpty()) return
        repo.send("${name}_" + key(zones), WledCommands.segments(segIds(zones).map { WledCommands.seg(it).put(name, v) }))
    }

    /**
     * Sets color slot [slot] (0 = primary, 1 = secondary, 2 = tertiary) on each zone. Colors not
     * being changed are re-sent unchanged from the zone's own current state.
     */
    fun setColor(zones: Collection<ZoneId>, slot: Int, color: Rgbw) {
        if (zones.isEmpty()) return
        val state = snap.state
        val patches = segIds(zones).map { id ->
            val seg = state?.segment(id)
            val cols = (0..2).map { i -> if (i == slot) color else seg?.colors?.getOrNull(i) ?: Rgbw.BLACK }
            WledCommands.seg(id).put("col", WledCommands.colors(cols[0], cols[1], cols[2]))
        }
        repo.send("col${slot}_" + key(zones), WledCommands.segments(patches))
    }

    fun applyScene(scene: Scene, zones: Collection<ZoneId>) {
        if (zones.isEmpty()) {
            _messages.tryEmit("Select at least one zone first")
            return
        }
        if (ZoneId.ROOF in zones && roofOverrideActive.value) {
            _messages.tryEmit("Roof white override is on — roof skipped")
        }
        val target = if (roofOverrideActive.value) zones.filter { it != ZoneId.ROOF } else zones.toList()
        if (target.isEmpty()) return
        val r = scene.resolve(snap)
        if (!r.exact && snap.effects.isNotEmpty()) {
            _messages.tryEmit("\"${scene.effectNames.first()}\" isn't in this WLED firmware — using ${snap.effectName(r.fx)}")
        }
        val ids = segIds(target)
        repo.send("scene_" + key(target), wakeMaster(ids, ids.map { scene.segmentPatch(it, snap) }.toMutableList()))
    }

    fun applyPreset(id: Int) = repo.send("preset", JSONObject().put("ps", id))

    /** True if every zone in [zones] is currently running [scene] (read from WLED's reported state). */
    fun isSceneActive(scene: Scene, zones: Collection<ZoneId>, s: WledSnapshot): Boolean {
        val state = s.state ?: return false
        if (zones.isEmpty() || s.effects.isEmpty()) return false
        val r = scene.resolve(s)
        return segIds(zones).all { id ->
            val seg = state.segment(id) ?: return@all false
            seg.on && seg.fx == r.fx && seg.pal == r.pal &&
                (scene.colors.isEmpty() || colorsClose(seg.primary, scene.colors[0]))
        }
    }

    private fun colorsClose(a: Rgbw, b: Rgbw) =
        kotlin.math.abs(a.r - b.r) < 8 && kotlin.math.abs(a.g - b.g) < 8 && kotlin.math.abs(a.b - b.b) < 8 && kotlin.math.abs(a.w - b.w) < 8

    // ------------------------------------------------------------ roof white override

    suspend fun toggleRoofOverride() {
        if (roofOverrideActive.value) deactivateRoofOverride() else activateRoofOverride()
    }

    suspend fun activateRoofOverride(): Unit = overrideLock.withLock {
        if (store.roofOverrideJson.value != null) return@withLock
        if (!snap.connected) { _messages.tryEmit("Lights not connected"); return@withLock }
        // Read the controller's actual current state rather than the cached copy.
        val state = repo.refreshState() ?: snap.state
        if (state == null) { _messages.tryEmit("Could not read roof state from WLED"); return@withLock }
        val roofId = settings.value.zone(ZoneId.ROOF).segmentId
        val roof = state.segment(roofId)
        if (roof == null) { _messages.tryEmit("Roof segment $roofId not found on WLED — check Settings › Lighting"); return@withLock }

        val othersTurnedOff = if (!state.on) state.segments.filter { it.id != roofId && it.on }.map { it.id } else emptyList()
        val saved = JSONObject()
            .put("seg", roof.toRestoreJson())
            .put("masterOn", state.on)
            .put("masterBri", state.bri)
            .put("othersOff", JSONArray(othersTurnedOff))
            .put("time", System.currentTimeMillis())
        // Persist BEFORE changing anything so a power cut can't lose the original roof state.
        store.saveRoofOverride(saved.toString())

        val white = whiteColor()
        val patches = mutableListOf(
            WledCommands.seg(roofId).put("on", true).put("fx", 0).put("bri", settings.value.roofWhiteBrightness)
                .put("col", WledCommands.colors(white, Rgbw.BLACK, Rgbw.BLACK))
        )
        othersTurnedOff.forEach { patches += WledCommands.seg(it).put("on", false) }
        val patch = WledCommands.segments(patches)
        if (!state.on) patch.put("on", true).put("bri", 255)

        val result = repo.sendNow(patch)
        if (result == null) {
            store.saveRoofOverride(null)
            _messages.tryEmit("Roof override failed — WLED did not respond")
        } else {
            AppLog.i("Lighting", "Roof white override ON (saved fx=${roof.fx} on=${roof.on})")
        }
    }

    suspend fun deactivateRoofOverride(): Unit = overrideLock.withLock {
        val json = store.roofOverrideJson.value ?: return@withLock
        if (!snap.connected) { _messages.tryEmit("Lights not connected — roof will restore when you try again"); return@withLock }
        val saved = try { JSONObject(json) } catch (e: Exception) { null }
        if (saved == null) { store.saveRoofOverride(null); return@withLock }

        val segRestore = saved.getJSONObject("seg")
        val roofId = settings.value.zone(ZoneId.ROOF).segmentId
        segRestore.put("id", roofId)
        val patches = mutableListOf(segRestore)
        val others = saved.optJSONArray("othersOff") ?: JSONArray()
        for (i in 0 until others.length()) patches += WledCommands.seg(others.getInt(i)).put("on", true)
        val patch = WledCommands.segments(patches)
        if (!saved.optBoolean("masterOn", true)) patch.put("on", false).put("bri", saved.optInt("masterBri", 128))

        val result = repo.sendNow(patch)
        if (result != null) {
            store.saveRoofOverride(null)
            AppLog.i("Lighting", "Roof white override OFF, previous state restored")
        } else {
            _messages.tryEmit("Restore failed — WLED did not respond. Tap again to retry.")
        }
    }

    /** Picks the RGBW value that yields white for the controller's auto-white mode. */
    fun whiteColor(): Rgbw {
        val mode = settings.value.whiteMode
        return when (mode) {
            WhiteMode.W_CHANNEL -> Rgbw(0, 0, 0, 255)
            WhiteMode.RGB_DERIVED -> Rgbw(255, 255, 255, 0)
            WhiteMode.AUTO -> when (detectAutoWhite()) {
                0, 3 -> Rgbw(0, 0, 0, 255)        // None / Dual: manual W channel is used as sent
                1, 2, 4 -> Rgbw(255, 255, 255, 0) // Brighter / Accurate / Max: WLED computes W from RGB
                else -> Rgbw(255, 255, 255, 255)  // Unknown: lights white in every mode
            }
        }
    }

    /** WLED auto-white mode for the roof output, read from /json/cfg (0 None, 1 Brighter, 2 Accurate, 3 Dual, 4 Max). */
    fun detectAutoWhite(): Int? {
        val hw = snap.hardware ?: return null
        if (hw.globalAutoWhite in 0..4) return hw.globalAutoWhite
        val roof = settings.value.zone(ZoneId.ROOF)
        val seg = snap.state?.segment(roof.segmentId)
        val bus = hw.buses.firstOrNull { roof.gpio >= 0 && it.pins.firstOrNull() == roof.gpio }
            ?: seg?.let { s -> hw.buses.firstOrNull { s.start >= it.start && s.start < it.start + it.length } }
            ?: hw.buses.firstOrNull()
        return bus?.autoWhite
    }

    // ------------------------------------------------------------ zone configuration helpers

    /** Reads GPIOs and LED counts from WLED's hardware config (read-only) and current segment ids. */
    suspend fun importZonesFromWled(): List<ZoneConfig>? {
        val hw = repo.refreshHardware()
        val state = repo.refreshState() ?: snap.state
        if (hw == null && state == null) return null
        val current = settings.value.zones
        val segsByStart: List<WledSegment> = state?.segments?.sortedBy { it.start } ?: emptyList()
        return ZoneId.entries.mapIndexed { i, id ->
            val z = current.firstOrNull { it.id == id } ?: ZoneConfig(id)
            val bus = hw?.buses?.getOrNull(i)
            z.copy(
                gpio = bus?.pins?.firstOrNull() ?: z.gpio,
                ledCount = bus?.length?.takeIf { it > 0 } ?: z.ledCount,
                segmentId = segsByStart.getOrNull(i)?.id ?: z.segmentId,
            )
        }
    }

    /**
     * Creates/updates WLED segments so each zone covers its LED range (zones laid out in output
     * order). Only segment state is written — WLED's LED hardware configuration is not touched.
     */
    suspend fun writeSegmentLayout(): Boolean {
        val zones = settings.value.zones.sortedBy { it.id.ordinal }
        var start = 0
        val patches = zones.map { z ->
            val p = WledCommands.seg(z.segmentId).put("start", start).put("stop", start + z.ledCount).put("n", z.name)
            start += z.ledCount
            p
        }
        val ok = repo.sendNow(WledCommands.segments(patches)) != null
        _messages.tryEmit(if (ok) "Segment layout written to WLED" else "Could not write segments — not connected")
        return ok
    }

    fun groupZones(group: ZoneGroup): List<ZoneId> = ZoneId.entries.filter { it.group == group }

    /**
     * If the master output is off, turning on some zones must not light the others: switch the
     * master on and explicitly switch every other lit segment off in the same command.
     */
    private fun wakeMaster(targetIds: List<Int>, patches: MutableList<JSONObject>): JSONObject {
        val state = snap.state
        if (state != null && !state.on) {
            state.segments.filter { it.id !in targetIds && it.on }.forEach { patches += WledCommands.seg(it.id).put("on", false) }
            return WledCommands.segments(patches).put("on", true)
        }
        return WledCommands.segments(patches)
    }

    private fun key(zones: Collection<ZoneId>) = zones.map { it.ordinal }.sorted().joinToString("")
}
