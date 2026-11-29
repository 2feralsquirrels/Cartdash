# CartDash: Golf Cart Dashboard and WLED Lighting Controller

CartDash is a native Android app (Kotlin and Jetpack Compose) for the HIGOLEPC 10.1" RK3399 touchscreen. It combines:

- a GPS speedometer
- battery monitoring
- control of the GLEDOPTO Elite 6D-EXMU (WLED) over a direct Ethernet cable

It runs fully offline. It needs no cloud services, no Google account, no router and no internet.

| Phase | Status |
|---|---|
| 1. Dashboard and WLED lighting | Complete: master, groups, per-wheel controls, scenes, custom scenes, presets, roof white override |
| 2. USB GPS speedometer | Complete: NMEA over USB serial, auto-baud, smoothing, drift suppression, trip, diagnostics |
| 3. Battery monitoring | Software complete: VE.Direct and ESP32-JSON readers, SOC estimator, range. Shows *Not installed* until hardware is added |
| 4. Infotainment | Not started. The architecture leaves room for it (see *Architecture*) |

---

## 1. Build the APK

The project wasn't compiled in the environment it was written in, so the first Gradle sync and build in Android Studio is the first real compile. If anything fails, check *Troubleshooting → Build*.

**Requirements:** Android Studio Ladybug (2024.2) or newer, and an internet connection for the first sync only (to download Gradle, the Android SDK and libraries).

1. Unzip `CartDash.zip` and open the `CartDash` folder in Android Studio (**File → Open**).
2. Wait for **Gradle sync** to finish. Accept any prompt to install SDK Platform 35.
3. Build the APK:
   - **Build → Build App Bundle(s) / APK(s) → Build APK(s)**. The output is `app/build/outputs/apk/debug/app-debug.apk`.
   - Or, for the optimized build: `./gradlew assembleRelease` (on Windows, `gradlew.bat assembleRelease`). The output is `app/build/outputs/apk/release/app-release.apk`.
     The release build is signed with the debug key so it sideloads without a keystore. Use your own keystore if you'll distribute it.

Main dependencies: Compose BOM 2024.10, OkHttp 4.12 (HTTP and WebSocket), DataStore 1.1, and `usb-serial-for-android` 3.8 (from JitPack).

## 2. Install on the HIGOLEPC

**Option A: USB stick**
1. Copy the APK to a USB stick and plug it into the screen.
2. Open it with the screen's file manager.
3. Allow *Install unknown apps* for the file manager when asked.

**Option B: adb** (enable *Developer options → USB debugging* on the screen)

```
adb install -r app-release.apk
```

On first launch, Android may ask for USB permission when a GPS is plugged in. Tick **"Use by default for this USB device"** so you aren't asked again.

### Auto-start and kiosk

1. **Make CartDash the Home app.** This is the most reliable auto-start.
   - In CartDash: **Settings → Display → Choose Home app…** → *CartDash* → *Always*.
   - After that, Android opens CartDash after every boot (ignition on) and whenever Home is pressed.
2. **Kiosk mode** is on by default. It hides the status and navigation bars, and Back stays on the dashboard. Swipe from the screen edge to show the bars temporarily.
3. **Launch on boot** is also on. It adds a boot receiver, which works on most Android 7–9 head units. Android 10+ usually blocks it, which is why step 1 matters.
4. **Optional full lock (device owner).** This blocks Home, Recents and the status-bar pull-down entirely.
   - It requires that no Google or other accounts are on the device. Then run once:
     ```
     adb shell dpm set-device-owner com.cartdash/.AdminReceiver
     ```
   - To undo it: turn kiosk mode off, then **Settings → Display → Full kiosk lock → Release**.
   - You must release device owner before you can uninstall the app.

**Getting to Android settings from kiosk mode:** turn off **Settings → Display → Kiosk mode**, then use **Open Android settings**.

## 3. Network setup (direct cable)

