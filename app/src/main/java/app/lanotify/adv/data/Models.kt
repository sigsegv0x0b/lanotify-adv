package app.lanotify.adv.data

import kotlinx.serialization.Serializable
import java.util.UUID

/** One configured LaMetric device, as persisted. Token is stored encrypted only. */
@Serializable
data class StoredDevice(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: Int = 4343,
    /** Transport enum name: HTTPS_TLS12_TRUST_ALL or HTTP. */
    val transport: String = "HTTPS_TLS12_TRUST_ALL",
    val tokenEncrypted: String = "",
    val ssids: List<String> = emptyList(),
    val enabled: Boolean = true,
)

enum class PriorityMode { AUTO, INFO_ONLY, CRITICAL_ONLY }

enum class RenotifyMode {
    OFF,
    REPEAT_COUNT,

    /** Re-alerts on the interval until the phone notification is cleared/read. */
    UNTIL_CLEARED,

    /**
     * Keeps the message on the clock display until the phone notification is
     * cleared/read: cycles=0 ("until dismissed") plus a silent refresh before
     * the device's ~2 minute notification expiry. Alerts once on arrival.
     */
    PERSIST_UNTIL_CLEARED,
}

/**
 * Per-app renotify policy: how many times a notification is (re)sent to the
 * clock and how long to wait between sends. `REPEAT_COUNT` sends [count]
 * times in total (including the first); `UNTIL_CLEARED` keeps sending every
 * [intervalSeconds] until the phone notification is removed.
 */
@Serializable
data class AppRenotifyConfig(
    val mode: String = RenotifyMode.OFF.name,
    val count: Int = 3,
    val intervalSeconds: Int = 60,
) {
    val modeEnum: RenotifyMode
        get() = runCatching { RenotifyMode.valueOf(mode) }.getOrDefault(RenotifyMode.OFF)
}

@Serializable
data class AppSettings(
    val selectedPackages: List<String> = emptyList(),
    /**
     * Per-package LaMetric icon overrides (package -> icon id or the
     * [app.lanotify.adv.domain.Routing.APP_ICON_SENTINEL] pixel-art marker).
     * Absent = use [defaultIcon].
     */
    val appIcons: Map<String, String> = emptyMap(),
    /** Cached generated pixel-art data URIs for apps using the "APP_ICON" choice. */
    val appIconArt: Map<String, String> = emptyMap(),
    /** Per-package renotify policies. Absent = notify once (no repeats). */
    val appRenotify: Map<String, AppRenotifyConfig> = emptyMap(),
    /** Global blink-alert count per notification (0 = off). */
    val blinkCount: Int = 3,
    /** Per-package blink overrides: 0 = off, N = blinks. Absent = use [blinkCount]. */
    val appBlink: Map<String, Int> = emptyMap(),
    /**
     * Per-package device restriction: package -> allowed device ids.
     * Absent = all enabled devices (default); a present list limits the app
     * to those device ids (still subject to device enabled + SSID routing).
     */
    val appDevices: Map<String, List<String>> = emptyMap(),
    val priorityMode: String = PriorityMode.AUTO.name,
    val defaultIcon: String = "i555",
    val soundId: String = "notification",
    val soundRepeat: Int = 1,
    val cycles: Int = 2,
    val includeAppName: Boolean = true,
    val dismissOnRemoval: Boolean = false,
    /** Debug/emulator aid: forward regardless of current SSID (still allowlisted apps only). */
    val ignoreSsidRouting: Boolean = false,
) {
    val priorityModeEnum: PriorityMode
        get() = runCatching { PriorityMode.valueOf(priorityMode) }.getOrDefault(PriorityMode.AUTO)
}

@Serializable
data class LogEntry(
    val timestampMillis: Long,
    val success: Boolean,
    val message: String,
)
