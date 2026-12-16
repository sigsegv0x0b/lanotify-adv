# AGENTS.md — working on LANotify Adv

Instructions for AI agents (and humans) modifying this repo. Read this before
building, testing, or releasing.

## What this is

LANotify Adv forwards selected Android app notifications to LaMetric Time
clocks on the LAN, routed by Wi-Fi SSID, via a `NotificationListenerService`.
Two Gradle modules:

- **`:lametric`** — pure Kotlin/JVM client for the LaMetric local v2 API.
  No Android dependencies. Keep it that way.
- **`:app`** — Android app (Compose). Almost all UI lives in
  `app/src/main/java/app/lanotify/adv/MainActivity.kt` (single-activity,
  sealed `Screen` navigation). Supporting files:
  - `listener/LaMetricNotificationListenerService.kt` — forwarding + renotify loops
  - `state/ActiveState.kt` — in-memory registry of active forwarded notifications
    + renotify jobs (fed by the listener, shown/cleared by the Active tab)
  - `domain/Routing.kt` — **pure** routing/formatting/renotify logic (unit-tested)
  - `data/Store.kt` — DataStore persistence (devices, settings, log)
  - `data/TokenCipher.kt` — Android Keystore AES-GCM token encryption
  - `data/SettingsTransfer.kt` — JSON backup/restore format (pure, tested)
  - `wifi/SsidTracker.kt` — SSID tracking
  - `send/DeviceSender.kt` — stored-device → `LaMetricClient` translation + priority escalation
  - `icons/IconCache.kt` / `IconUrls.kt` — LaMetric icon preview fetch + disk cache
  - `icons/PixArt.kt` / `AppIconArt.kt` — pure 8×8 downsampler + Android app
    icon → PNG data-URI generator (for the per-app "App icon" icon choice)
  - `battery/BatteryExemption.kt` — ignore-battery-optimizations request

## Build environment (this machine — Slava's Mac)

Hard requirements; agent shells do **not** persist env vars between calls, so
prefix every command:

```bash
export JAVA_HOME=/Users/slava/Library/Java/JavaVirtualMachines/jdk-17.0.21.1+2/Contents/Home
export ANDROID_HOME=/Users/slava/Library/Android/sdk
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$JAVA_HOME/bin:$PATH
```

- **JDK 17 is mandatory.** The default `java` is JDK 25 (MacPorts); AGP fails
  on it ("Unsupported class file major version"). Don't "fix" builds by
  upgrading past the proven stack without testing: **Gradle 8.9 + AGP 8.7.3 +
  Kotlin 2.0.21 + Compose BOM 2024.12.01, compile/target SDK 35, minSdk 26**.
- `adb`/`emulator`/`gradle` are not on PATH (paths above). Generate wrappers
  with the cached Gradle dist in `~/.gradle/wrapper/dists/` if needed; after
  that always use `./gradlew`.
- AVD: `Pixel_8_API_35` (only AVD). Intel Mac → x86_64 images only.

Common commands:

```bash
./gradlew :lametric:test :app:testDebugUnitTest   # unit tests
./gradlew :app:lintDebug                          # lint (errors fail)
./gradlew :app:assembleDebug                      # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease                    # app/build/outputs/apk/release/app-release.apk (signed)
```

Long builds may be moved to the background by the harness — don't poll;
wait for the completion notification.

## Test devices — emulator only by default

- **Always test on the emulator** (`Pixel_8_API_35`, below).
- **Never use the physical S25 Ultra for testing unless the user explicitly
  says “check on the phone”** in that request. It is reachable over wireless
  adb at **`192.168.10.190:38359`** (before installing there, check the
  installed variant/signature: a debug/release mismatch requires uninstalling
  and wipes data; prefer `adb install -r` only if the same key signed it).

## Emulator (detached — important)

Launch **detached** so it survives shell-session cleanup:

```bash
nohup $ANDROID_HOME/emulator/emulator -avd Pixel_8_API_35 -no-snapshot \
  -no-audio -no-boot-anim -gpu swiftshader_indirect \
  > /tmp/lanotify-emulator.log 2>&1 < /dev/null &
# verify: ps -o pid,ppid,command -p <pid>  → PPID must be 1
adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed)" = "1" ]; do sleep 3; done
```

- `-no-snapshot`: cold boot (~35–60 s), avoids "snapshot operation pending"
  fatals after a kill; userdata (installed apps/data) persists.
