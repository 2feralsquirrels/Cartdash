package com.cartdash.wled

import org.json.JSONArray
import org.json.JSONObject

/** One RGBW color as WLED sends it: [r, g, b, w]. */
data class Rgbw(val r: Int, val g: Int, val b: Int, val w: Int = 0) {
    fun toJson(): JSONArray = JSONArray().put(r).put(g).put(b).put(w)
    val argb: Int get() = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    /** Approximate on-screen color including the white channel. */
    val displayArgb: Int
        get() {
            val rr = (r + w * 0.9).toInt().coerceIn(0, 255)
            val gg = (g + w * 0.85).toInt().coerceIn(0, 255)
            val bb = (b + w * 0.7).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
        }

    companion object {
        val BLACK = Rgbw(0, 0, 0, 0)
        fun fromJson(a: JSONArray?): Rgbw {
            if (a == null) return BLACK
            return Rgbw(a.optInt(0), a.optInt(1), a.optInt(2), if (a.length() > 3) a.optInt(3) else 0)
        }
        fun fromArgb(argb: Int, w: Int = 0) = Rgbw((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, w)
    }
}

data class WledSegment(
    val id: Int,
    val start: Int,
    val stop: Int,
    val on: Boolean,
    val bri: Int,
    val fx: Int,
    val sx: Int,
    val ix: Int,
    val pal: Int,
    val colors: List<Rgbw>,
    val name: String?,
) {
    val length: Int get() = (stop - start).coerceAtLeast(0)
    val primary: Rgbw get() = colors.getOrElse(0) { Rgbw.BLACK }
    val secondary: Rgbw get() = colors.getOrElse(1) { Rgbw.BLACK }
    val tertiary: Rgbw get() = colors.getOrElse(2) { Rgbw.BLACK }

    /** Everything needed to restore this segment exactly (used by the roof override). */
    fun toRestoreJson(): JSONObject = JSONObject()
        .put("id", id).put("on", on).put("bri", bri).put("fx", fx).put("sx", sx).put("ix", ix).put("pal", pal)
        .put("col", JSONArray().apply { colors.take(3).forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): WledSegment {
            val colArr = o.optJSONArray("col")
            val cols = buildList { if (colArr != null) for (i in 0 until colArr.length()) add(Rgbw.fromJson(colArr.optJSONArray(i))) }
            return WledSegment(
                id = o.optInt("id"),
                start = o.optInt("start"),
                stop = o.optInt("stop"),
                on = o.optBoolean("on", true),
                bri = o.optInt("bri", 255),
                fx = o.optInt("fx"),
                sx = o.optInt("sx", 128),
                ix = o.optInt("ix", 128),
                pal = o.optInt("pal"),
                colors = cols,
                name = if (o.has("n")) o.optString("n") else null,
            )
        }
    }
}

data class WledState(
    val on: Boolean,
    val bri: Int,
    val preset: Int,
    val segments: List<WledSegment>,
) {
    fun segment(id: Int): WledSegment? = segments.firstOrNull { it.id == id }

    companion object {
        fun fromJson(o: JSONObject): WledState {
            val segArr = o.optJSONArray("seg")
            val segs = buildList {
                if (segArr != null) for (i in 0 until segArr.length()) {
                    val s = segArr.optJSONObject(i) ?: continue
                    // WLED can report placeholder entries with stop == 0 for unused slots
                    if (s.optInt("stop", 0) > 0 || s.has("len")) add(WledSegment.fromJson(s))
                }
            }
            return WledState(o.optBoolean("on"), o.optInt("bri", 128), o.optInt("ps", -1), segs)
        }
    }
}

data class WledInfo(
    val name: String,
    val version: String,
    val ledCount: Int,
    val rgbw: Boolean,
    val whiteValueCapable: Boolean,
    val maxSegments: Int,
    val mac: String,
    val ip: String,
    val fps: Int,
    val powerMa: Int,
    val uptimeSec: Long,
    val arch: String,
) {
    companion object {
        fun fromJson(o: JSONObject): WledInfo {
            val leds = o.optJSONObject("leds") ?: JSONObject()
            return WledInfo(
                name = o.optString("name", "WLED"),
                version = o.optString("ver", "?"),
                ledCount = leds.optInt("count"),
                rgbw = leds.optBoolean("rgbw", false),
                whiteValueCapable = leds.optBoolean("wv", false) || leds.optInt("lc", 0) and 0x02 != 0,
                maxSegments = leds.optInt("maxseg", 16),
                mac = o.optString("mac", ""),
                ip = o.optString("ip", ""),
                fps = leds.optInt("fps"),
                powerMa = leds.optInt("pwr"),
                uptimeSec = o.optLong("uptime"),
                arch = o.optString("arch", ""),
            )
        }
    }
}

/** One physical output as reported by /json/cfg (read-only; never written by the app). */
data class WledBus(val index: Int, val pins: List<Int>, val start: Int, val length: Int, val type: Int, val autoWhite: Int)

data class WledHardware(val buses: List<WledBus>, val globalAutoWhite: Int) {
    companion object {
        fun fromCfg(o: JSONObject): WledHardware {
            val led = o.optJSONObject("hw")?.optJSONObject("led") ?: JSONObject()
            val ins = led.optJSONArray("ins") ?: JSONArray()
            val buses = buildList {
                for (i in 0 until ins.length()) {
                    val b = ins.optJSONObject(i) ?: continue
                    val pinArr = b.optJSONArray("pin")
                    val pins = buildList { if (pinArr != null) for (p in 0 until pinArr.length()) add(pinArr.optInt(p)) }
                    add(WledBus(i, pins, b.optInt("start"), b.optInt("len"), b.optInt("type"), b.optInt("rgbwm", 0)))
                }
            }
            return WledHardware(buses, led.optInt("rgbwm", 255))
        }
    }
}

enum class LinkType { NONE, WEBSOCKET, HTTP_POLLING, SIMULATED }

sealed interface ConnectionStatus {
    data object Idle : ConnectionStatus
    data class Connecting(val attempt: Int) : ConnectionStatus
    data class Connected(val link: LinkType) : ConnectionStatus
    data class Failed(val reason: String, val retryInSec: Int) : ConnectionStatus
}

data class WledSnapshot(
    val status: ConnectionStatus = ConnectionStatus.Idle,
    val state: WledState? = null,
    val info: WledInfo? = null,
    val effects: List<String> = emptyList(),
    val palettes: List<String> = emptyList(),
    val presets: Map<Int, String> = emptyMap(),
    val hardware: WledHardware? = null,
    val lastUpdate: Long = 0L,
) {
    val connected: Boolean get() = status is ConnectionStatus.Connected

    fun effectId(vararg names: String): Int? {
        for (n in names) {
            val i = effects.indexOfFirst { it.equals(n, ignoreCase = true) }
            if (i >= 0) return i
        }
        return null
    }

    fun paletteId(vararg names: String): Int? {
        for (n in names) {
            val i = palettes.indexOfFirst { it.equals(n, ignoreCase = true) }
            if (i >= 0) return i
        }
        return null
    }

    fun effectName(id: Int): String = effects.getOrNull(id) ?: "Effect $id"
    fun paletteName(id: Int): String = palettes.getOrNull(id) ?: "Palette $id"

    /** Effects suitable for menus: drops WLED's reserved "RSVD" / "-" placeholders, keeps original ids. */
    val selectableEffects: List<Pair<Int, String>>
        get() = effects.mapIndexed { i, n -> i to n }.filter { (_, n) -> n.isNotBlank() && n != "RSVD" && n != "-" }
            .sortedWith(compareBy({ it.first != 0 }, { it.second.lowercase() }))

    val selectablePalettes: List<Pair<Int, String>>
        get() = palettes.mapIndexed { i, n -> i to n }.filter { (_, n) -> n.isNotBlank() }
}

/** Builds a JSON-API state patch that touches only the listed segments. */
object WledCommands {
    fun segments(vararg patches: JSONObject): JSONObject =
        JSONObject().put("seg", JSONArray().apply { patches.forEach { put(it) } })

    fun segments(patches: List<JSONObject>): JSONObject =
        JSONObject().put("seg", JSONArray().apply { patches.forEach { put(it) } })

    fun seg(id: Int) = JSONObject().put("id", id)
    fun colors(vararg c: Rgbw): JSONArray = JSONArray().apply { c.forEach { put(it.toJson()) } }
}
