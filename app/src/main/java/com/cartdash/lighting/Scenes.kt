package com.cartdash.lighting

import com.cartdash.settings.Store
import com.cartdash.wled.Rgbw
import com.cartdash.wled.WledCommands
import com.cartdash.wled.WledSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class SceneRow { DYNAMIC, HOLIDAY, CUSTOM }

/** How the tile preview animates. Purely cosmetic. */
enum class PreviewStyle { FLOW, FLICKER, TWINKLE, PULSE, STROBE, SOLID, METEOR, CHASE }

/**
 * A lighting scene. Effects and palettes are referenced by their WLED *names* (with
 * fallbacks) and resolved against the list the controller actually reports, so the app never
 * sends an effect id the firmware doesn't have. Custom scenes also remember the id they were
 * created with, used only if the name is not found.
 */
data class Scene(
    val id: String,
    val name: String,
    val row: SceneRow,
    val builtIn: Boolean,
    val effectNames: List<String>,
    val paletteNames: List<String> = listOf("Default"),
    val colors: List<Rgbw> = listOf(Rgbw(255, 255, 255), Rgbw(0, 0, 0), Rgbw(0, 0, 0)),
    val speed: Int = 128,
    val intensity: Int = 128,
    val brightness: Int? = null,
    val preview: PreviewStyle = PreviewStyle.FLOW,
    val previewColors: List<Long> = emptyList(),
    val fallbackEffectId: Int = 0,
    val fallbackPaletteId: Int = 0,
) {
    data class Resolved(val fx: Int, val pal: Int, val exact: Boolean)

    fun resolve(snap: WledSnapshot): Resolved {
        if (snap.effects.isEmpty()) return Resolved(fallbackEffectId, fallbackPaletteId, false)
        val fx = snap.effectId(*effectNames.toTypedArray())
        val pal = snap.paletteId(*paletteNames.toTypedArray())
        return Resolved(
            fx ?: fallbackEffectId.takeIf { it < snap.effects.size } ?: 0,
            pal ?: fallbackPaletteId.takeIf { it < snap.palettes.size } ?: 0,
            fx != null,
        )
    }

    /** Segment patch for one WLED segment. */
    fun segmentPatch(segId: Int, snap: WledSnapshot): JSONObject {
        val r = resolve(snap)
        val c = (colors + List(3) { Rgbw.BLACK }).take(3)
        return WledCommands.seg(segId).put("on", true).put("fx", r.fx).put("pal", r.pal)
            .put("sx", speed).put("ix", intensity).put("col", WledCommands.colors(c[0], c[1], c[2]))
            .apply { if (brightness != null) put("bri", brightness) }
    }

    val tileColors: List<Long>
        get() = previewColors.ifEmpty { colors.filter { it != Rgbw.BLACK }.map { it.displayArgb.toLong() and 0xFFFFFFFFL } }
            .ifEmpty { listOf(0xFF888888) }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("row", row.name)
        put("fxNames", JSONArray(effectNames)); put("palNames", JSONArray(paletteNames))
        put("col", JSONArray().apply { colors.forEach { put(it.toJson()) } })
        put("sx", speed); put("ix", intensity); brightness?.let { put("bri", it) }
        put("preview", preview.name); put("fxId", fallbackEffectId); put("palId", fallbackPaletteId)
    }

    companion object {
        fun newId() = "c_" + UUID.randomUUID().toString().take(8)

        fun fromJson(o: JSONObject): Scene? = try {
            val fxArr = o.getJSONArray("fxNames")
            val palArr = o.optJSONArray("palNames") ?: JSONArray()
            val colArr = o.optJSONArray("col") ?: JSONArray()
            Scene(
                id = o.getString("id"),
                name = o.optString("name", "Custom"),
                row = SceneRow.CUSTOM,
                builtIn = false,
                effectNames = (0 until fxArr.length()).map { fxArr.getString(it) },
                paletteNames = (0 until palArr.length()).map { palArr.getString(it) }.ifEmpty { listOf("Default") },
                colors = (0 until colArr.length()).map { Rgbw.fromJson(colArr.optJSONArray(it)) },
                speed = o.optInt("sx", 128),
                intensity = o.optInt("ix", 128),
                brightness = if (o.has("bri")) o.optInt("bri") else null,
                preview = runCatching { PreviewStyle.valueOf(o.optString("preview")) }.getOrDefault(PreviewStyle.FLOW),
                fallbackEffectId = o.optInt("fxId", 0),
                fallbackPaletteId = o.optInt("palId", 0),
            )
        } catch (e: Exception) {
            null
        }
    }
}

