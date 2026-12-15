package app.lanotify.lametric

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: LaMetricClient
    private lateinit var device: DeviceConfig

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = LaMetricClient()
        device = DeviceConfig(
            host = "127.0.0.1",
            port = server.port,
            transport = Transport.HTTP,
            token = "TESTTOKEN123",
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `send uses cookie auth and returns id`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"success":{"id":"42"}}"""))

        val id = client.sendNotification(
            device,
            NotificationRequest.of(
                frames = listOf(Frame("hello", icon = "i555"), Frame("second frame")),
            ),
        )

        assertEquals("42", id)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/api/v2/device/notifications", recorded.path)
        assertEquals("authorization=TESTTOKEN123:", recorded.getHeader("Cookie"))
        val wireBody = recorded.body.readUtf8()
        assertTrue(wireBody.contains("\"text\":\"hello\""))
        assertTrue(wireBody.contains("\"text\":\"second frame\""))
        // Firmware rejects explicit nulls (e.g. "icon":null) with HTTP 400.
        assertTrue("wire body must not contain nulls: $wireBody", !wireBody.contains("null"))
    }

    @Test
    fun `screensaver rejection maps to CriticalOnly`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody(
                """{"success":false,"errors":[{"message":"Only notifications with priority 'critical' are allowed in current mode"}]}"""
            )
        )
        try {
            client.sendNotification(device, NotificationRequest.of(frames = listOf(Frame("x"))))
            fail("expected CriticalOnly")
        } catch (expected: LaMetricException.CriticalOnly) {
            // expected
        }
    }

    @Test
    fun `401 maps to AuthRequired`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("no"))
        try {
            client.sendNotification(device, NotificationRequest.of(frames = listOf(Frame("x"))))
            fail("expected AuthRequired")
        } catch (expected: LaMetricException.AuthRequired) {
            // expected
        }
    }

    @Test
    fun `setDisplay puts brightness and mode`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":{"data":{}}}"""))
        client.setDisplay(device, brightness = 50, brightnessMode = "manual")
        val recorded = server.takeRequest()
        assertEquals("PUT", recorded.method)
        assertEquals("/api/v2/device/display", recorded.path)
        val body = recorded.body.readUtf8()
        assertTrue(body.contains("\"brightness\":50"))
        assertTrue(body.contains("\"brightness_mode\":\"manual\""))
    }

    @Test
    fun `blinkDisplay dims brightens and restores original state`() = runBlocking {
        val deviceJson = """{"display":{"brightness":40,"brightness_mode":"auto"}}"""
        server.enqueue(MockResponse().setResponseCode(200).setBody(deviceJson)) // deviceInfo
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":{}}""")) // dim
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":{}}""")) // bright
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":{}}""")) // restore

        client.blinkDisplay(device, count = 1, dimPercent = 2, brightPercent = 100, stepMillis = 0)

        assertEquals("GET", server.takeRequest().method)
        val dim = server.takeRequest()
        assertTrue(dim.body.readUtf8().contains("\"brightness\":2"))
        val bright = server.takeRequest()
        assertTrue(bright.body.readUtf8().contains("\"brightness\":100"))
        val restore = server.takeRequest()
        val restoreBody = restore.body.readUtf8()
        assertTrue(restoreBody.contains("\"brightness\":40"))
        assertTrue(restoreBody.contains("\"brightness_mode\":\"auto\""))
    }

    @Test
    fun `dismiss deletes by id`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":true}"""))
        client.dismissNotification(device, "7")
        val recorded = server.takeRequest()
        assertEquals("DELETE", recorded.method)
        assertEquals("/api/v2/device/notifications/7", recorded.path)
    }
}
