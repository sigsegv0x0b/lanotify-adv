package app.lanotify.lametric

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Optional live check against a real device. Skipped unless LAMETRIC_LIVE=1.
 *
 * Env: LAMETRIC_TOKEN (required), LAMETRIC_HOST (default 192.168.10.73).
 * The token is read from the environment only — never from source.
 */
class LiveDeviceTest {

    @Test
    fun `send real notification over forced TLS 1_2_`(): Unit = runBlocking {
        val token = System.getenv("LAMETRIC_TOKEN")
        assumeTrue("LAMETRIC_LIVE not set", System.getenv("LAMETRIC_LIVE") == "1")
        assumeTrue("LAMETRIC_TOKEN not set", !token.isNullOrBlank())

        val host = System.getenv("LAMETRIC_HOST") ?: "192.168.10.73"
        val device = DeviceConfig(host = host, token = token!!)
        val client = LaMetricClient()

        val info = client.deviceInfo(device)
        println("live device: name=${info.name} model=${info.model} os=${info.osVersion}")

        val id = client.sendNotification(
            device,
            NotificationRequest.of(
                frames = listOf(Frame("lanotify-adv library test", icon = "i555")),
                priority = Priority.INFO,
                cycles = 1,
                sound = Sound("notification", 1),
            ),
        )
        println("live notification id=$id")
        assertTrue(id.isNotBlank())
        client.dismissNotification(device, id)
    }
}