object BuiltInScenes {
    private val RED = Rgbw(255, 0, 0)
    private val GREEN = Rgbw(0, 255, 0)
    private val BLUE = Rgbw(0, 40, 255)
    private val WHITE_W = Rgbw(0, 0, 0, 255)
    private val NONE = Rgbw(0, 0, 0)

    val all: List<Scene> = listOf(
        Scene("rainbow", "Rainbow", SceneRow.DYNAMIC, true, listOf("Rainbow", "Colorloop"), listOf("Rainbow", "Default"),
            speed = 140, intensity = 128, preview = PreviewStyle.FLOW,
            previewColors = listOf(0xFFFF0040, 0xFFFFA000, 0xFFFFF000, 0xFF00E060, 0xFF00A0FF, 0xFF8040FF)),
        Scene("colorwave", "Color Wave", SceneRow.DYNAMIC, true, listOf("Colorwaves", "Pride 2015"), listOf("Party", "Default"),
            speed = 110, intensity = 160, preview = PreviewStyle.FLOW,
            previewColors = listOf(0xFF5B2BFF, 0xFFFF2B9A, 0xFFFF8A00, 0xFF2BD9FF)),
        Scene("aurora", "Aurora", SceneRow.DYNAMIC, true, listOf("Aurora", "Lake"), listOf("Aurora", "Aurora 2", "Default"),
            speed = 90, intensity = 160, preview = PreviewStyle.FLOW,
            previewColors = listOf(0xFF00FFA3, 0xFF00B3FF, 0xFF6A00FF, 0xFF00FF5A)),
        Scene("fire", "Fire", SceneRow.DYNAMIC, true, listOf("Fire 2012", "Fire Flicker", "Candle Multi"), listOf("Default", "Fire"),
            colors = listOf(Rgbw(255, 60, 0), Rgbw(255, 140, 0), NONE), speed = 120, intensity = 170, preview = PreviewStyle.FLICKER,
            previewColors = listOf(0xFFFF2A00, 0xFFFF7A00, 0xFFFFC400, 0xFFB00000)),
        Scene("meteor", "Meteor", SceneRow.DYNAMIC, true, listOf("Meteor Smooth", "Meteor", "Multi Comet"), listOf("* Color 1", "Default"),
            colors = listOf(Rgbw(0, 200, 255), NONE, NONE), speed = 170, intensity = 140, preview = PreviewStyle.METEOR,
            previewColors = listOf(0xFF00C8FF, 0xFF0050FF)),
        Scene("ocean", "Ocean", SceneRow.DYNAMIC, true, listOf("Pacifica", "Lake", "Colorwaves"), listOf("Ocean", "Atlantica", "Default"),
            speed = 100, intensity = 128, preview = PreviewStyle.FLOW,
            previewColors = listOf(0xFF003C8F, 0xFF0096C7, 0xFF00E5D4, 0xFF0A2A66)),
        Scene("lightning", "Lightning", SceneRow.DYNAMIC, true, listOf("Lightning", "Strobe Mega", "Strobe"), listOf("* Color 1", "Default"),
            colors = listOf(Rgbw(160, 180, 255, 255), NONE, NONE), speed = 160, intensity = 200, preview = PreviewStyle.STROBE,
            previewColors = listOf(0xFFE8EEFF, 0xFF1A1F3A)),
        Scene("police", "Police Pattern", SceneRow.DYNAMIC, true, listOf("Police", "Police All", "Two Dots", "Running Dual", "Chase Flash"),
            listOf("* Colors 1&2", "Default"), colors = listOf(RED, BLUE, NONE), speed = 200, intensity = 128, preview = PreviewStyle.STROBE,
            previewColors = listOf(0xFFFF0000, 0xFF0028FF)),
        Scene("twinkle", "Starlight", SceneRow.DYNAMIC, true, listOf("Twinklefox", "Colortwinkles", "Twinkle"), listOf("* Colors 1&2", "Default"),
            colors = listOf(Rgbw(255, 200, 120, 80), Rgbw(80, 120, 255), NONE), speed = 90, intensity = 150, preview = PreviewStyle.TWINKLE,
            previewColors = listOf(0xFFFFD8A0, 0xFF6080FF, 0xFF101420)),
        Scene("solid", "Solid Color", SceneRow.DYNAMIC, true, listOf("Solid"), listOf("Default"),
            colors = listOf(Rgbw(0, 120, 255), NONE, NONE), preview = PreviewStyle.SOLID, previewColors = listOf(0xFF0078FF)),
        Scene("white", "Pure White", SceneRow.DYNAMIC, true, listOf("Solid"), listOf("Default"),
            colors = listOf(WHITE_W, NONE, NONE), preview = PreviewStyle.SOLID, previewColors = listOf(0xFFFFF4E0)),

        Scene("christmas", "Christmas", SceneRow.HOLIDAY, true, listOf("Merry Christmas", "Running", "Chase 2", "Theater"),
            listOf("* Colors 1&2", "Default"), colors = listOf(RED, GREEN, NONE), speed = 100, intensity = 128, preview = PreviewStyle.CHASE,
            previewColors = listOf(0xFFFF1020, 0xFF00C040)),
        Scene("halloween", "Halloween", SceneRow.HOLIDAY, true, listOf("Halloween", "Running", "Fade", "Chase 2"),
            listOf("* Colors 1&2", "Default"), colors = listOf(Rgbw(255, 70, 0), Rgbw(120, 0, 255), NONE), speed = 90, preview = PreviewStyle.CHASE,
            previewColors = listOf(0xFFFF6000, 0xFF8000FF)),
        Scene("july4", "Independence Day", SceneRow.HOLIDAY, true, listOf("Chase 3", "Tri Wipe", "Theater", "Running"),
            listOf("* Colors Only", "Default"), colors = listOf(RED, Rgbw(0, 0, 0, 255), BLUE), speed = 120, preview = PreviewStyle.CHASE,
            previewColors = listOf(0xFFFF1020, 0xFFFFFFFF, 0xFF1040FF)),
        Scene("valentine", "Valentine's Day", SceneRow.HOLIDAY, true, listOf("Heartbeat", "Breathe", "Fade"),
            listOf("* Colors 1&2", "Light Pink", "Default"), colors = listOf(Rgbw(255, 0, 40), Rgbw(255, 60, 140), NONE), speed = 110,
            preview = PreviewStyle.PULSE, previewColors = listOf(0xFFFF0040, 0xFFFF6FB0)),
        Scene("stpatrick", "St. Patrick's Day", SceneRow.HOLIDAY, true, listOf("Twinklefox", "Colortwinkles", "Twinkle"),
            listOf("* Colors 1&2", "Forest", "Default"), colors = listOf(Rgbw(0, 255, 40), Rgbw(255, 170, 0), NONE), speed = 100, intensity = 160,
            preview = PreviewStyle.TWINKLE, previewColors = listOf(0xFF00FF40, 0xFF008A20, 0xFFFFB000)),
        Scene("easter", "Easter", SceneRow.HOLIDAY, true, listOf("Colortwinkles", "Twinkle", "Breathe"),
            listOf("Pastel", "Sherbet", "Default"), colors = listOf(Rgbw(255, 150, 200), Rgbw(150, 220, 255), Rgbw(255, 240, 140)),
            speed = 80, intensity = 140, preview = PreviewStyle.TWINKLE,
            previewColors = listOf(0xFFFFA0D0, 0xFFA0DCFF, 0xFFFFF08C, 0xFFB8FFB0)),
    )
}

class SceneRepository(private val store: Store, scope: CoroutineScope) {
    val customScenes: StateFlow<List<Scene>> = store.scenesJson.map { parse(it) }
        .stateIn(scope, SharingStarted.Eagerly, parse(store.scenesJson.value))

    fun allScenes(): List<Scene> = BuiltInScenes.all + customScenes.value
    fun find(id: String): Scene? = allScenes().firstOrNull { it.id == id }

    suspend fun save(scene: Scene) {
        val list = customScenes.value.filter { it.id != scene.id } + scene.copy(row = SceneRow.CUSTOM, builtIn = false)
        store.saveScenes(JSONArray().apply { list.forEach { put(it.toJson()) } }.toString())
    }

    suspend fun delete(id: String) {
        val list = customScenes.value.filter { it.id != id }
        store.saveScenes(JSONArray().apply { list.forEach { put(it.toJson()) } }.toString())
    }

    private fun parse(json: String?): List<Scene> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { Scene.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