| Device | IP | Subnet | Gateway | DNS |
|---|---|---|---|---|
| WLED controller (WLED → Config → WiFi Setup; the static IP is "also used by Ethernet") | 192.168.10.2 | 255.255.255.0 | 192.168.10.1 | — |
| Tablet Ethernet (Android → Settings → Ethernet → Static) | 192.168.10.3 (any free .x works; .50 is fine) | 255.255.255.0 | 192.168.10.1 | 0.0.0.0 |

- WLED's **Ethernet Type** must be **Gledopto**.
- Android often sends traffic over Wi-Fi when Wi-Fi is up, and a cable with no internet behind it never becomes the default network. CartDash handles this: it **binds WLED traffic to the Ethernet network** (*Settings → Network → Send WLED traffic over Ethernet*). The lights keep working while the tablet is on Wi-Fi or a hotspot.
- The WLED IP can be changed under **Settings → Network**. **Test connection** forces an immediate retry.

## 4. WLED setup for the zones

The app controls six **WLED segments**, one per zone. Use the default mapping or change it under **Settings → Lighting**:

| Zone | Default segment |
|---|---|
| Front left wheel | 0 |
| Front right wheel | 1 |
| Rear left wheel | 2 |
| Rear right wheel | 3 |
| Underglow | 4 |
| Roof | 5 |

1. In WLED, set up the six outputs under **Config → LED Preferences**:
   - type **SK6812/WS2814 RGBW**
   - a length on each output equal to its **IC count**, not its LED count. Your strip has **14 ICs per meter**, so a 1 m wheel strip is 14 and a 5 m underglow run is 70.
2. In CartDash, go to **Settings → Lighting** and use either:
   - **Import from WLED**: copies the GPIO pins, IC counts and current segment IDs into the app. It only reads from WLED.
   - **Write segment layout to WLED…**: creates or resizes segments 0–5 to match the LED counts in the app and names them after the zones. It asks for confirmation first. It changes **segments only**, never WLED's LED outputs or GPIO configuration.
3. The app never overwrites WLED hardware configuration on its own.

### White channel and the roof override (WLED "auto-white" mode)

WS2814 is RGBW. The roof **white override** reads WLED's *Auto-calculate white channel from RGB* setting from `/json/cfg` and sends the value that produces white in that mode:

| WLED auto-white mode | What the override sends |
|---|---|
| None or Dual | Only the W channel: `[0,0,0,255]` |
| Brighter, Accurate or Max | `[255,255,255,0]`, from which WLED derives W |

You can force either one under **Settings → Lighting → How white is produced**. With **None**, the W slider in the color pickers controls the white LEDs directly, which is usually the best mode for creative scenes.

Override behavior:
- **On:** saves the roof's exact state to storage (effect, colors, brightness, speed, intensity, palette, on/off), then sets the roof to solid white at the configured brightness. Wheels and underglow are untouched.
- **Off:** restores everything, including turning the roof back off if it was off before.
- If the master output was off, only the roof lights up, and afterward the master turns off again.
- The saved state survives app restarts and power cuts.

## 5. Using the dashboard

- **Top bar:** clock, a lights link pill (tap it to reconnect), GPS status, and settings.
- **Left side:** GPS speed gauge and trip stats (tap ↻ to reset), and the battery card.
- **All lighting:**
  - the master power button
  - master brightness
  - the **Roof white** button
- **Groups** (Wheel lights, Underglow, Roof lights): each has power, brightness, effect and **Adjust** (palette, speed, intensity, three colors with the W channel). **Each wheel** expands individual controls for the four wheels.
- **Scenes:**
  1. Choose targets with the *Apply to* chips. Pick any combination of zones.
  2. Tap a tile to apply it. Different zones can run different scenes at the same time.
  3. The check mark appears when WLED reports that the zones are actually running that scene.