- Debug ↔ release APKs have different signatures: switching variants on the
  emulator requires `adb uninstall app.lanotify.adv` first (data wiped,
  including Keystore keys — tokens must be re-entered).
- Same-signature updates (`install -r`) preserve data.

UI automation notes (learned the hard way):

- Get tap targets from `adb shell uiautomator dump` bounds **every time** —
  layouts shift; don't reuse stale coordinates blindly.
- `adb shell input text` drops characters on long strings (a 76-char token
  arrived as 57). Type long values in ≤25-char chunks with sleeps, and
  verify masked-field length in the dump.
- Post a test notification: `adb shell cmd notification post -t Title tag "body"`
  (package `com.android.shell`). Remove one with
  `adb shell cmd notification snooze --for 3600000 '0|com.android.shell|2020|<tag>|2000'`.
- Screenshots: `adb exec-out screencap -p > file.png`. Verify the image
  actually shows what you intended before using it (e.g. in the README).

## Signing & secrets — never commit

- `keystore.properties` and `lanotify-release.keystore` (project root) are
  gitignored (`*.keystore`, `*.jks`, `keystore.properties`, `local.properties`).
  **Never print keystore passwords**, never commit them, never paste them
  into issues/PRs. Generate passwords into files via shell variables only.
- Back up the keystore + properties outside the repo; losing them means
  installed copies can never be updated in place.
- Verify releases: `$ANDROID_HOME/build-tools/35.0.0/apksigner verify --verbose --print-certs <apk>`
- Device tokens: encrypted at rest (Keystore). The **only** plaintext-token
  surface is the user-initiated export file (with an in-app warning). Never
  hard-code a real token/IP in source or tests; the live-device test reads
  its token from env (`LAMETRIC_TOKEN`, see `LiveDeviceTest`).

## Invariants / quirks — do not regress

1. **Auth is a cookie**, `Cookie: authorization=<hex-key>:` — this firmware
   rejects `Authorization: Bearer` even with a valid key (both `:8080` HTTP
   and `:4343` HTTPS).
2. **TLS 1.2 is forced** (ConnectionSpec restricted to `TLS_1_2`) with a
   trust-all manager + permissive hostname verifier: the device negotiates
   broken TLS 1.3 and ships a self-signed cert with no SANs. Intentional,
   LAN-only tradeoff — don't "fix" it to default verification.
3. **JSON nulls are omitted** (`explicitNulls = false` in the library):
   `"icon":null` on icon-less frames is rejected (HTTP 400).
4. **Screensaver escalation:** `CriticalOnly` errors (screensaver showing)
   auto-retry as `critical` in AUTO priority mode. Detection is by error
   body text — keep the mapping + tests.
5. **SSID reads:** `NetworkCallback` must be created with
   `FLAG_INCLUDE_LOCATION_INFO` (API 31+) or SSID/BSSID come back redacted;
   `WifiManager` configured-networks/scan fallback covers other cases.
   Requires `ACCESS_FINE_LOCATION` (+ `ACCESS_COARSE_LOCATION` in manifest).
6. **Frames ≠ notifications.** Frames are pages of one clock notification;
   each phone alert is a separate POST. Renotify repeats are separate POSTs
   (previous repeat dismissed first). Don't merge apps into one payload.
   **Persist mode** (`PERSIST_UNTIL_CLEARED`) sends `cycles: 0` and a *silent*
   refresh every `Routing.PERSIST_REFRESH_SECONDS` (90 s) because the device
   expires notifications ~2 min after creation even with `cycles: 0`
   (measured; expiry applies to the queued entry — the display shows the
   cycles=0 message until dismissed/expired).
7. **Delete on clear/read:** removal reasons Click/Cancel/AppCancel/
   AssistantCancel always delete the clock copy; other reasons defer to the
   global setting; an active renotify loop always deletes. Debounce
   identical updates by `sbn.key` fingerprint.
8. **Icon previews** come from
   `https://developer.lametric.com/content/apps/icon_thumbs/{numericId}_icon_thumb_sm.png`;
   cache order is memory → disk (`cacheDir/lametric-icons/`) → network,
   failures are not cached.
9. **Backup format:** `format = "lanotify-adv-settings"`, bump
   `SettingsTransfer.CURRENT_VERSION` for breaking changes and keep `parse`
   accepting older versions. Import = atomic replace-all (confirm first).
