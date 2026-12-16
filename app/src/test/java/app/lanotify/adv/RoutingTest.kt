package app.lanotify.adv

import app.lanotify.adv.data.AppRenotifyConfig
import app.lanotify.adv.data.PriorityMode
import app.lanotify.adv.data.RenotifyMode
import app.lanotify.adv.data.StoredDevice
import app.lanotify.adv.domain.Routing
import app.lanotify.lametric.Priority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingTest {

    private fun device(name: String, ssids: List<String>, enabled: Boolean = true) = StoredDevice(
        name = name,
        host = "192.168.10.73",
        ssids = ssids,
        enabled = enabled,
    )

    @Test
    fun `normalizeSsid strips quotes and rejects unknown`() {
        assertEquals("HomeNet", Routing.normalizeSsid("\"HomeNet\""))
        assertEquals("HomeNet", Routing.normalizeSsid("HomeNet"))
        assertEquals(null, Routing.normalizeSsid("<unknown ssid>"))
        assertEquals(null, Routing.normalizeSsid(""))
        assertEquals(null, Routing.normalizeSsid(null))
        assertEquals(null, Routing.normalizeSsid("\"\""))
    }

    @Test
    fun `matching devices require enabled and ssid membership`() {
        val devices = listOf(
            device("home", listOf("HomeNet")),
            device("office", listOf("OfficeNet")),
            device("off", listOf("HomeNet"), enabled = false),
        )
        assertEquals(listOf("home"), Routing.matchingDevices(devices, "\"HomeNet\"", false).map { it.name })
        assertEquals(listOf("office"), Routing.matchingDevices(devices, "OfficeNet", false).map { it.name })
        assertTrue(Routing.matchingDevices(devices, "CafeNet", false).isEmpty())
        assertTrue(Routing.matchingDevices(devices, null, false).isEmpty())
        assertTrue(Routing.matchingDevices(devices, "<unknown ssid>", false).isEmpty())
    }

    @Test
    fun `ignore routing returns all enabled`() {
        val devices = listOf(device("a", listOf("X")), device("b", emptyList()), device("c", listOf("X"), false))
        assertEquals(listOf("a", "b"), Routing.matchingDevices(devices, null, true).map { it.name })
    }

    @Test
    fun `shouldForward only allowlisted third parties`() {
        assertTrue(Routing.shouldForward("com.example.chat", listOf("com.example.chat"), "app.lanotify.adv"))
        assertFalse(Routing.shouldForward("com.example.other", listOf("com.example.chat"), "app.lanotify.adv"))
        assertFalse(Routing.shouldForward("app.lanotify.adv", listOf("app.lanotify.adv"), "app.lanotify.adv"))
        assertFalse(Routing.shouldForward("com.example.chat", emptyList(), "app.lanotify.adv"))
    }

    @Test
    fun `frames include app in primary and icon on first frame only`() {
        val frames = Routing.buildFrames("Telegram", "Hi", "long body", includeAppName = true, icon = "i555")
        assertEquals(2, frames.size)
        assertEquals("Telegram: Hi", frames[0].text)
        assertEquals("i555", frames[0].icon)
        assertEquals("long body", frames[1].text)
        assertEquals(null, frames[1].icon)
    }

    @Test
    fun `frames without app name and body de-duped`() {
        val frames = Routing.buildFrames("Telegram", "Only title", "Only title", includeAppName = false, icon = "")
        assertEquals(listOf("Only title"), frames.map { it.text })
        assertEquals(null, frames[0].icon)
    }

    @Test
    fun `frames preview joins frame text for the log`() {
        val frames = Routing.buildFrames("Telegram", "Hi", "long body", includeAppName = true, icon = "i555")
        assertEquals("Telegram: Hi — long body", Routing.framesPreview(frames))
        assertEquals("(no text)", Routing.framesPreview(emptyList()))
        val long = Routing.framesPreview(listOf(app.lanotify.lametric.Frame("x".repeat(500))), max = 40)
        assertTrue(long.length <= 40 && long.endsWith("..."))
    }

    @Test
    fun `truncation bounds long text`() {
        val frames = Routing.buildFrames("App", "t", "x".repeat(500), includeAppName = false, icon = "i1")
        assertTrue(frames[1].text.length <= Routing.MAX_FRAME_TEXT)
        assertTrue(frames[1].text.endsWith("..."))
    }

    @Test
    fun `effective icon prefers per-app override over default`() {
        val icons = mapOf("com.example.chat" to "i1234", "com.example.blank" to "  ")
        assertEquals("i1234", Routing.effectiveIcon("com.example.chat", icons, "i555"))
        assertEquals("i555", Routing.effectiveIcon("com.example.blank", icons, "i555"))
        assertEquals("i555", Routing.effectiveIcon("com.example.other", icons, "i555"))
        assertEquals("", Routing.effectiveIcon("com.example.other", emptyMap(), ""))
    }

    @Test
    fun `renotify limits and summary`() {
        assertEquals(1, Routing.renotifyTotalLimit(AppRenotifyConfig(mode = RenotifyMode.OFF.name)))
        assertEquals(
            3,
            Routing.renotifyTotalLimit(
                AppRenotifyConfig(mode = RenotifyMode.REPEAT_COUNT.name, count = 3, intervalSeconds = 30),
            ),
        )
        assertEquals(
            null,
            Routing.renotifyTotalLimit(
                AppRenotifyConfig(mode = RenotifyMode.UNTIL_CLEARED.name, intervalSeconds = 60),
            ),
        )
        assertFalse(Routing.shouldRenotify(AppRenotifyConfig()))
        assertFalse(Routing.shouldRenotify(AppRenotifyConfig(mode = RenotifyMode.REPEAT_COUNT.name, count = 1)))
        assertTrue(Routing.shouldRenotify(AppRenotifyConfig(mode = RenotifyMode.REPEAT_COUNT.name, count = 2)))
        assertTrue(Routing.shouldRenotify(AppRenotifyConfig(mode = RenotifyMode.UNTIL_CLEARED.name)))

        assertEquals("Off", Routing.renotifySummary(null))
        assertEquals(
            "3× every 30s",
            Routing.renotifySummary(
                AppRenotifyConfig(mode = RenotifyMode.REPEAT_COUNT.name, count = 3, intervalSeconds = 30),
            ),
        )
        assertEquals(
            "Until cleared · every 1m",
            Routing.renotifySummary(
                AppRenotifyConfig(mode = RenotifyMode.UNTIL_CLEARED.name, intervalSeconds = 60),
            ),
        )
        assertEquals("90s", Routing.formatInterval(90))
        assertEquals("2m", Routing.formatInterval(120))

        val persist = AppRenotifyConfig(mode = RenotifyMode.PERSIST_UNTIL_CLEARED.name, intervalSeconds = 5)
        assertEquals(null, Routing.renotifyTotalLimit(persist))
        assertTrue(Routing.shouldRenotify(persist))
        assertTrue(Routing.isPersistMode(persist))
        assertFalse(Routing.isPersistMode(AppRenotifyConfig(mode = RenotifyMode.UNTIL_CLEARED.name)))
        assertEquals(Routing.PERSIST_REFRESH_SECONDS, Routing.loopDelaySeconds(persist))
        assertEquals(5, Routing.loopDelaySeconds(AppRenotifyConfig(mode = RenotifyMode.UNTIL_CLEARED.name, intervalSeconds = 5)))
        assertEquals("Persist until cleared/read", Routing.renotifySummary(persist))
    }

    @Test
    fun `blink count prefers per-app override and clamps`() {
        assertEquals(3, Routing.blinkCountFor("com.a", emptyMap(), 3))
        assertEquals(0, Routing.blinkCountFor("com.a", emptyMap(), 0))
        assertEquals(5, Routing.blinkCountFor("com.a", mapOf("com.a" to 5), 3))
        assertEquals(0, Routing.blinkCountFor("com.a", mapOf("com.a" to 0), 3))
        assertEquals(10, Routing.blinkCountFor("com.a", mapOf("com.a" to 99), 3))
        assertEquals("Use global (3×)", Routing.blinkSummary(null, 3))
        assertEquals("Off (global)", Routing.blinkSummary(null, 0))
        assertEquals("Off", Routing.blinkSummary(0, 3))
        assertEquals("4×", Routing.blinkSummary(4, 3))
    }

    @Test
    fun `app icon choice uses sentinel per app over default`() {
        assertEquals(
            Routing.APP_ICON_SENTINEL,
            Routing.effectiveIcon("com.a", mapOf("com.a" to Routing.APP_ICON_SENTINEL), "i555"),
        )
        assertEquals("i555", Routing.effectiveIcon("com.b", mapOf("com.a" to Routing.APP_ICON_SENTINEL), "i555"))
        assertTrue(Routing.isAppIconChoice(Routing.APP_ICON_SENTINEL))
        assertFalse(Routing.isAppIconChoice("i555"))
        assertFalse(Routing.isAppIconChoice(null))
    }

    @Test
    fun `targetDevices applies per-app device selection with ssid and enabled filters`() {
        val home = device("home", listOf("HomeNet")).copy(id = "d1")
        val office = device("office", listOf("OfficeNet")).copy(id = "d2")
        val off = device("off", listOf("HomeNet"), enabled = false).copy(id = "d3")
        val devices = listOf(home, office, off)

        // absent entry = all devices (subject to network + enabled)
        assertEquals(
            listOf("home"),
            Routing.targetDevices(devices, "com.app", emptyMap(), "HomeNet", false).map { it.name },
        )
        // restrict to office on HomeNet -> none (SSID mismatch)
        assertTrue(Routing.targetDevices(devices, "com.app", mapOf("com.app" to listOf("d2")), "HomeNet", false).isEmpty())
        // restrict to office on OfficeNet -> office
        assertEquals(
            listOf("office"),
            Routing.targetDevices(devices, "com.app", mapOf("com.app" to listOf("d2")), "OfficeNet", false).map { it.name },
        )
        // empty selection list -> none
        assertTrue(Routing.targetDevices(devices, "com.app", mapOf("com.app" to emptyList()), "HomeNet", false).isEmpty())
        // ignoreSsidRouting still respects per-app selection, enabled filter
        assertEquals(
            listOf("office"),
            Routing.targetDevices(devices, "com.app", mapOf("com.app" to listOf("d2", "d3")), null, true).map { it.name },
        )
        // summary
        assertEquals("All", Routing.devicesSummary(null, devices))
        assertEquals("home", Routing.devicesSummary(listOf("d1"), devices))
        assertEquals("None", Routing.devicesSummary(listOf("missing"), devices))
    }

    @Test
    fun `priority policy`() {
        assertEquals(Priority.INFO, Routing.initialPriority(PriorityMode.AUTO))
        assertEquals(Priority.INFO, Routing.initialPriority(PriorityMode.INFO_ONLY))
        assertEquals(Priority.CRITICAL, Routing.initialPriority(PriorityMode.CRITICAL_ONLY))
        assertTrue(Routing.shouldEscalate(PriorityMode.AUTO))
        assertFalse(Routing.shouldEscalate(PriorityMode.INFO_ONLY))
        assertFalse(Routing.shouldEscalate(PriorityMode.CRITICAL_ONLY))
    }
}
