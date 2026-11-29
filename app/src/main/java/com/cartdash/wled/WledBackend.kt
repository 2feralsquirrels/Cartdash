package com.cartdash.wled

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

interface SocketHandle {
    fun send(text: String): Boolean
    fun close()
}

interface SocketListener {
    fun onOpen()
    fun onMessage(text: String)
    fun onClosed(reason: String)
}

/** Transport to a WLED controller. Implemented by real HTTP/WebSocket and by demo mode. */
interface WledBackend {
    val description: String
    suspend fun get(path: String): String
    /** POSTs a partial state to /json/state and returns the full resulting state ("v": true). */
    suspend fun postState(patch: JSONObject): JSONObject
    fun openSocket(listener: SocketListener): SocketHandle?
    fun shutdown() {}
}

class HttpWledBackend(private val host: String, network: Network?) : WledBackend {
    override val description = "http://$host" + if (network != null) " (bound to Ethernet)" else ""

    private val baseUrl = "http://$host"
    private val json = "application/json".toMediaType()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(4000, TimeUnit.MILLISECONDS)
        .writeTimeout(3000, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .apply { if (network != null) socketFactory(network.socketFactory) }
        .build()

    private val wsClient: OkHttpClient = http.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(5, TimeUnit.SECONDS) // detects a pulled cable within ~5 s
        .build()

    override suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(baseUrl + path).get().build()).await().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} for $path")
            r.body?.string() ?: throw IOException("Empty response for $path")
        }
    }

    override suspend fun postState(patch: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val body = JSONObject(patch.toString()).put("v", true).toString().toRequestBody(json)
        http.newCall(Request.Builder().url("$baseUrl/json/state").post(body).build()).await().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} posting state")
            JSONObject(r.body?.string() ?: "{}")
        }
    }

    override fun openSocket(listener: SocketListener): SocketHandle {
        val ws = wsClient.newWebSocket(Request.Builder().url("ws://$host/ws").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()
            override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(text)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
                listener.onClosed("closed ($code) $reason")
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                listener.onClosed(t.message ?: t.javaClass.simpleName)
        })
        return object : SocketHandle {
            override fun send(text: String) = ws.send(text)
            override fun close() { ws.close(1000, null) }
        }
    }

    override fun shutdown() {
        http.dispatcher.cancelAll()
        wsClient.dispatcher.cancelAll()
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

/**
 * In-memory simulated WLED with six segments, used by Demo mode. Every screen that shows
 * its data is labelled "SIMULATED".
 */
class DemoWledBackend : WledBackend {
    override val description = "Simulated controller (demo mode)"

    private val lock = Any()
    private val state: JSONObject = JSONObject().apply {
        put("on", true); put("bri", 160); put("ps", -1)
        val segs = JSONArray()
        val lens = intArrayOf(14, 14, 14, 14, 70, 42)
        var start = 0
        val names = listOf("Front left", "Front right", "Rear left", "Rear right", "Underglow", "Roof")
        for (i in 0 until 6) {
            segs.put(JSONObject().apply {
                put("id", i); put("start", start); put("stop", start + lens[i]); put("len", lens[i])
                put("on", true); put("bri", 255); put("fx", if (i == 5) 0 else 67); put("sx", 128); put("ix", 128)
                put("pal", if (i == 5) 0 else 6); put("n", names[i])
                put("col", JSONArray().put(JSONArray(listOf(0, 160, 255, 0))).put(JSONArray(listOf(255, 0, 140, 0))).put(JSONArray(listOf(0, 0, 0, 0))))
            })
            start += lens[i]
        }
        put("seg", segs)
    }

    private fun info() = JSONObject().apply {
        put("name", "CartDash Demo"); put("ver", "0.15.0-sim"); put("mac", "000000000000"); put("ip", "simulated")
        put("arch", "esp32"); put("uptime", (System.currentTimeMillis() / 1000) % 100000)
        put("leds", JSONObject().put("count", 168).put("rgbw", true).put("wv", true).put("lc", 3).put("maxseg", 32).put("fps", 42).put("pwr", 1850))
    }

    private fun cfg() = JSONObject().put("hw", JSONObject().put("led", JSONObject().apply {
        put("rgbwm", 255)
        val ins = JSONArray()
        val pins = intArrayOf(16, 4, 2, 15, 12, 13)
        val lens = intArrayOf(14, 14, 14, 14, 70, 42)
        var s = 0
        for (i in 0 until 6) {
            ins.put(JSONObject().put("pin", JSONArray().put(pins[i])).put("start", s).put("len", lens[i]).put("type", 30).put("rgbwm", 3))
            s += lens[i]
        }
        put("ins", ins)
    }))

    override suspend fun get(path: String): String = synchronized(lock) {
        when (path.substringBefore('?')) {
            "/json" -> JSONObject().put("state", JSONObject(state.toString())).put("info", info())
                .put("effects", JSONArray(DemoData.effects)).put("palettes", JSONArray(DemoData.palettes)).toString()
            "/json/si" -> JSONObject().put("state", JSONObject(state.toString())).put("info", info()).toString()
            "/json/state" -> state.toString()
            "/json/info" -> info().toString()
            "/json/eff" -> JSONArray(DemoData.effects).toString()
            "/json/pal" -> JSONArray(DemoData.palettes).toString()
            "/json/cfg" -> cfg().toString()
            "/presets.json" -> JSONObject().put("0", JSONObject())
                .put("1", JSONObject().put("n", "Demo Night Cruise")).put("2", JSONObject().put("n", "Demo Party")).toString()
            else -> throw IOException("Simulated controller has no endpoint $path")
        }
    }

    override suspend fun postState(patch: JSONObject): JSONObject = synchronized(lock) {
        if (patch.has("on")) {
            val v = patch.get("on")
            state.put("on", if (v == "t") !state.optBoolean("on") else patch.optBoolean("on"))
        }
        if (patch.has("bri")) state.put("bri", patch.optInt("bri").coerceIn(0, 255))
        if (patch.has("ps")) state.put("ps", patch.optInt("ps"))
        patch.optJSONArray("seg")?.let { arr ->
            val segs = state.getJSONArray("seg")
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                val id = p.optInt("id", 0)
                var target: JSONObject? = null
                for (j in 0 until segs.length()) if (segs.getJSONObject(j).optInt("id") == id) target = segs.getJSONObject(j)
                val t = target ?: continue
                for (key in p.keys()) if (key != "id") t.put(key, p.get(key))
                if (p.has("start") || p.has("stop")) t.put("len", t.optInt("stop") - t.optInt("start"))
            }
        }
        JSONObject(state.toString())
    }

    override fun openSocket(listener: SocketListener): SocketHandle? = null
}

