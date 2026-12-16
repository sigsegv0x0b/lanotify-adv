# LANotify Adv

Android app (Kotlin) that forwards your phone's app notifications to a
**LaMetric Time** clock on your LAN — so alerts from chat, mail, door and
other apps appear on the big pixel display, with the right icon, on the
right clock, and only on the right Wi-Fi network.

<table>
  <tr>
    <td><img src="docs/screenshots/home.png" width="260" alt="Home: permission and battery status"></td>
    <td><img src="docs/screenshots/apps.png" width="260" alt="Apps picker with Enabled filter"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/app-detail.png" width="260" alt="Per-app settings: forwarding, LaMetric icon, renotify"></td>
    <td><img src="docs/screenshots/settings-backup.png" width="260" alt="Settings with backup & restore"></td>
  </tr>
</table>

## How it works

1. You grant **Notification access**; the app's `NotificationListenerService`
   sees notifications from the apps you select.
2. Each notification is routed by **current Wi-Fi SSID**: devices are only
   contacted on networks in their SSID list (e.g. your clock speaks `HomeNet`
   at home and `OfficeNet` at work, never the wrong one).
3. The selected device receives it as a LaMetric notification over the local
   API (HTTPS with TLS 1.2 forced, or plain HTTP fallback), with a
   per-app LaMetric icon, sound, and repeat policy.
4. When you **clear or read** the phone notification, repeats stop and the
   copy on the clock is deleted.

> **Frames vs notifications:** *frames* are the pages inside one clock
> notification (`[Telegram: Title]`, `[body]`), replayed `cycles` times.
> Separate phone alerts (Teams, Telegram, …) are delivered as **separate**
> clock notifications queued on the device — never merged into one payload.

## Features

- **Multiple LaMetric devices**, each with its own host/port/token, enabled
  state, and **SSID allowlist** (add the current network with one tap)
- **Per-app settings on one screen** (tap an app in the list):
  - forwarding on/off
  - **device selection**: All enabled devices (default — new devices
    included automatically) or Only selected devices (checkbox list with
    per-device “on this network” hints). Still combined with each device's
    enabled state and SSID routing; the per-app Test button respects the
    current selection too
  - **LaMetric icon override** per app (any gallery ID, with fetched-and-cached
    preview thumbnails; blank = global default) — or **App icon (pixel art)**:
    the app converts the source app's own Android icon into an 8×8 PNG
    (area-downsampled, saturation/contrast boosted for the LED matrix), sends
    it inline as a base64 data URI, caches it in settings so it is generated
    once, and offers a **Refresh app icon** button to regenerate it
  - **Renotify policy** per app: notify once, repeat N times every X
    (seconds/minutes), keep re-alerting **until cleared/read**, or **persist on
    the clock until cleared/read** (the message stays displayed with `cycles: 0`
    and is silently refreshed every 90 s before the device's ~2 min expiry —
    alerts once on arrival, no repeated sound)
- **Delete on clear/read** — repeats stop and the clock copy is removed when
  the phone notification is swiped away or opened/read in its app
- **Battery exemption request** — one tap asks Android to ignore battery
  optimization so the listener isn't killed in the background
- Priority handling: `info` first, automatically retrying as `critical` when
  the clock's screensaver would otherwise reject the notification
- **Backup & restore** — export all settings + devices to one JSON file
  (`lanotify-adv-settings-*.json`) and import it back anywhere (see the
  plain-text-token warning below)
- **Blink alert** — the clock display flashes **2% ↔ 100%** brightness a
  configurable number of times when an alert arrives (global count in
  Settings, per-app override: use global / off / custom N). Brightness mode
  is temporarily forced to `manual` during the flash (auto ambient overrides
  the flash otherwise) and the clock's original brightness + mode are always
  restored afterwards. Silently skipped on persist refreshes.
- **Per-app Test button** — in an app's detail screen, “Send test
  notification” previews the exact look on the clock using the icon, blink
  count and settings currently selected on that screen (even before saving)
- **Active notifications tab** — live state of what is currently on the
  clocks (source app, content, device/id, renotify mode), with per-item
  **Clear** and **Clear all** buttons that dismiss the clock copy and stop
  its renotify loop
- **Rich activity log** on the Home screen — every send shows the content
  posted, source app (label + package), priority actually used, cycles and
  sound; clear/read events are logged too, with a **Clear log** button
- Device tokens encrypted at rest (Android Keystore)

## Requirements

- Android 8.0+ (API 26+), sideload APK (no Play Store listing)
- A LaMetric Time (tested on LM1560 / model `sa8`, firmware 3.2.9) reachable
  on the same LAN, with a local-API **integration key** for it