- **Custom scenes:**
  - **New scene** starts from the current state of the first selected zone.
  - **Fine-tune selected → Save as scene** also creates one.
  - Long-press a custom tile to edit or delete it.
- **WLED presets tab:** recalls presets stored on the controller.

Built-in scenes refer to WLED effects and palettes **by name, with fallbacks**, and are matched against the list the controller reports (`/json/eff`, `/json/pal`). The app never sends an effect ID your firmware doesn't have. For example, WLED 0.14+ removed "Police", so that scene falls back to "Two Dots" in red and blue, and the app tells you so.

The **police-style pattern** is intended for stationary use on private property only. Check local laws before using red/blue lighting on any road.

## 6. GPS receiver

**What to buy:** any USB GNSS receiver that outputs **NMEA 0183** through a common USB-serial chip:

| Chip | Typical devices |
|---|---|
| u-blox (CDC-ACM) | u-blox 7/8/M9-based "G-Mouse" pucks such as VK-162/VK-172, or NEO-M8N/M9N USB dongles |
| Prolific PL2303 | Many pucks |
| Silicon Labs CP210x | Various receivers |
| WCH CH340/CH9102 | Various receivers |
| FTDI | Various receivers |

- **Recommended:** a u-blox M8 or M9 receiver with a **magnetic, waterproof** housing. Mount it on the roof with a clear view of the sky.
- **Update rate:** most pucks ship at 1 Hz. u-blox M8/M9 units can be set to **5–10 Hz** with u-blox *u-center* on a Windows PC: *UBX-CFG-RATE* → Measurement period 100–200 ms, then *UBX-CFG-CFG* → save to flash/BBR. The app works at any rate. Faster rates make the speedometer smoother.
- **No internet, Google Maps or Android location permission** is used. The app reads the receiver directly through Android's USB host API with a user-space driver, so it **doesn't depend on kernel drivers** in the head unit's firmware.

**Compatibility check for the HIGOLEPC:** open **Settings → Diagnostics → Hardware compatibility**.
- *USB host: Supported* together with your GPS listed under *USB serial devices* confirms it will work.
- If USB host is *NOT supported* (rare on RK3399 units), a USB GPS can't be used on that port. The alternative is a GPS module wired to an ESP32 that relays speed over the same USB serial line.

**In the app:** **Settings → GPS** has device selection (auto-detect or a specific device), baud (auto-detect tries 9600/4800/38400/115200/57600/19200), MPH/KM/H, smoothing, stationary threshold and live diagnostics. **Diagnostics → GPS NMEA data** shows the raw sentences.

**How speed is processed:**
- Speed over ground comes from **RMC** (knots × 1.15078 = mph). If RMC is unavailable it falls back to **VTG**.
- Smoothing is an exponential moving average.
- Hysteresis zeroes the reading below the stationary threshold, so a parked cart reads 0 instead of 0.4–1.2 mph of GPS drift.
- If no valid fix arrives for 3 s, the reading shows "--".
- Trip distance comes from position deltas while moving, with jump rejection. It is saved every 15 s, so a power cut loses at most 15 s of trip data.

## 7. Battery monitoring (future hardware)

The dashboard shows **"Monitor not installed"** until a monitor is configured. Readings are never simulated except in Demo mode, where every card is labelled SIMULATED.

**Recommended protocol: USB serial, line-based.** Reasons:
- It needs no pairing, unlike Bluetooth.
- It works while the Ethernet port is busy with WLED.
- It is electrically simple, and it reuses the same driver stack as the GPS.

Two formats are implemented. Choose one under **Settings → Battery → Monitor type**:

1. **Victron SmartShunt (500 A) with a VE.Direct-to-USB cable.** *Best choice.* It's a proven shunt monitor that computes SOC itself (with Peukert and charge efficiency), and CartDash reads V, I, SOC, temperature and time-to-go from its VE.Direct text protocol at 19200 baud.
   - Configure the shunt for 170 Ah, 48 V and lead-acid using the Victron app once.