/** WLED 0.14/0.15 built-in effect and palette names (ids = list index). Used only by demo mode. */
object DemoData {
    val effects = listOf(
        "Solid", "Blink", "Breathe", "Wipe", "Wipe Random", "Random Colors", "Sweep", "Dynamic", "Colorloop", "Rainbow",
        "Scan", "Scan Dual", "Fade", "Theater", "Theater Rainbow", "Running", "Saw", "Twinkle", "Dissolve", "Dissolve Rnd",
        "Sparkle", "Sparkle Dark", "Sparkle+", "Strobe", "Strobe Rainbow", "Strobe Mega", "Blink Rainbow", "Android", "Chase", "Chase Random",
        "Chase Rainbow", "Chase Flash", "Chase Flash Rnd", "Rainbow Runner", "Colorful", "Traffic Light", "Sweep Random", "Chase 2", "Aurora", "Stream",
        "Scanner", "Lighthouse", "Fireworks", "Rain", "Tetrix", "Fire Flicker", "Gradient", "Loading", "Rolling Balls", "Fairy",
        "Two Dots", "Fairytwinkle", "Running Dual", "RSVD", "Chase 3", "Tri Wipe", "Tri Fade", "Lightning", "ICU", "Multi Comet",
        "Scanner Dual", "Stream 2", "Oscillate", "Pride 2015", "Juggle", "Palette", "Fire 2012", "Colorwaves", "Bpm", "Fill Noise",
        "Noise 1", "Noise 2", "Noise 3", "Noise 4", "Colortwinkles", "Lake", "Meteor", "Meteor Smooth", "Railway", "Ripple",
        "Twinklefox", "Twinklecat", "Halloween Eyes", "Solid Pattern", "Solid Pattern Tri", "Spots", "Spots Fade", "Glitter", "Candle", "Fireworks Starburst",
        "Fireworks 1D", "Bouncing Balls", "Sinelon", "Sinelon Dual", "Sinelon Rainbow", "Popcorn", "Drip", "Plasma", "Percent", "Ripple Rainbow",
        "Heartbeat", "Pacifica", "Candle Multi", "Solid Glitter", "Sunrise", "Phased", "Twinkleup", "Noise Pal", "Sine", "Phased Noise",
        "Flow", "Chunchun", "Dancing Shadows", "Washing Machine", "RSVD", "Blends", "TV Simulator", "Dynamic Smooth",
    )
    val palettes = listOf(
        "Default", "* Random Cycle", "* Color 1", "* Colors 1&2", "* Color Gradient", "* Colors Only", "Party", "Cloud", "Lava", "Ocean",
        "Forest", "Rainbow", "Rainbow Bands", "Sunset", "Rivendell", "Breeze", "Red & Blue", "Yellowout", "Analogous", "Splash",
        "Pastel", "Sunset 2", "Beach", "Vintage", "Departure", "Landscape", "Beech", "Sherbet", "Hult", "Hult 64",
        "Drywet", "Jul", "Grintage", "Rewhi", "Tertiary", "Fire", "Icefire", "Cyane", "Light Pink", "Autumn",
        "Magenta", "Magred", "Yelmag", "Yelblu", "Orange & Teal", "Tiamat", "April Night", "Orangery", "C9", "Sakura",
        "Aurora", "Atlantica", "C9 2", "C9 New", "Temperature", "Aurora 2", "Retro Clown", "Candy", "Toxy Reaf", "Fairy Reaf",
        "Semi Blue", "Pink Candy", "Red Reaf", "Aqua Flash", "Yelblu Hot", "Lite Light", "Red Flash", "Blink Red", "Red Shift", "Red Tide",
        "Candy2",
    )
}
