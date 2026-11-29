package com.cartdash.settings

import org.json.JSONArray
import org.json.JSONObject

/** The six physical outputs of the GLEDOPTO Elite 6D-EXMU mapped to logical zones. */
enum class ZoneId(val defaultName: String, val group: ZoneGroup, val defaultLeds: Int) {
    FRONT_LEFT("Front left wheel", ZoneGroup.WHEELS, 14),
    FRONT_RIGHT("Front right wheel", ZoneGroup.WHEELS, 14),
    REAR_LEFT("Rear left wheel", ZoneGroup.WHEELS, 14),
    REAR_RIGHT("Rear right wheel", ZoneGroup.WHEELS, 14),
    UNDERGLOW("Underglow", ZoneGroup.UNDERGLOW, 70),
    ROOF("Roof lighting", ZoneGroup.ROOF, 42);

    val shortName: String
        get() = when (this) {
            FRONT_LEFT -> "FL"; FRONT_RIGHT -> "FR"; REAR_LEFT -> "RL"; REAR_RIGHT -> "RR"
            UNDERGLOW -> "Under"; ROOF -> "Roof"
        }
}

enum class ZoneGroup(val label: String) { WHEELS("Wheel lights"), UNDERGLOW("Underglow"), ROOF("Roof lights") }

/**
 * App-side description of one zone. [segmentId] is the WLED segment the app controls.
 * [ledCount] and [gpio] describe the hardware; they are only written to WLED when the user
 * explicitly presses "Write segment layout" (segments only — never cfg/hardware settings).
 */
data class ZoneConfig(
    val id: ZoneId,
    val name: String = id.defaultName,
    val segmentId: Int = id.ordinal,
    val ledCount: Int = id.defaultLeds,
    val gpio: Int = -1,
) {
    fun toJson() = JSONObject().put("id", id.name).put("name", name).put("seg", segmentId)
        .put("leds", ledCount).put("gpio", gpio)

    companion object {
        fun fromJson(o: JSONObject): ZoneConfig? {
            val id = runCatching { ZoneId.valueOf(o.getString("id")) }.getOrNull() ?: return null
            return ZoneConfig(
                id = id,
                name = o.optString("name", id.defaultName).ifBlank { id.defaultName },
                segmentId = o.optInt("seg", id.ordinal),
                ledCount = o.optInt("leds", id.defaultLeds),
                gpio = o.optInt("gpio", -1),
            )
        }
    }
}

/** How the roof override produces white on an RGBW strip. */
enum class WhiteMode(val label: String) {
    AUTO("Auto (read WLED auto-white setting)"),
    W_CHANNEL("Dedicated W channel only"),
    RGB_DERIVED("RGB white (WLED derives W)"),
}

enum class SpeedUnit(val label: String) { MPH("MPH"), KMH("KM/H") }
enum class ThemeMode(val label: String) { NIGHT("Night"), DAY("Day"), AUTO("Auto (7am–7pm day)") }
enum class BatterySource(val label: String) {
    NONE("Not installed"),
    VE_DIRECT("Victron VE.Direct (SmartShunt / BMV)"),
    JSON_SERIAL("ESP32 JSON over USB serial"),
}
enum class Chemistry(val label: String) {
    FLOODED("Flooded lead-acid"), AGM("AGM / Gel lead-acid"), LIFEPO4("LiFePO4 lithium")
}

