package com.cartdash.wled

import com.cartdash.core.AppLog
import com.cartdash.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Owns the link to the WLED controller.
 *
 *  - Connects on startup and whenever the IP / demo flag / Ethernet network changes.
 *  - Prefers the WLED WebSocket (instant state push), falls back to HTTP polling.
 *  - Reconnects forever with a configurable interval.
 *  - All UI state comes from what WLED reports back, never from what we assumed we sent.
 *  - Commands only ever contain the segments being changed, so other zones are untouched.
 *  - Slider commands are coalesced (latest value wins) and rate-limited.
 */
class WledRepository(
    private val scope: CoroutineScope,
    private val settings: StateFlow<AppSettings>,
    private val net: NetworkBinder,
) {
    private val _snapshot = MutableStateFlow(WledSnapshot())
    val snapshot: StateFlow<WledSnapshot> = _snapshot.asStateFlow()

    private val _lastRaw = MutableStateFlow("")
    val lastRaw: StateFlow<String> = _lastRaw.asStateFlow()

    private val _backendDescription = MutableStateFlow("")
    val backendDescription: StateFlow<String> = _backendDescription.asStateFlow()

    @Volatile private var backend: WledBackend? = null
    @Volatile private var socket: SocketHandle? = null
    private val transportLock = Mutex()

    private val pending = LinkedHashMap<String, JSONObject>()
    private val pendingLock = Any()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var reconnectNow = CompletableDeferred<Unit>()

    private data class ConnKey(val ip: String, val demo: Boolean, val bindEth: Boolean, val ws: Boolean, val ethNet: Any?)

    fun start() {
        scope.launch {
            combine(settings, net.ethernet) { s, eth ->
                ConnKey(s.wledIp.trim(), s.demoMode, s.bindToEthernet, s.useWebSocket, if (s.bindToEthernet) eth.network else null)
            }.distinctUntilChanged().collectLatest { key -> runConnection(key) }
        }
        scope.launch { sendWorker() }
    }

    /** Skip the remaining back-off delay and try again immediately (Settings → Test connection). */
    fun reconnect() {
        reconnectNow.complete(Unit)
    }

    private suspend fun runConnection(key: ConnKey) {
        backend?.shutdown()
        socket?.close(); socket = null
        _snapshot.value = WledSnapshot(status = ConnectionStatus.Idle)

        if (!key.demo && !isValidHost(key.ip)) {
            _snapshot.value = WledSnapshot(status = ConnectionStatus.Failed("Invalid WLED IP address \"${key.ip}\"", 0))
            return
        }
        val b: WledBackend = if (key.demo) DemoWledBackend() else HttpWledBackend(key.ip, key.ethNet as? android.net.Network)
        backend = b
        _backendDescription.value = b.description
        AppLog.i("WLED", "Connecting to ${b.description}")

        var attempt = 1
        var wsFailures = 0
        while (true) {
            _snapshot.update { it.copy(status = ConnectionStatus.Connecting(attempt)) }
            try {
                loadEverything(b)
                attempt = 1
                if (key.demo) {
                    _snapshot.update { it.copy(status = ConnectionStatus.Connected(LinkType.SIMULATED)) }
                    pollLoop(b, demo = true)
                } else if (key.ws && wsFailures < 3) {
                    val opened = runWebSocket(b)
                    if (!opened) wsFailures++ else wsFailures = 0
                    if (!opened) {
                        AppLog.w("WLED", "WebSocket unavailable, using HTTP polling")
                        _snapshot.update { it.copy(status = ConnectionStatus.Connected(LinkType.HTTP_POLLING)) }
                        pollLoop(b, demo = false)
                    }
                    // A socket that opened and then closed: loop and re-sync everything.
                } else {
                    _snapshot.update { it.copy(status = ConnectionStatus.Connected(LinkType.HTTP_POLLING)) }
                    pollLoop(b, demo = false)
                }
            } catch (e: CancellationException) {
                socket?.close(); socket = null
                throw e
            } catch (e: Exception) {
                socket?.close(); socket = null
                val retry = settings.value.reconnectSeconds.coerceAtLeast(1) * minOf(attempt, 4)
                val reason = friendlyError(e)
                if (attempt == 1 || attempt % 10 == 0) AppLog.w("WLED", "Connection failed: $reason")
                _snapshot.update { it.copy(status = ConnectionStatus.Failed(reason, retry)) }
                reconnectNow = CompletableDeferred()
                withTimeoutOrNull(retry * 1000L) { reconnectNow.await() }
                attempt++
            }
        }
    }

    private suspend fun loadEverything(b: WledBackend) {
        val raw = b.get("/json")
        _lastRaw.value = raw
        val o = JSONObject(raw)
        val state = WledState.fromJson(o.getJSONObject("state"))
        val info = o.optJSONObject("info")?.let { WledInfo.fromJson(it) }
        val effects = o.optJSONArray("effects")?.toStringList() ?: runCatching { JSONArray(b.get("/json/eff")).toStringList() }.getOrDefault(emptyList())
        val palettes = o.optJSONArray("palettes")?.toStringList() ?: runCatching { JSONArray(b.get("/json/pal")).toStringList() }.getOrDefault(emptyList())
        val presets = runCatching { parsePresets(b.get("/presets.json")) }.getOrDefault(_snapshot.value.presets)
        val hw = runCatching { WledHardware.fromCfg(JSONObject(b.get("/json/cfg"))) }.getOrNull()
        _snapshot.update {
            it.copy(state = state, info = info, effects = effects, palettes = palettes, presets = presets,
                hardware = hw ?: it.hardware, lastUpdate = System.currentTimeMillis())
        }
        AppLog.i("WLED", "Synced: ${info?.name ?: "WLED"} ${info?.version ?: ""}, ${state.segments.size} segments, ${effects.size} effects")
    }

    /** Returns false if the socket never opened. Suspends while it is open. */
    private suspend fun runWebSocket(b: WledBackend): Boolean {
        val opened = CompletableDeferred<Boolean>()
        val closed = CompletableDeferred<String>()
        val handle = b.openSocket(object : SocketListener {
            override fun onOpen() { opened.complete(true) }
            override fun onMessage(text: String) = handleIncoming(text)
            override fun onClosed(reason: String) {
                opened.complete(false)
                closed.complete(reason)
            }
        }) ?: return false
        val ok = withTimeoutOrNull(4000) { opened.await() } ?: false
        if (!ok) { handle.close(); return false }
        socket = handle
        _snapshot.update { it.copy(status = ConnectionStatus.Connected(LinkType.WEBSOCKET)) }
        AppLog.i("WLED", "WebSocket connected")
        try {
            val reason = closed.await()
            AppLog.w("WLED", "WebSocket closed: $reason")
        } finally {
            socket = null
            handle.close()
        }
        throw java.io.IOException("Link lost")
    }

    private suspend fun pollLoop(b: WledBackend, demo: Boolean) {
        var failures = 0
        var tick = 0
        while (true) {
            delay(if (demo) 1000L else settings.value.pollMillis.toLong())
            try {
                val raw = b.get("/json/si")
                handleIncoming(raw)
                failures = 0
                // Re-try the WebSocket every ~30 s when polling was a fallback.
                tick++
                if (!demo && settings.value.useWebSocket && tick * settings.value.pollMillis > 30_000) return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                if (failures >= 2) throw e
            }
        }
    }

    private fun handleIncoming(text: String) {
        try {
            _lastRaw.value = text
            val o = JSONObject(text)
            val stateObj = o.optJSONObject("state") ?: if (o.has("seg")) o else null
            val infoObj = o.optJSONObject("info")
            _snapshot.update { s ->
                s.copy(
                    state = stateObj?.let { WledState.fromJson(it) } ?: s.state,
                    info = infoObj?.let { WledInfo.fromJson(it) } ?: s.info,
                    lastUpdate = System.currentTimeMillis(),
                )
            }
        } catch (e: Exception) {
            AppLog.w("WLED", "Ignored unreadable message: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- commands

    /** Queues a change. Commands with the same [key] replace each other until sent (sliders). */
    fun send(key: String, patch: JSONObject) {
        synchronized(pendingLock) { pending.remove(key); pending[key] = patch }
        wake.trySend(Unit)
    }

    /** Sends immediately (bypassing the queue) and returns the state WLED reports afterwards. */
    suspend fun sendNow(patch: JSONObject): WledState? = transportLock.withLock { transmit(patch) }

    private suspend fun sendWorker() {
        for (signal in wake) {
            val batch = synchronized(pendingLock) {
                val list = pending.values.toList(); pending.clear(); list
            }
            if (batch.isEmpty()) continue
            transportLock.withLock { transmit(merge(batch)) }
            delay(70) // ~14 updates/s while dragging; the final value is always sent
        }
    }

    private suspend fun transmit(patch: JSONObject): WledState? {
        val b = backend
        if (b == null || !_snapshot.value.connected) {
            AppLog.w("WLED", "Not connected, command dropped")
            return null
        }
        return try {
            val ws = socket
            if (ws != null) {
                val ok = ws.send(JSONObject(patch.toString()).put("v", true).toString())
                if (!ok) throw java.io.IOException("WebSocket send failed")
                // WLED replies on the socket with the new state; give it a moment for callers that need it.
                delay(120)
                _snapshot.value.state
            } else {
                val resp = b.postState(patch)
                handleIncoming(resp.toString())
                _snapshot.value.state
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("WLED", "Command failed", e)
            null
        }
    }

    /** Re-reads state/info from the controller (used before the roof override saves state). */
    suspend fun refreshState(): WledState? {
        val b = backend ?: return null
        return try {
            handleIncoming(b.get("/json/si"))
            _snapshot.value.state
        } catch (e: Exception) {
            null
        }
    }

    suspend fun refreshPresets() {
        val b = backend ?: return
        runCatching { parsePresets(b.get("/presets.json")) }.onSuccess { p -> _snapshot.update { it.copy(presets = p) } }
    }

    suspend fun refreshHardware(): WledHardware? {
        val b = backend ?: return null
        return runCatching { WledHardware.fromCfg(JSONObject(b.get("/json/cfg"))) }
            .onSuccess { hw -> _snapshot.update { it.copy(hardware = hw) } }.getOrNull()
    }

    /** Raw GET for the Diagnostics API viewer. */
    suspend fun fetchRaw(path: String): String {
        val b = backend ?: return "Not connected"
        return try {
            val raw = b.get(path)
            runCatching { if (raw.trim().startsWith("[")) JSONArray(raw).toString(2) else JSONObject(raw).toString(2) }.getOrDefault(raw)
        } catch (e: Exception) {
            "Error: ${friendlyError(e)}"
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun merge(batch: List<JSONObject>): JSONObject {
        if (batch.size == 1) return batch[0]
        val out = JSONObject()
        val segs = LinkedHashMap<Int, JSONObject>()
        for (p in batch) {
            for (k in p.keys()) {
                if (k == "seg") {
                    val arr = p.getJSONArray("seg")
                    for (i in 0 until arr.length()) {
                        val s = arr.getJSONObject(i)
                        val id = s.optInt("id", 0)
                        val target = segs.getOrPut(id) { JSONObject().put("id", id) }
                        for (sk in s.keys()) target.put(sk, s.get(sk))
                    }
                } else out.put(k, p.get(k))
            }
        }
        if (segs.isNotEmpty()) out.put("seg", JSONArray(segs.values.toList()))
        return out
    }

    private fun parsePresets(raw: String): Map<Int, String> {
        val o = JSONObject(raw)
        val out = sortedMapOf<Int, String>()
        for (k in o.keys()) {
            val id = k.toIntOrNull() ?: continue
            if (id == 0) continue
            val p = o.optJSONObject(k) ?: continue
            if (p.length() == 0) continue
            out[id] = p.optString("n").ifBlank { "Preset $id" }
        }
        return out
    }

    private fun JSONArray.toStringList(): List<String> = (0 until length()).map { optString(it) }

    private fun friendlyError(e: Exception): String = when (e) {
        is java.net.SocketTimeoutException -> "Timed out — controller not responding"
        is java.net.ConnectException -> "Connection refused or no route to controller"
        is java.net.NoRouteToHostException -> "No route to controller — check cable and tablet Ethernet IP"
        is java.net.UnknownHostException -> "Unknown host"
        else -> e.message ?: e.javaClass.simpleName
    }

    companion object {
        fun isValidHost(ip: String): Boolean {
            if (ip.isBlank()) return false
            val parts = ip.split(".")
            if (parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) return true
            // Allow hostnames such as wled.local with an optional :port
            return Regex("^[A-Za-z0-9.-]+(:\\d{1,5})?$").matches(ip)
        }
    }
}
