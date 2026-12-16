package app.lanotify.adv.listener

import android.app.Notification
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.lanotify.adv.LanotifyApp
import app.lanotify.adv.data.AppRenotifyConfig
import app.lanotify.adv.data.AppSettings
import app.lanotify.adv.data.LogEntry
import app.lanotify.adv.data.StoredDevice
import app.lanotify.adv.domain.Routing
import app.lanotify.adv.icons.AppIconArt
import app.lanotify.adv.state.ActiveNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Forwards allowlisted app notifications to matching LaMetric devices.
 *
 * Flow per posted notification: parse extras → allowlist/ongoing/summary
 * filters → debounce identical updates → SSID routing → send (with
 * critical-escalation) → log. LaMetric ids are remembered per
 * `StatusBarNotification.key` so updates replace (dismiss old) rather than
 * spam the clock, and removals can dismiss when the setting is enabled.
 *
 * Per-app renotify policies additionally re-send the notification as a fresh
 * clock notification on an interval (dismissing the previous repeat first),
 * either a fixed number of times in total or until the phone notification
 * is removed. Frames remain only the title/body pages of each single send.
 */
class LaMetricNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val app: LanotifyApp get() = application as LanotifyApp

    private val labelCache = ConcurrentHashMap<String, String>()

    override fun onCreate() {
        super.onCreate()
        runCatching { app.ssidTracker.ensureRegistered() }
        Log.i(TAG, "notification listener connected")
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        scope.launch { handlePosted(sbn) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, ranking: RankingMap, reason: Int) {
        val key = sbn.key
        // Stop any renotify loop for this notification first, even if nothing
        // was ever delivered (e.g. it was waiting for a matching SSID).
        val hadRenotifyJob = app.activeState.cancelJob(key)
        val removed = app.activeState.remove(key) ?: return
        // "Cleared or read": user swiped it away (CANCEL*) or opened/read it
        // in the source app (CLICK, or the app cancelling its own seen
        // notification). In those cases the clock copy is always deleted, as
        // it is for any notification with an active renotify loop. Other
        // removal reasons (error, package change, ...) defer to the global
        // dismiss-on-removal setting.
        val clearedOrRead = reason == REASON_CLICK ||
            reason == REASON_CANCEL ||
            reason == REASON_CANCEL_ALL ||
            reason == REASON_APP_CANCEL ||
            reason == REASON_APP_CANCEL_ALL ||
            reason == REASON_ASSISTANT_CANCEL
        scope.launch {
            val settings = app.store.settingsFlow.first()
            val shouldDelete = settings.dismissOnRemoval || hadRenotifyJob || clearedOrRead
            if (!shouldDelete) return@launch
            val devices = app.store.devicesFlow.first().associateBy { it.id }
            val action = when (reason) {
                REASON_CLICK, REASON_APP_CANCEL, REASON_APP_CANCEL_ALL, REASON_ASSISTANT_CANCEL -> "Read"
                REASON_CANCEL, REASON_CANCEL_ALL -> "Cleared"
                else -> "Removed"
            }
            val source = buildString {
                append(removed.sourceLabel.ifBlank { sbn.packageName })
                if (removed.sourcePackage.isNotBlank()) append(" (").append(removed.sourcePackage).append(")")
            }
            removed.lametricIds.forEach { (deviceId, lametricId) ->
                val device = devices[deviceId] ?: return@forEach
                val dismissed = app.deviceSender.dismiss(device, lametricId)
                val message = if (dismissed) {
                    "$action on ${device.name} (id=$lametricId) — $source · ${removed.preview}"
                } else {
                    "Failed to $action ${device.name} (id=$lametricId) — $source · ${removed.preview}"
                }
                Log.i(TAG, message)
                runCatching {
                    app.store.addLog(LogEntry(System.currentTimeMillis(), dismissed, message))
                }
            }
            Log.i(
                TAG,
                "Deleted clock notification for removed ${sbn.packageName} " +
                    "(reason=$reason, renotify=$hadRenotifyJob)",
            )
        }
    }

    private suspend fun handlePosted(sbn: StatusBarNotification) {
        val notification: Notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val settings = app.store.settingsFlow.first()
        if (!Routing.shouldForward(sbn.packageName, settings.selectedPackages, packageName)) return

        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
            )?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        val fingerprint = title + "|" + text

        // Debounce repeated updates of the same notification (e.g. chat apps).
        app.activeState.get(sbn.key)?.let { existing ->
            if (existing.fingerprint == fingerprint &&
                System.currentTimeMillis() - existing.createdAtMillis < DEBOUNCE_MS
            ) {
                return
            }
        }

        app.ssidTracker.refresh()
        val currentSsid = app.ssidTracker.currentSsid.value
        val allDevices = app.store.devicesFlow.first()
        val targets = Routing.targetDevices(
            devices = allDevices,
            packageName = sbn.packageName,
            appDevices = settings.appDevices,
            rawSsid = currentSsid,
            ignoreSsidRouting = settings.ignoreSsidRouting,
        )
        val renotifyConfig = settings.appRenotify[sbn.packageName] ?: AppRenotifyConfig()
        val shouldLoop = Routing.shouldRenotify(renotifyConfig)
        val blinkCount = Routing.blinkCountFor(sbn.packageName, settings.appBlink, settings.blinkCount)
        if (targets.isEmpty()) {
            Log.i(TAG, "no matching device for ${sbn.packageName} (ssid=${currentSsid ?: "unknown"})")
            if (!shouldLoop) return
            // With a renotify policy the loop below keeps trying on its
            // interval, so it can still deliver once a matching network appears.
        }

        // A changed notification restarts its renotify cycle from scratch.
        app.activeState.cancelJob(sbn.key)

        // Replace previous display of this same notification version, if any.
        app.activeState.remove(sbn.key)?.let { previous ->
            previous.lametricIds.forEach { (deviceId, lametricId) ->
                allDevices.firstOrNull { it.id == deviceId }?.let { device ->
                    app.deviceSender.dismiss(device, lametricId)
                }
            }
        }

        val appLabel = appLabelFor(sbn.packageName)
        val frames = Routing.buildFrames(
            appLabel = appLabel,
            title = title,
            text = text,
            includeAppName = settings.includeAppName,
            icon = resolveIcon(settings, sbn.packageName),
        )

        // Persist mode shows the message until dismissed on the clock (cycles=0).
        val persist = Routing.isPersistMode(renotifyConfig)
        val preview = Routing.framesPreview(frames)
        val delivered = ConcurrentHashMap<String, String>()
        for (device in targets) {
            deliverTo(
                device = device,
                settings = settings,
                frames = frames,
                cyclesOverride = if (persist) 0 else null,
                sourceLabel = appLabel,
                sourcePackage = sbn.packageName,
                preview = preview,
                blinkCount = blinkCount,
            )?.let { lametricId ->
                delivered[device.id] = lametricId
            }
        }
        val createdAt = System.currentTimeMillis()
        if (delivered.isNotEmpty() || shouldLoop) {
            app.activeState.put(
                ActiveNotification(
                    key = sbn.key,
                    fingerprint = fingerprint,
                    sourceLabel = appLabel,
                    sourcePackage = sbn.packageName,
                    preview = preview,
                    lametricIds = delivered.toMap(),
                    createdAtMillis = createdAt,
                    renotifyLabel = if (shouldLoop) Routing.renotifySummary(renotifyConfig) else null,
                ),
            )
        }
        if (shouldLoop) {
            startRenotifyLoop(
                key = sbn.key,
                pkg = sbn.packageName,
                fingerprint = fingerprint,
                appLabel = appLabel,
                title = title,
                text = text,
                initialIds = delivered.toMap(),
                initialDelivered = delivered.isNotEmpty(),
                createdAtMillis = createdAt,
            )
        }
    }

    /**
     * Re-sends this notification on the per-app interval until the configured
     * total is reached or the phone notification is removed (which cancels
     * the job). Each repeat dismisses this session's previous clock
     * notification first, so repeats replace rather than stack up in the
     * device queue. Attempts with no matching device are skipped and do not
     * count towards a REPEAT_COUNT total.
     */
    private fun startRenotifyLoop(
        key: String,
        pkg: String,
        fingerprint: String,
        appLabel: String,
        title: String,
        text: String,
        initialIds: Map<String, String>,
        initialDelivered: Boolean,
        createdAtMillis: Long,
    ) {
        app.activeState.cancelJob(key)
        val job = scope.launch {
            var lastIds = initialIds.toMutableMap()
            var sentCount = if (initialDelivered) 1 else 0
            while (isActive) {
                val settingsNow = app.store.settingsFlow.first()
                val config = settingsNow.appRenotify[pkg] ?: AppRenotifyConfig()
                if (!Routing.shouldRenotify(config)) break
                val total = Routing.renotifyTotalLimit(config)
                if (total != null && sentCount >= total) break

                delay(Routing.loopDelaySeconds(config) * 1_000L)
                if (!isActive) break

                // Re-read after the wait: policy/device edits apply immediately.
                val fresh = app.store.settingsFlow.first()
                val freshConfig = fresh.appRenotify[pkg] ?: AppRenotifyConfig()
                if (!Routing.shouldRenotify(freshConfig)) break
                val freshTotal = Routing.renotifyTotalLimit(freshConfig)
                if (freshTotal != null && sentCount >= freshTotal) break

                app.ssidTracker.refresh()
                val devicesNow = app.store.devicesFlow.first()
                val targetsNow = Routing.targetDevices(
                    devices = devicesNow,
                    packageName = pkg,
                    appDevices = fresh.appDevices,
                    rawSsid = app.ssidTracker.currentSsid.value,
                    ignoreSsidRouting = fresh.ignoreSsidRouting,
                )
                if (targetsNow.isEmpty()) continue

                lastIds.forEach { (deviceId, lametricId) ->
                    devicesNow.firstOrNull { it.id == deviceId }?.let { device ->
                        app.deviceSender.dismiss(device, lametricId)
                    }
                }

                val framesNow = Routing.buildFrames(
                    appLabel = appLabel,
                    title = title,
                    text = text,
                    includeAppName = fresh.includeAppName,
                    icon = resolveIcon(fresh, pkg),
                )
                val persistNow = Routing.isPersistMode(freshConfig)
                val nextNumber = sentCount + 1
                val prefix = when {
                    persistNow -> "Persist refresh"
                    freshTotal != null -> "Renotify $nextNumber/$freshTotal"
                    else -> "Renotify $nextNumber"
                }
                val framesPreview = Routing.framesPreview(framesNow)
                val blinkCountNow = Routing.blinkCountFor(pkg, fresh.appBlink, fresh.blinkCount)
                val deliveredNow = mutableMapOf<String, String>()
                for (device in targetsNow) {
                    deliverTo(
                        device = device,
                        settings = fresh,
                        frames = framesNow,
                        logPrefix = prefix,
                        // Silent refresh that keeps the message on the display (cycles=0).
                        cyclesOverride = if (persistNow) 0 else null,
                        silent = persistNow,
                        sourceLabel = appLabel,
                        sourcePackage = pkg,
                        preview = framesPreview,
                        blinkCount = blinkCountNow,
                    )?.let { lametricId ->
                        deliveredNow[device.id] = lametricId
                    }
                }
                if (deliveredNow.isNotEmpty()) {
                    sentCount++
                    lastIds = deliveredNow.toMutableMap()
                    app.activeState.put(
                        ActiveNotification(
                            key = key,
                            fingerprint = fingerprint,
                            sourceLabel = appLabel,
                            sourcePackage = pkg,
                            preview = framesPreview,
                            lametricIds = deliveredNow,
                            createdAtMillis = createdAtMillis,
                            renotifyLabel = Routing.renotifySummary(freshConfig),
                        ),
                    )
                }
            }
        }
        app.activeState.setJob(key, job)
    }

    private suspend fun deliverTo(
        device: StoredDevice,
        settings: AppSettings,
        frames: List<app.lanotify.lametric.Frame>,
        logPrefix: String = "Sent",
        cyclesOverride: Int? = null,
        silent: Boolean = false,
        sourceLabel: String = "",
        sourcePackage: String = "",
        preview: String = "",
        blinkCount: Int = 0,
    ): String? {
        val outcome = app.deviceSender.sendFrames(
            device = device,
            frames = frames,
            settings = settings,
            cyclesOverride = cyclesOverride,
            silent = silent,
        )
        // Log line carries: source app, priority actually used, cycles, audio,
        // and the content posted — plus the device/id.
        val source = buildString {
            if (sourceLabel.isNotBlank()) append(sourceLabel)
            if (sourcePackage.isNotBlank()) {
                if (isNotEmpty()) append(" ").append("($sourcePackage)") else append(sourcePackage)
            }
        }
        val details = buildString {
            outcome.priority?.let { append(it.name.lowercase()) }
            outcome.cycles?.let {
                if (isNotEmpty()) append(" · ")
                append("cycles=").append(it)
            }
            if (silent) {
                if (isNotEmpty()) append(" · ")
                append("silent")
            } else {
                outcome.sound?.let {
                    if (isNotEmpty()) append(" · ")
                    append("sound=").append(it.id)
                }
            }
            if (preview.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(preview)
            }
        }
        val message = if (outcome.success) {
            "$logPrefix to ${device.name} (id=${outcome.lametricId})" +
                (if (source.isNotBlank()) " — $source" else "") +
                (if (details.isNotBlank()) " — $details" else "")
        } else {
            "Failed ${device.name}" +
                (if (source.isNotBlank()) " — $source" else "") +
                ": ${outcome.errorMessage}" +
                (if (details.isNotBlank()) " — $details" else "")
        }
        Log.i(TAG, message)
        runCatching {
            app.store.addLog(LogEntry(System.currentTimeMillis(), outcome.success, message))
        }
        if (outcome.success && !silent && blinkCount > 0) {
            // Fire-and-forget so the slow brightness blink does not delay the
            // delivery flow or other devices; DeviceSender serializes blinks
            // per clock and restores the original brightness/mode.
            scope.launch {
                val blinkedOk = app.deviceSender.blink(device, blinkCount)
                if (!blinkedOk) Log.i(TAG, "Blink alert failed on ${device.name} (count=$blinkCount)")
            }
        }
        return if (outcome.success) outcome.lametricId else null
    }

    /**
     * Resolves the LaMetric icon for [pkg]: a gallery id, or the app's own
     * Android icon converted to 8x8 pixel art when the per-app choice is
     * `Routing.APP_ICON_SENTINEL`. Generated art is cached in settings
     * (`appIconArt`) so it is only computed once (until "Refresh app icon").
     */
    private suspend fun resolveIcon(settings: AppSettings, pkg: String): String {
        val choice = Routing.effectiveIcon(pkg, settings.appIcons, settings.defaultIcon)
        if (!Routing.isAppIconChoice(choice)) return choice
        settings.appIconArt[pkg]?.takeIf { it.isNotBlank() }?.let { return it }
        val generated = AppIconArt.generate(applicationContext, pkg)
        val fallback = settings.defaultIcon.takeUnless { Routing.isAppIconChoice(it) }.orEmpty()
        if (generated == null) return fallback
        runCatching {
            app.store.updateSettings { s -> s.copy(appIconArt = s.appIconArt + (pkg to generated)) }
        }
        return generated
    }

    private fun appLabelFor(pkg: String): String {
        labelCache[pkg]?.let { return it }
        val label = try {
            val pm = packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) pkg.substringAfterLast('.') else pkg
        } catch (e: Exception) {
            pkg.substringAfterLast('.')
        }
        labelCache[pkg] = label
        return label
    }

    private companion object {
        const val TAG = "LaMetricNotify"
        const val DEBOUNCE_MS = 10_000L
    }
}