- Notification access + location permission (the latter only so Android will
  reveal the current SSID) + optionally the battery-optimization exemption

## Quick start

1. Install the **release** APK from
   [Releases](../../releases) (or build debug yourself, below).
2. Open the app: grant **Notification access** (system settings), **location
   permission**, and tap **Request unrestricted battery**.
3. **Devices → Add device**: name, IP/hostname, port `4343` (HTTPS) or `8080`
   (HTTP fallback), your integration key, and the SSID(s) that device should
   operate on. Use **Test** to send a test notification straight to the clock.
4. **Apps**: tick the apps to forward (All / Enabled / Not enabled filters),
   tap an app to set its LaMetric icon and renotify policy.
5. Done — notifications now appear on the clock when you're on a configured
   network.

## Building from source

Requires **JDK 17** (the default JDK on the dev machine may be newer — AGP
current versions won't run on it) and the Android SDK (platform 35).

```bash
# macOS (adjust paths to your machine)
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
export ANDROID_HOME=$HOME/Library/Android/sdk

./gradlew :lametric:test :app:testDebugUnitTest :app:lintDebug

./gradlew :app:assembleDebug    # → app/build/outputs/apk/debug/app-debug.apk  (~10 MB)
./gradlew :app:assembleRelease  # → app/build/outputs/apk/release/app-release.apk (signed, R8-minified, ~1.5 MB)
```

### Release signing

Release builds are signed with a dedicated per-app keystore configured via
`keystore.properties` in the project root (gitignored, along with
`*.keystore`/`*.jks`):

```properties
storeFile=../lanotify-release.keystore
keyAlias=lanotify
storePassword=…
keyPassword=…
```

Generate it once with `keytool` (RSA 4096, long validity), `chmod 600` both
files, and **back them up outside the repo** — losing the keystore means
existing installs can never be updated in place. Without
`keystore.properties`, `assembleRelease` produces an unsigned APK.
Verify any APK with:

```bash
$ANDROID_HOME/build-tools/35.0.0/apksigner verify --print-certs app-release.apk
```

Note: debug and release APKs have different signatures — installing one over
the other on a device requires uninstalling first (data is wiped).

### Tests

- JVM unit tests: `:lametric:test` (payload/auth/error mapping, incl.
  MockWebServer) and `:app:testDebugUnitTest` (SSID routing, renotify
  policy, settings-transfer round-trip)
- Optional **live** test against a real clock (skipped unless enabled):
  ```bash
  LAMETRIC_LIVE=1 LAMETRIC_TOKEN=… LAMETRIC_HOST=192.168.1.50 \
    ./gradlew :lametric:test --tests "*LiveDeviceTest*"
  ```
- After any release build, install the release APK on a device/emulator and
  smoke-test (add a device, send a test) — R8 can break reflective code
  paths (serialization) that debug builds wouldn't catch.

## Security notes (read before exporting)

- Tokens are stored **encrypted with the Android Keystore** on the phone and
  never logged.
- **Export files contain device tokens in plain text** (by design, so a
  backup restores on another phone). The app warns before exporting; store
  the file privately and delete it when done. On import, tokens are
  re-encrypted on the target device.
- The clock's HTTPS certificate is self-signed without SANs, so the app uses
  a **trust-all** certificate manager with TLS 1.2 forced (this firmware
  breaks TLS 1.3). Traffic is encrypted but the peer is not authenticated —
  **trusted LANs only**. A plain-HTTP mode (`:8080`) is available per device.

## Project structure

```
app/          Android app (Compose UI in MainActivity.kt, listener service,
              DataStore settings, Keystore token encryption, SSID tracking,
              per-app icon cache, backup/restore)
lametric/     Pure Kotlin/JVM client library for the LaMetric local v2 API
              (models, cookie auth, TLS-1.2/trust-all transport) — no Android deps
docs/screenshots/
```

Key design decisions (also documented in `AGENTS.md` for contributors):

- Local API auth uses a **`Cookie: authorization=<key>:`** header — this
  firmware rejects `Authorization: Bearer` even with a valid key.
- Payload JSON omits nulls (`"icon":null` is rejected with HTTP 400).
- SSID detection uses `NetworkCallback` with `FLAG_INCLUDE_LOCATION_INFO`
  (API 31+) plus a `WifiManager` fallback.
- Renotify repeats are separate clock notifications at the configured
  interval; the previous repeat is dismissed first so they don't stack.

## License

No license is granted for the source code at this time. Screenshots are from
the emulator running this app. Developed as a personal home-automation tool.