2. **DIY ESP32 monitor.** For example, an ESP32 with an INA226 or INA228 measuring a 500 A / 75 mV shunt and a properly rated voltage divider. It prints one JSON object per line over USB:
   ```
   {"v":50.92,"i":31.4,"t":24.0}
   ```
   - `v` is pack volts. `i` is amps, positive = discharging. `t` is °C (optional). `soc` is optional; if present, it is used directly.
   - Put the shunt on the pack negative, fuse the voltage-sense lead, and keep 48 V wiring away from the logic side. If you can, use an isolated USB adapter or isolated power for the ESP32. The cart's 48 V pack can deliver very large currents.

**State-of-charge estimate (when the monitor has no SOC of its own):**
- **Peukert-corrected coulomb counting.** Defaults: Trojan T-875 = 170 Ah at the 20 h rate, exponent 1.25, 90% charge efficiency for lead-acid.
- **Re-anchored to the resting-voltage curve** after 10 minutes at <1 A, with tables for flooded, AGM and LiFePO4.
- **Range** = usable Ah down to a 20% floor (10% for lithium) × the recent average mph ÷ the recent average amps. It shows "learning" until there is driving data.
- **Low-battery warning** below the configurable SOC (50% default, which protects lead-acid life).

## 7b. Apple CarPlay

Apple only licenses CarPlay to certified head units, so no Android app can receive CarPlay by itself. On Android screens like the HIGOLEPC, CarPlay comes from a **USB CarPlay dongle made for Android head units** (for example the Carlinkit CPC200-CCPA) plus its companion app (**AutoKit**). CartDash works with this setup:

1. Install the dongle's companion app on the screen, then plug in the dongle and pair your iPhone using that app.
2. In CartDash, go to **Settings → Display → Apple CarPlay → Choose…** and pick that app. Likely CarPlay apps are listed first.
3. The **CarPlay** button in the dashboard's top bar opens it. Press **Home** to come back; CartDash must be the Home app for this.
4. In full kiosk lock (device owner), CartDash automatically allows the chosen CarPlay app, so lock-task mode doesn't block it.

CarPlay runs full-screen in the dongle's app. It can't appear inside a CartDash card, because the dongle app owns the video stream.

## 8. Testing

1. **Demo mode** (**Settings → Demo mode**): simulated WLED (6 segments, full effect list), GPS and battery. Every simulated card is labelled. Use it to try the UI anywhere.
2. **Lights:**
   - Turn off demo mode and connect the cable. The top pill should read *Lights · Live* (WebSocket) or *Lights · Polling*.
   - Pull the cable: within about 5 s it shows *Offline* and keeps retrying. Plug it back in and it reconnects by itself.
3. **Per zone:**
   - Toggle each wheel and check that only that strip changes.
   - Apply Fire to the wheels and Ocean to the underglow, and check that both run at once.
4. **Roof override:**
   - Set the roof to an effect and press **Roof white**. Only the roof should go white.
   - Press it again and the effect should return.
   - Repeat with the roof turned off: it should end up off.
   - Press Roof white, kill power, power back on, press Roof white again: the original roof state should be restored.
5. **GPS:**
   - Plug it in, allow USB, and watch *Settings → GPS → Live diagnostics*.
   - Outdoors, wait for *Fix: Yes*, then drive to check the speed.
   - Parked, the reading should stay at 0.
6. **API viewer** (*Diagnostics*): GET `/json/state` and similar endpoints to see exactly what WLED reports.

## 9. Troubleshooting