10. **Blink alert:** `LaMetricClient.blinkDisplay` reads the clock's current
    `display.brightness`/`brightness_mode`, flashes dim (`Routing.BLINK_DIM_PERCENT`
    = 2) → bright (100) `count` times in **manual** mode (auto mode's ambient
    sensor can swallow the flash), then restores the original brightness and
    mode in `NonCancellable` finally with one retry. Fired async after a
    successful non-silent delivery (persist refreshes skip it); count is
    `Routing.blinkCountFor(pkg, appBlink, globalBlinkCount)`. Per-clock
    blinks are serialized via `DeviceSender.blink` mutexes. Do not leave the
    clock stuck in manual/dim state on failure.
11. **Per-app Test button:** in `AppDetailScreen` — sends a sample using the
    screen's currently selected icon/blink values via `sendAppTest` to
    SSID-matching devices, logs it, and blinks if enabled.
12. **App icon pixel art:** per-app `appIcons[pkg] = Routing.APP_ICON_SENTINEL`
    (`"APP_ICON"`) means convert the app's own Android icon. `AppIconArt.generate`
    renders 64×64 (opaque black backdrop), `PixArt.downsample` box-averages to
    8×8 with saturation/contrast boost, encodes PNG as `data:image/png;base64,…`.
    Cache the result in `AppSettings.appIconArt[pkg]` (generated once; listener
    or `sendAppTest` generates on miss; UI "Refresh app icon" forces regen).
    `LaMetricIconPreview` renders both gallery codes and data URIs.
13. **Per-app devices:** `AppSettings.appDevices` maps package → allowed
    device ids (absent = all enabled devices; present empty list = none).
    Final target list is `Routing.targetDevices(devices, pkg, appDevices, rawSsid,
    ignoreSsidRouting)` — applies per-app selection + device enabled + SSID
    match. Used by the listener, renotify/persist loop, and `sendAppTest`
    (which honors the screen's unsaved selection by overriding the map).
    `AppDetailScreen` UI: "All enabled devices" vs "Only selected devices"
    (checkbox rows, entire row clickable) and blocks saving zero selected.
14. **Activity log:** `LogEntry` lines must include the posted content
    (`Routing.framesPreview`), source app (label + package), priority actually
    used (`SendOutcome.priority`), cycles and sound (or `silent`). Clear/read
    deletions are logged from the listener and from the Active tab's manual
    Clear / Clear all (which also cancel the renotify job via `ActiveState`).
    The log is capped at 100 entries; Clear log is in the Home top bar.

## Testing

- Pure logic (routing, renotify limits/summary, icon URLs, settings
  transfer) belongs in `Routing`/`SettingsTransfer`/`IconUrls` with JVM
  unit tests in `app/src/test` / `lametric/src/test` — keep Android APIs out
  of those classes so tests stay fast.
- `:lametric` has MockWebServer tests (cookie header, payload, error mapping).
- Live-device test is env-gated (`LAMETRIC_LIVE=1`, token via env only).
- **Release-build verification is mandatory** after R8 changes: install the
  release APK on the emulator, add a device, send a Test notification
  (exercises serialization + networking + Keystore), and confirm it lands.
- From the Mac, LAN calls must use `/usr/bin/curl` and `/usr/bin/python3` —
  MacPorts variants are blocked from the local network by macOS.

## Releasing

1. Bump `versionCode`/`versionName` in `app/build.gradle.kts` (`defaultConfig`).
2. `./gradlew :lametric:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease`
3. `apksigner verify` the release APK; smoke-test it on the emulator.
4. `git add` (check `git status` — no keystores/properties/build outputs),
   commit, push.
5. `gh release create v<version> --title … --notes … app-debug.apk app-release.apk`
   (attach **both** APKs).
6. **Copy the release APK to Sonia's home dir** (she isn't the build owner, so
   the home is not writable by Slava; passwordless `sudo` is available):
   ```bash
   sudo -n install -m 644 -o sonia -g staff \
     app/build/outputs/apk/release/app-release.apk \
     /Users/sonia/lanotify-adv-<version>-release.apk
   ```
   Do this every time a release APK is built (not just on tagged releases).

## Style

- Kotlin + Jetpack Compose, single-activity. New screens = new `Screen`
  branches + composables in `MainActivity.kt` (match existing patterns:
  `SectionCard`, hoisted state where back-navigation must preserve it).
- Keep comments concise and factual; no long chain-of-thought in code.
- Prefer adding pure functions + tests over Android-coupled logic.
