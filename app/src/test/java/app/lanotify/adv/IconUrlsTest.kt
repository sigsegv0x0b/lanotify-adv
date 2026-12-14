package app.lanotify.adv

import app.lanotify.adv.icons.IconUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IconUrlsTest {

    @Test
    fun `normalized code lowercases prefix and strips leading zeros`() {
        assertEquals("i555", IconUrls.normalizedCode("i555"))
        assertEquals("a13710", IconUrls.normalizedCode("A13710"))
        assertEquals("i555", IconUrls.normalizedCode("  i0555 "))
        assertEquals("i0", IconUrls.normalizedCode("i000"))
    }

    @Test
    fun `normalized code rejects non-codes`() {
        assertNull(IconUrls.normalizedCode(""))
        assertNull(IconUrls.normalizedCode(null))
        assertNull(IconUrls.normalizedCode("555"))
        assertNull(IconUrls.normalizedCode("x555"))
        assertNull(IconUrls.normalizedCode("i55a"))
        assertNull(IconUrls.normalizedCode("../i555"))
    }

    @Test
    fun `preview url uses numeric thumb_sm pattern`() {
        assertEquals(
            "https://developer.lametric.com/content/apps/icon_thumbs/555_icon_thumb_sm.png",
            IconUrls.previewUrl("i555"),
        )
        assertEquals(
            "https://developer.lametric.com/content/apps/icon_thumbs/13710_icon_thumb_sm.png",
            IconUrls.previewUrl("a13710"),
        )
        assertTrue(IconUrls.previewUrl("i0555").orEmpty().endsWith("/555_icon_thumb_sm.png"))
        assertNull(IconUrls.previewUrl("not-an-icon"))
    }
}
