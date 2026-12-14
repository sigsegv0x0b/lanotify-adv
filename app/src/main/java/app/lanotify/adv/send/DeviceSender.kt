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

data class SendOutcome(
    val success: Boolean,
    val deviceName: String,
    val lametricId: String? = null,
    val errorMessage: String? = null,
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

        fun request(priority: Priority) = NotificationRequest.of(
            frames = frames,
            priority = priority,
            cycles = (cyclesOverride ?: settings.cycles).coerceIn(0, 99),
            sound = sound,
        )

        return try {
            val id = client.sendNotification(config, request(Routing.initialPriority(mode)))
            SendOutcome(true, device.name, lametricId = id)
        } catch (e: LaMetricException.CriticalOnly) {
            if (!Routing.shouldEscalate(mode)) {
                SendOutcome(false, device.name, errorMessage = "device is screensaver-only (critical required)")
            } else {
                try {
                    val id = client.sendNotification(config, request(Priority.CRITICAL))
                    SendOutcome(true, device.name, lametricId = id)
                } catch (retryError: Exception) {
                    SendOutcome(false, device.name, errorMessage = describe(retryError))
                }
            }
        } catch (e: Exception) {
            SendOutcome(false, device.name, errorMessage = describe(e))
        }
    }

    /** "Send test notification" action from the device list: direct, bypasses SSID routing. */
    suspend fun sendTest(device: StoredDevice, settings: AppSettings): SendOutcome =
        sendFrames(
            device = device,
            frames = listOf(Frame("LANotify Adv test notification", icon = settings.defaultIcon.ifBlank { null })),
            settings = settings,
        )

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
