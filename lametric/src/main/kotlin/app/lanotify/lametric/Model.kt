package app.lanotify.lametric

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Notification priority as accepted by the device API (lowercase on the wire). */
enum class Priority {
    @SerialName("info") INFO,
    @SerialName("warning") WARNING,
    @SerialName("critical") CRITICAL,
}

/** One display frame. [icon] is an icon id from the LaMetric gallery, e.g. "i555". */
@Serializable
data class Frame(
    val text: String,
    val icon: String? = null,
)

@Serializable
data class Sound(
    val id: String,
    val repeat: Int = 1,
)

/** Body sent to `POST /api/v2/device/notifications`. */
@Serializable
data class NotificationRequest(
    val priority: Priority = Priority.INFO,
    val model: Model,
    @SerialName("expiration_date") val expirationDate: String? = null,
) {
    @Serializable
    data class Model(
        val frames: List<Frame>,
        /** 0 = stay on the display until dismissed. */
        val cycles: Int = 2,
        val sound: Sound? = Sound("notification", 1),
    )

    companion object {
        fun of(
            frames: List<Frame>,
            priority: Priority = Priority.INFO,
            cycles: Int = 2,
            sound: Sound? = Sound("notification", 1),
        ): NotificationRequest = NotificationRequest(
            priority = priority,
            model = NotificationRequest.Model(frames = frames, cycles = cycles, sound = sound),
        )
    }
}

/** Minimal parsed view of `GET /api/v2/device`. */
/** Display state reported by `GET /api/v2/device`. */
@Serializable
data class DisplayState(
    val brightness: Int? = null,
    @SerialName("brightness_mode") val brightnessMode: String? = null,
)

/** Body for `PUT /api/v2/device/display` (null fields are omitted on the wire). */
@Serializable
data class DisplayUpdate(
    val brightness: Int? = null,
    @SerialName("brightness_mode") val brightnessMode: String? = null,
)

@Serializable
data class DeviceInfo(
    val id: String? = null,
    val name: String? = null,
    val model: String? = null,
    @SerialName("os_version") val osVersion: String? = null,
    val display: DisplayState? = null,
)