| Symptom | Fix |
|---|---|
| *Lights · Offline — No route / Timed out* | Check the cable link LEDs. Check that the tablet's Ethernet static IP is on 192.168.10.x. Check *Settings → Network → Tablet Ethernet* shows *Up*. Leave *Send WLED traffic over Ethernet* on. |
| Lights connect but a group says "Segment not found" | WLED doesn't have that segment ID. Use *Settings → Lighting → Import from WLED* or *Write segment layout*. |
| Colors wrong (red shows green, etc.) | Fix the **Color order** in WLED → LED Preferences. The app sends standard RGBW. |
| Roof override gives no light or a tinted white | Set *How white is produced* manually, or change WLED's auto-white mode (see §4). |
| GPS "No GPS connected" | Check *Diagnostics → USB serial devices*. If the device isn't listed, it uses an unsupported chip or the port has no USB host. |
| GPS "Device sends no NMEA data" | Set the baud manually. Some receivers are configured for binary UBX only; enable NMEA output in u-center. |
| GPS connected but speed shows "--" | No satellite fix. Go outdoors with a clear sky; the first fix can take 1–5 minutes. |
| Status bar keeps appearing | Swiping shows it temporarily. For a permanent lock, provision device owner (§2). |
| App doesn't start after boot | Set CartDash as the Home app (§2). |
| **Build:** dependency resolution fails | Check internet access during the first sync. JitPack must be reachable for `usb-serial-for-android`. |
| **Build:** Gradle/AGP version prompt | Accept Android Studio's suggested upgrade. The project uses AGP 8.7.2, Kotlin 2.0.21 and Gradle 8.10.2. |

Logs: *Settings → Diagnostics → Event log*. Warnings and errors are also written to a small file that survives restarts.

## 10. Architecture

```
app/src/main/java/com/cartdash/
  CartDashApp.kt        AppContainer: manual dependency wiring; every module fails independently
  MainActivity.kt       Immersive/kiosk window, brightness, lock-task, USB attach intents
  BootReceiver.kt       Auto-launch on boot
  AdminReceiver.kt      Optional device-owner for full kiosk lock
  core/AppLog.kt        Ring-buffer + persistent warning/error log
  settings/             AppSettings model (JSON), Store (DataStore; atomic writes, corruption-safe)
  wled/                 Models, HTTP+WebSocket backend, demo backend, Ethernet binding, WledRepository
  lighting/             Scenes (name-resolved effects), SceneRepository, LightingController (+ roof override)
  gps/                  NMEA parser, GpsManager (USB, auto-baud, smoothing, trip)
  usb/                  UsbSerialHub: device discovery, permissions, ports shared by GPS and battery
  battery/              BatteryMonitor (VE.Direct, JSON serial, demo), SOC estimator
  ui/                   Compose theme, components, dashboard, scenes, settings, diagnostics
```

- **Lighting state:** the UI shows only what WLED reports, received over the WebSocket push or as the HTTP response to each command (`"v":true`). Nothing is assumed from what was sent.
- **Commands:** every command includes only the segments it changes, so other zones are untouched.
- **Sliders:** slider updates are merged (the latest value wins) and limited to about 14 per second.
- **Power-cut safety:** settings, scenes, the saved roof state, the trip and the battery SOC are stored with DataStore, which writes atomically. A corrupt store resets to defaults instead of crashing.
- **Adding features** (Phase 4: camera, music, more sensors): add a module beside `gps/` and `battery/`, expose a `StateFlow`, register it in `AppContainer`, and add a card to the dashboard. CarPlay requires a third-party adapter and isn't a dependency of the app.

## 11. Known limitations

- **Untested on the actual screen:** the code has not been run on the HIGOLEPC yet. Hardware-specific behavior (USB host, Ethernet binding, boot auto-launch) is designed defensively and reported in Diagnostics.
- **Brightness while the master output is on:** the roof white brightness is a segment brightness, which WLED multiplies by the master brightness. Raise the master slider for full roof brightness.
- **Presets:** WLED presets affect the whole controller, so they may change zones that aren't selected.
- **Battery range:** the range estimate needs a battery monitor and GPS movement data before it shows a value.