data class AppSettings(
    val demoMode: Boolean = false,
    // Network
    val wledIp: String = "192.168.10.2",
    val bindToEthernet: Boolean = true,
    val useWebSocket: Boolean = true,
    val reconnectSeconds: Int = 3,
    val pollMillis: Int = 1500,
    // Lighting
    val zones: List<ZoneConfig> = ZoneId.entries.map { ZoneConfig(it) },
    val defaultBrightness: Int = 160,
    val applyStartupScene: Boolean = false,
    val startupSceneId: String = "",
    val roofWhiteBrightness: Int = 255,
    val whiteMode: WhiteMode = WhiteMode.AUTO,
    // GPS
    val gpsDeviceKey: String = "",   // "" = auto-detect
    val gpsBaud: Int = 0,            // 0 = auto-detect
    val speedUnit: SpeedUnit = SpeedUnit.MPH,
    val speedSmoothing: Float = 0.35f, // 0 = none, 0.9 = heavy
    val stationaryThresholdMph: Float = 1.5f,
    // Battery
    val batterySource: BatterySource = BatterySource.NONE,
    val batteryDeviceKey: String = "",
    val batteryBaud: Int = 19200,
    val chemistry: Chemistry = Chemistry.FLOODED,
    val nominalVoltage: Float = 48f,
    val capacityAh: Float = 170f,   // Trojan T-875: 170 Ah @ 20 h
    val peukert: Float = 1.25f,
    val voltageScale: Float = 1f,
    val voltageOffset: Float = 0f,
    val currentOffset: Float = 0f,
    val invertCurrent: Boolean = false,
    val lowSocWarning: Int = 50,
    // Display
    val screenBrightness: Float = -1f, // -1 = system
    val themeMode: ThemeMode = ThemeMode.NIGHT,
    val autoStart: Boolean = true,
    val kioskMode: Boolean = true,
    val keepScreenOn: Boolean = true,
    val animations: Boolean = true,
    // CarPlay (USB dongle companion app)
    val carPlayPackage: String = "",
    val carPlayLabel: String = "",
    val showCarPlayButton: Boolean = true,
) {
    fun zone(id: ZoneId): ZoneConfig = zones.firstOrNull { it.id == id } ?: ZoneConfig(id)
    fun zonesIn(group: ZoneGroup): List<ZoneConfig> = ZoneId.entries.filter { it.group == group }.map { zone(it) }

    fun toJson(): String = JSONObject().apply {
        put("v", 1)
        put("demo", demoMode)
        put("ip", wledIp); put("bindEth", bindToEthernet); put("ws", useWebSocket)
        put("reconnect", reconnectSeconds); put("poll", pollMillis)
        put("zones", JSONArray().apply { zones.forEach { put(it.toJson()) } })
        put("defBri", defaultBrightness); put("startScene", applyStartupScene); put("startSceneId", startupSceneId)
        put("roofWhite", roofWhiteBrightness); put("whiteMode", whiteMode.name)
        put("gpsDev", gpsDeviceKey); put("gpsBaud", gpsBaud); put("unit", speedUnit.name)
        put("smooth", speedSmoothing.toDouble()); put("still", stationaryThresholdMph.toDouble())
        put("batSrc", batterySource.name); put("batDev", batteryDeviceKey); put("batBaud", batteryBaud)
        put("chem", chemistry.name); put("nomV", nominalVoltage.toDouble()); put("capAh", capacityAh.toDouble())
        put("peukert", peukert.toDouble()); put("vScale", voltageScale.toDouble()); put("vOff", voltageOffset.toDouble())
        put("iOff", currentOffset.toDouble()); put("iInv", invertCurrent); put("lowSoc", lowSocWarning)
        put("scrBri", screenBrightness.toDouble()); put("theme", themeMode.name); put("autoStart", autoStart)
        put("kiosk", kioskMode); put("keepOn", keepScreenOn); put("anim", animations)
        put("cpPkg", carPlayPackage); put("cpLabel", carPlayLabel); put("cpShow", showCarPlayButton)
    }.toString()

    companion object {
        private inline fun <reified T : Enum<T>> JSONObject.enumOr(key: String, def: T): T =
            runCatching { enumValueOf<T>(getString(key)) }.getOrDefault(def)

        fun fromJson(s: String?): AppSettings {
            if (s.isNullOrBlank()) return AppSettings()
            return try {
                val o = JSONObject(s)
                val d = AppSettings()
                val zArr = o.optJSONArray("zones")
                val parsedZones = buildList {
                    if (zArr != null) for (i in 0 until zArr.length()) ZoneConfig.fromJson(zArr.getJSONObject(i))?.let { add(it) }
                }
                val zones = ZoneId.entries.map { id -> parsedZones.firstOrNull { it.id == id } ?: ZoneConfig(id) }
                AppSettings(
                    demoMode = o.optBoolean("demo", d.demoMode),
                    wledIp = o.optString("ip", d.wledIp),
                    bindToEthernet = o.optBoolean("bindEth", d.bindToEthernet),
                    useWebSocket = o.optBoolean("ws", d.useWebSocket),
                    reconnectSeconds = o.optInt("reconnect", d.reconnectSeconds).coerceIn(1, 60),
                    pollMillis = o.optInt("poll", d.pollMillis).coerceIn(300, 10000),
                    zones = zones,
                    defaultBrightness = o.optInt("defBri", d.defaultBrightness).coerceIn(1, 255),
                    applyStartupScene = o.optBoolean("startScene", d.applyStartupScene),
                    startupSceneId = o.optString("startSceneId", d.startupSceneId),
                    roofWhiteBrightness = o.optInt("roofWhite", d.roofWhiteBrightness).coerceIn(1, 255),
                    whiteMode = o.enumOr("whiteMode", d.whiteMode),
                    gpsDeviceKey = o.optString("gpsDev", d.gpsDeviceKey),
                    gpsBaud = o.optInt("gpsBaud", d.gpsBaud),
                    speedUnit = o.enumOr("unit", d.speedUnit),
                    speedSmoothing = o.optDouble("smooth", d.speedSmoothing.toDouble()).toFloat().coerceIn(0f, 0.95f),
                    stationaryThresholdMph = o.optDouble("still", d.stationaryThresholdMph.toDouble()).toFloat().coerceIn(0f, 5f),
                    batterySource = o.enumOr("batSrc", d.batterySource),
                    batteryDeviceKey = o.optString("batDev", d.batteryDeviceKey),
                    batteryBaud = o.optInt("batBaud", d.batteryBaud),
                    chemistry = o.enumOr("chem", d.chemistry),
                    nominalVoltage = o.optDouble("nomV", d.nominalVoltage.toDouble()).toFloat(),
                    capacityAh = o.optDouble("capAh", d.capacityAh.toDouble()).toFloat().coerceAtLeast(1f),
                    peukert = o.optDouble("peukert", d.peukert.toDouble()).toFloat().coerceIn(1f, 1.6f),
                    voltageScale = o.optDouble("vScale", 1.0).toFloat(),
                    voltageOffset = o.optDouble("vOff", 0.0).toFloat(),
                    currentOffset = o.optDouble("iOff", 0.0).toFloat(),
                    invertCurrent = o.optBoolean("iInv", false),
                    lowSocWarning = o.optInt("lowSoc", d.lowSocWarning).coerceIn(5, 90),
                    screenBrightness = o.optDouble("scrBri", -1.0).toFloat(),
                    themeMode = o.enumOr("theme", d.themeMode),
                    autoStart = o.optBoolean("autoStart", d.autoStart),
                    kioskMode = o.optBoolean("kiosk", d.kioskMode),
                    keepScreenOn = o.optBoolean("keepOn", d.keepScreenOn),
                    animations = o.optBoolean("anim", d.animations),
                    carPlayPackage = o.optString("cpPkg", ""),
                    carPlayLabel = o.optString("cpLabel", ""),
                    showCarPlayButton = o.optBoolean("cpShow", true),
                )
            } catch (e: Exception) {
                AppSettings()
            }
        }
    }
}
