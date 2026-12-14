package app.lanotify.lametric

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun `payload shape matches device API`() {
        val request = NotificationRequest.of(
            frames = listOf(Frame("Telegram: hi", icon = "i555"), Frame("body text")),
            priority = Priority.INFO,
            cycles = 2,
            sound = Sound("notification", 1),
        )
        val body = json.encodeToString(NotificationRequest.serializer(), request)
        assertTrue(body.contains("\"priority\":\"info\""))
        assertTrue(body.contains("\"text\":\"Telegram: hi\""))
        assertTrue(body.contains("\"icon\":\"i555\""))
        assertTrue(body.contains("\"cycles\":2"))
        assertTrue(body.contains("\"sound\":{\"id\":\"notification\",\"repeat\":1}"))
    }

    @Test
    fun `null fields are omitted not encoded as null`() {
        // The firmware rejects "icon":null on frames without an icon (HTTP 400).
        val clientJson = kotlinx.serialization.json.Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
        val request = NotificationRequest.of(
            frames = listOf(Frame("with icon", icon = "i555"), Frame("without icon")),
        )
        val body = clientJson.encodeToString(NotificationRequest.serializer(), request)
        assertFalse("body must not contain nulls: $body", body.contains("null"))
        assertTrue(body.contains("\"icon\":\"i555\""))
    }

    @Test
    fun `priority wire names are lowercase`() {
        val critical = json.encodeToString(
            NotificationRequest.serializer(),
            NotificationRequest.of(frames = listOf(Frame("x")), priority = Priority.CRITICAL),
        )
        val warning = json.encodeToString(
            NotificationRequest.serializer(),
            NotificationRequest.of(frames = listOf(Frame("x")), priority = Priority.WARNING),
        )
        assertTrue(critical.contains("\"priority\":\"critical\""))
        assertTrue(warning.contains("\"priority\":\"warning\""))
    }

    @Test
    fun `device config toString never leaks the token`() {
        val config = DeviceConfig(host = "192.168.10.73", token = "DEADBEEFSECRET")
        assertFalse(config.toString().contains("DEADBEEFSECRET"))
        assertTrue(config.toString().contains("192.168.10.73"))
    }

    @Test
    fun `base urls per transport`() {
        assertEquals(
            "https://192.168.10.73:4343",
            DeviceConfig(host = "192.168.10.73", token = "t").baseUrl,
        )
        assertEquals(
            "http://192.168.10.73:8080",
            DeviceConfig(
                host = "192.168.10.73", port = 8080,
                transport = Transport.HTTP, token = "t",
            ).baseUrl,
        )
    }
}
