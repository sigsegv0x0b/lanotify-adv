package app.lanotify.adv.icons

/**
 * Pure helpers mapping LaMetric icon codes to preview image URLs.
 *
 * Icon codes are `i<number>` (static picture) or `a<number>` (animation).
 * The developer portal serves a 40x40 preview PNG per numeric id, e.g.
 * `https://developer.lametric.com/content/apps/icon_thumbs/555_icon_thumb_sm.png`
 * for `i555` (verified live for i555 and a13710, which HTTP 200s while the
 * original 8x8 `.gif` for some animations does not).
 */
object IconUrls {

    private val codePattern = Regex("^([iaIA])(\\d+)$")

    /** Canonical code (lowercase prefix, no leading zeros), or null if [raw] isn't a plain icon code. */
    fun normalizedCode(raw: String?): String? {
        val match = codePattern.matchEntire(raw?.trim().orEmpty()) ?: return null
        val prefix = match.groupValues[1].lowercase()
        val number = match.groupValues[2].trimStart('0').ifEmpty { "0" }
        return prefix + number
    }

    /** Preview thumbnail URL for a code, or null if the code is not a plain `iNNN`/`aNNN`. */
    fun previewUrl(raw: String?): String? {
        val code = normalizedCode(raw) ?: return null
        val numericId = code.drop(1)
        return "https://developer.lametric.com/content/apps/icon_thumbs/${numericId}_icon_thumb_sm.png"
    }
}
