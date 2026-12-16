package app.lanotify.adv.domain

import app.lanotify.adv.data.AppRenotifyConfig
import app.lanotify.adv.data.PriorityMode
import app.lanotify.adv.data.RenotifyMode
import app.lanotify.adv.data.StoredDevice
import app.lanotify.lametric.Frame
import app.lanotify.lametric.Priority

/**
 * Pure routing/formatting logic (no Android APIs) so it can be unit-tested
 * on the JVM. The notification listener, SSID tracker and UI all funnel
 * through these functions.
 */
object Routing {

    const val MAX_FRAME_TEXT = 200
    const val MAX_PRIMARY_TEXT = 120

    /**
     * Normalizes an SSID string as reported by Android (surrounded by quotes,
     * or `<unknown ssid>` when permission/location is missing) to null/SSID.
     */
    fun normalizeSsid(raw: String?): String? {
        val trimmed = raw?.trim()?.removeSurrounding("\"")?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("<unknown ssid>", ignoreCase = true)) return null
        return trimmed
    }

    /** Enabled devices allowed to receive on the network identified by [rawSsid]. */
    fun matchingDevices(
        devices: List<StoredDevice>,
        rawSsid: String?,
        ignoreSsidRouting: Boolean,
    ): List<StoredDevice> {
        val enabled = devices.filter { it.enabled }
        if (ignoreSsidRouting) return enabled
        val ssid = normalizeSsid(rawSsid) ?: return emptyList()
        return enabled.filter { device -> device.ssids.any { normalizeSsid(it) == ssid } }
    }

    /**
     * Final targets for an app's notification: the per-app device selection
     * (absent = all devices), restricted to enabled devices whose SSID list
     * matches the current network.
     */
    fun targetDevices(
        devices: List<StoredDevice>,
        packageName: String,
        appDevices: Map<String, List<String>>,
        rawSsid: String?,
        ignoreSsidRouting: Boolean,
    ): List<StoredDevice> {
        val selectedIds = appDevices[packageName]
        val candidates = if (selectedIds == null) {
            devices
        } else {
            val ids = selectedIds.toSet()
            devices.filter { it.id in ids }
        }
        return matchingDevices(candidates, rawSsid, ignoreSsidRouting)
    }

    /** Human summary of an app's device restriction for list rows. */
    fun devicesSummary(selection: List<String>?, devices: List<StoredDevice>): String {
        if (selection == null) return "All"
        val names = devices.filter { it.id in selection }.map { it.name }
        return names.joinToString().ifBlank { "None" }
    }

    /** Forward only allowlisted, third-party packages. Empty allowlist forwards nothing. */
    fun shouldForward(packageName: String, selectedPackages: Collection<String>, ownPackage: String): Boolean =
        packageName != ownPackage && packageName in selectedPackages

    /**
     * Builds LaMetric frames: primary line is "App: Title" (or just the title),
     * body is a second frame. The configured [icon] goes on the first frame.
     */
    fun buildFrames(
        appLabel: String,
        title: String,
        text: String,
        includeAppName: Boolean,
        icon: String,
    ): List<Frame> {
        val primary = when {
            includeAppName && appLabel.isNotBlank() && title.isNotBlank() -> "$appLabel: $title"
            includeAppName && title.isBlank() -> appLabel
            else -> title
        }.trim()

        val frames = mutableListOf<Frame>()
        if (primary.isNotEmpty()) {
            frames += Frame(text = truncate(primary, MAX_PRIMARY_TEXT), icon = icon.ifBlank { null })
        }
        val body = text.trim()
        if (body.isNotEmpty() && body != primary) {
            frames += Frame(text = truncate(body, MAX_FRAME_TEXT))
        }
        if (frames.isEmpty()) {
            frames += Frame(text = truncate(appLabel.ifBlank { "Notification" }, MAX_PRIMARY_TEXT), icon = icon.ifBlank { null })
        }
        return frames
    }

    /** Special icon choice: use the source app's own Android icon converted to 8x8 pixel art. */
    const val APP_ICON_SENTINEL = "APP_ICON"

    fun isAppIconChoice(icon: String?): Boolean = icon?.trim() == APP_ICON_SENTINEL

    /** Icon for a package: per-app override if set (non-blank), else the global default. */
    fun effectiveIcon(packageName: String, appIcons: Map<String, String>, defaultIcon: String): String =
        appIcons[packageName]?.trim()?.ifBlank { null } ?: defaultIcon

    /**
     * Total sends for a renotify config including the first one.
     * null = unlimited (until cleared). OFF is exactly 1 (no repeats).
     */
    fun renotifyTotalLimit(config: AppRenotifyConfig): Int? = when (config.modeEnum) {
        RenotifyMode.OFF -> 1
        RenotifyMode.REPEAT_COUNT -> config.count.coerceAtLeast(1)
        RenotifyMode.UNTIL_CLEARED, RenotifyMode.PERSIST_UNTIL_CLEARED -> null
    }

    fun shouldRenotify(config: AppRenotifyConfig): Boolean =
        renotifyTotalLimit(config).let { it == null || it > 1 }

    fun isPersistMode(config: AppRenotifyConfig): Boolean =
        config.modeEnum == RenotifyMode.PERSIST_UNTIL_CLEARED

    /** Refresh interval for persist mode — safely under the device's ~2 minute notification expiry. */
    const val PERSIST_REFRESH_SECONDS = 90

    /** How long the loop waits before the next refresh/send for this config. */
    fun loopDelaySeconds(config: AppRenotifyConfig): Int = when (config.modeEnum) {
        RenotifyMode.PERSIST_UNTIL_CLEARED -> PERSIST_REFRESH_SECONDS
        else -> config.intervalSeconds.coerceIn(1, 86_400)
    }

    fun formatInterval(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        return if (s < 60) "${s}s" else if (s % 60 == 0) "${s / 60}m" else "${s}s"
    }

    fun renotifySummary(config: AppRenotifyConfig?): String {
        val cfg = config ?: return "Off"
        return when (cfg.modeEnum) {
            RenotifyMode.OFF -> "Off"
            RenotifyMode.REPEAT_COUNT ->
                "${cfg.count.coerceAtLeast(1)}× every ${formatInterval(cfg.intervalSeconds)}"
            RenotifyMode.UNTIL_CLEARED ->
                "Until cleared · every ${formatInterval(cfg.intervalSeconds)}"
            RenotifyMode.PERSIST_UNTIL_CLEARED ->
                "Persist until cleared/read"
        }
    }

    /** Blink-alert visual parameters: dim then full brightness (manual mode during flash). */
    const val BLINK_DIM_PERCENT = 2
    const val BLINK_BRIGHT_PERCENT = 100
    const val BLINK_STEP_MS = 500L
    const val MAX_BLINKS = 10

    /** Effective blink count for an app: per-app override if present, else global (0 = off). */
    fun blinkCountFor(packageName: String, appBlink: Map<String, Int>, globalCount: Int): Int =
        (appBlink[packageName] ?: globalCount).coerceIn(0, MAX_BLINKS)

    fun blinkSummary(override: Int?, globalCount: Int): String = when {
        override == null -> if (globalCount <= 0) "Off (global)" else "Use global (${globalCount.coerceAtMost(MAX_BLINKS)}×)"
        override <= 0 -> "Off"
        else -> "${override.coerceAtMost(MAX_BLINKS)}×"
    }

    /** First-attempt priority for a mode; AUTO starts at INFO and escalates on rejection. */
    fun initialPriority(mode: PriorityMode): Priority = when (mode) {
        PriorityMode.CRITICAL_ONLY -> Priority.CRITICAL
        PriorityMode.AUTO, PriorityMode.INFO_ONLY -> Priority.INFO
    }

    /** Whether a CriticalOnly rejection should be retried as CRITICAL. */
    fun shouldEscalate(mode: PriorityMode): Boolean = mode == PriorityMode.AUTO

    fun truncate(value: String, max: Int): String =
        if (value.length <= max) value else value.take((max - 3).coerceAtLeast(1)) + "..."

    /** One-line summary of what is posted to the clock, for the activity log. */
    fun framesPreview(frames: List<Frame>, max: Int = 90): String {
        val joined = frames.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString(" — ")
        return truncate(joined.ifBlank { "(no text)" }, max)
    }
}
