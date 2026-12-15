package app.lanotify.adv.send

import app.lanotify.adv.data.AppSettings
import app.lanotify.adv.data.StoredDevice
import app.lanotify.adv.data.TokenCipher
import app.lanotify.adv.domain.Routing
import app.lanotify.lametric.DeviceConfig
import app.lanotify.lametric.Frame
import app.lanotify.lametric.LaMetricClient
import app.lanotify.lametric.LaMetricException
import app.lanotify.lametric.NotificationRequest
import app.lanotify.lametric.Priority
import app.lanotify.lametric.Sound
import app.lanotify.lametric.Transport
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

data class SendOutcome(
    val success: Boolean,
    val deviceName: String,
    val lametricId: String? = null,
    val errorMessage: String? = null,
    /** Priority actually used for the accepted (or last attempted) send. */
    val priority: Priority? = null,
    val cycles: Int? = null,
    /** Sound sent; null when silent. */
    val sound: Sound? = null,
)

/** Translates stored devices/settings into [LaMetricClient] calls. */
class DeviceSender(
    private val tokenCipher: TokenCipher,
    private val client: LaMetricClient = LaMetricClient(),
) {

    fun deviceConfig(device: StoredDevice): DeviceConfig? {
        val token = tokenCipher.decrypt(device.tokenEncrypted) ?: return null
        val transport = runCatching { Transport.valueOf(device.transport) }
            .getOrDefault(Transport.HTTPS_TLS12_TRUST_ALL)
        return DeviceConfig(host = device.host, port = device.port, transport = transport, token = token)
    }

    /** Sends already-built frames, applying the priority/escalation policy. */
    suspend fun sendFrames(
        device: StoredDevice,
        frames: List<Frame>,
        settings: AppSettings,
        /** Overrides the global cycles setting (persist mode uses 0 = until dismissed). */
        cyclesOverride: Int? = null,
        /** Suppresses the sound (silent persist refreshes). */
        silent: Boolean = false,
    ): SendOutcome {
        val config = deviceConfig(device)
            ?: return SendOutcome(false, device.name, errorMessage = "stored token cannot be decrypted")
        val sound = if (silent) {
            null
        } else {
            settings.soundId.trim().ifBlank { null }?.let { Sound(it, settings.soundRepeat.coerceAtLeast(1)) }
        }
        val mode = settings.priorityModeEnum
        val cyclesValue = (cyclesOverride ?: settings.cycles).coerceIn(0, 99)

        fun request(priority: Priority) = NotificationRequest.of(
            frames = frames,
            priority = priority,
            cycles = cyclesValue,
            sound = sound,
        )

        fun ok(id: String, priority: Priority) = SendOutcome(
            success = true,
            deviceName = device.name,
            lametricId = id,
            priority = priority,
            cycles = cyclesValue,
            sound = sound,
        )

        fun fail(message: String, priority: Priority?) = SendOutcome(
            success = false,
            deviceName = device.name,
            errorMessage = message,
            priority = priority,
            cycles = cyclesValue,
            sound = sound,
        )

        val initialPriority = Routing.initialPriority(mode)
        return try {
            val id = client.sendNotification(config, request(initialPriority))
            ok(id, initialPriority)
        } catch (e: LaMetricException.CriticalOnly) {
            if (!Routing.shouldEscalate(mode)) {
                fail("device is screensaver-only (critical required)", initialPriority)
            } else {
                try {
                    val id = client.sendNotification(config, request(Priority.CRITICAL))
                    ok(id, Priority.CRITICAL)
                } catch (retryError: Exception) {
                    fail(describe(retryError), Priority.CRITICAL)
                }
            }
        } catch (e: Exception) {
            fail(describe(e), initialPriority)
        }
    }

    /** "Send test notification" action from the device list: direct, bypasses SSID routing. */
    suspend fun sendTest(device: StoredDevice, settings: AppSettings): SendOutcome =
        sendFrames(
            device = device,
            frames = listOf(Frame("LANotify Adv test notification", icon = settings.defaultIcon.ifBlank { null })),
            settings = settings,
        )

    /** Per-device locks so overlapping blinks on the same clock don't interleave. */
    private val blinkLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * Blinks the clock display [count] times (dim 2% -> 100% in manual mode)
     * and restores the device's original brightness and mode afterwards.
     * Returns false if the device/token is unavailable or the blink failed.
     */
    suspend fun blink(device: StoredDevice, count: Int): Boolean {
        if (count <= 0) return false
        val config = deviceConfig(device) ?: return false
        val lock = blinkLocks.computeIfAbsent("${config.host}:${config.port}") { Mutex() }
        return lock.withLock {
            try {
                client.blinkDisplay(
                    device = config,
                    count = count.coerceAtMost(Routing.MAX_BLINKS),
                    dimPercent = Routing.BLINK_DIM_PERCENT,
                    brightPercent = Routing.BLINK_BRIGHT_PERCENT,
                    stepMillis = Routing.BLINK_STEP_MS,
                )
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun dismiss(device: StoredDevice, lametricId: String): Boolean {
        val config = deviceConfig(device) ?: return false
        return try {
            client.dismissNotification(config, lametricId)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun describe(error: Throwable): String = when (error) {
        is LaMetricException.Unreachable -> "unreachable (${deviceHostHint(error)})"
        is LaMetricException.AuthRequired -> "authentication failed"
        is LaMetricException.CriticalOnly -> "device requires critical priority"
        is LaMetricException.HttpError -> "HTTP ${error.status}: ${error.body.lineSequence().firstOrNull()?.take(160).orEmpty()}"
        is LaMetricException.Parse -> "unexpected response"
        else -> error.message ?: error.javaClass.simpleName
    }

    private fun deviceHostHint(error: LaMetricException.Unreachable): String =
        error.message?.substringAfter("unreachable: ")?.take(120) ?: "network error"
}
