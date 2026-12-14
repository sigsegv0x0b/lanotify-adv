package app.lanotify.adv

import app.lanotify.adv.data.AppRenotifyConfig
import app.lanotify.adv.data.AppSettings
import app.lanotify.adv.data.ExportedDevice
import app.lanotify.adv.data.ExportedSettingsFile
import app.lanotify.adv.data.RenotifyMode
import app.lanotify.adv.data.SettingsTransfer
import app.lanotify.adv.data.StoredDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTransferTest {

    private val settings = AppSettings(
        selectedPackages = listOf("com.example.chat"),
        appIcons = mapOf("com.example.chat" to "a13710"),
        appRenotify = mapOf(
            "com.example.chat" to AppRenotifyConfig(RenotifyMode.UNTIL_CLEARED.name, 3, 45),
        ),
        defaultIcon = "i555",
        cycles = 4,
        dismissOnRemoval = true,
    )

    private val device = StoredDevice(
        name = "Clock", host = "192.168.10.73", port = 4343,
        transport = "HTTPS_TLS12_TRUST_ALL", tokenEncrypted = "enc:secret",
        ssids = listOf("HomeNet"), enabled = true,
    )

    @Test
    fun `export round-trips settings and plain token, without encrypted field`() {
        val json = SettingsTransfer.exportJson(settings, listOf(device to "plainsecret"), 0L)
        assertFalse(json.contains("tokenEncrypted"))
        assertFalse(json.contains("enc:secret"))
        assertTrue(json.contains("\"plainsecret\""))

        val parsed = SettingsTransfer.parse(json)
        assertEquals(SettingsTransfer.FORMAT, parsed.format)
        assertEquals(1, parsed.version)
        assertEquals("1970-01-01T00:00:00Z", parsed.exportedAt)
        assertEquals(settings, parsed.settings)
        assertEquals(listOf("plainsecret"), parsed.devices.map { it.token })
        assertEquals(listOf("HomeNet"), parsed.devices[0].ssids)
    }

    @Test
    fun `parse rejects wrong format, future version, and garbage`() {
        assertThrows(IllegalArgumentException::class.java) {
            SettingsTransfer.parse("""{"format":"other-app","version":1,"settings":{}}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsTransfer.parse("""{"format":"lanotify-adv-settings","version":99,"settings":{}}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsTransfer.parse("not json at all")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsTransfer.parse("""{"settings":{}}""")
        }
    }

    @Test
    fun `toStoredDevices encrypts tokens and sanitizes`() {
        val file = ExportedSettingsFile(
            format = SettingsTransfer.FORMAT,
            version = 1,
            settings = settings,
            devices = listOf(
                ExportedDevice(
                    id = "dup", name = " A ", host = " 10.0.0.2 ", port = 99999,
                    transport = "NOPE", token = "tok1", ssids = listOf(" Home ", "", "Home"),
                ),
                ExportedDevice(id = "dup", name = "B", host = "10.0.0.3", token = ""),
                ExportedDevice(id = "bad", name = "C", host = "   ", token = "tok3"),
            ),
        )
        val stored = SettingsTransfer.toStoredDevices(file) { "enc:$it" }
        assertEquals(2, stored.size)
        assertEquals("A", stored[0].name)
        assertEquals("10.0.0.2", stored[0].host)
        assertEquals(65_535, stored[0].port)
        assertEquals("HTTPS_TLS12_TRUST_ALL", stored[0].transport)
        assertEquals("enc:tok1", stored[0].tokenEncrypted)
        assertEquals(listOf("Home"), stored[0].ssids)
        assertEquals("", stored[1].tokenEncrypted)
        assertTrue(stored[0].id != stored[1].id)
    }
}
