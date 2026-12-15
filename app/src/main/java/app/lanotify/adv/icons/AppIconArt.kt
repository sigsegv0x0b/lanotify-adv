package app.lanotify.adv.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Converts an Android app icon into an 8x8 PNG data URI accepted by the
 * LaMetric local API for notification frames (`data:image/png;base64,...`).
 *
 * Loading is deliberately defensive: several OEM launchers return icon
 * drawables that behave differently when drawn off-screen, so both
 * `PackageManager.getApplicationIcon` and `ApplicationInfo.loadIcon` are
 * tried, and the exception from the last attempt is preserved for
 * diagnostics via [generateResult].
 */
object AppIconArt {

    const val DATA_URI_PREFIX = "data:image/png;base64,"
    private const val RENDER_SIZE = 64

    /** Generates the pixel-art data URI for [packageName], or null if the icon cannot be loaded. */
    fun generate(context: Context, packageName: String): String? =
        generateResult(context, packageName).getOrNull()

    /** Like [generate] but keeps the failure reason so callers can report it. */
    fun generateResult(context: Context, packageName: String): Result<String> = runCatching {
        val pm = context.packageManager
        val candidates = buildList {
            runCatching { pm.getApplicationIcon(packageName) }.getOrNull()?.let { add(it) }
            runCatching { pm.getApplicationInfo(packageName, 0).loadIcon(pm) }.getOrNull()?.let { add(it) }
        }
        if (candidates.isEmpty()) error("no icon drawable for $packageName")

        var lastError: Throwable? = null
        for (drawable in candidates) {
            val pixels = try {
                renderToPixelArt(drawable)
            } catch (t: Throwable) {
                lastError = t
                continue
            }
            return@runCatching encodePng(pixels)
        }
        throw lastError ?: IllegalStateException("could not render app icon for $packageName")
    }

    /** Renders a drawable into an opaque 64x64 bitmap, composites transparency onto black, returns downsampled 8x8 ARGB. */
    fun renderToPixelArt(drawable: Drawable): IntArray {
        val bitmap = Bitmap.createBitmap(RENDER_SIZE, RENDER_SIZE, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            // Dark backdrop matches the LaMetric LED background; most adaptive
            // icons are opaque and fill the whole square anyway.
            canvas.drawColor(Color.BLACK)
            drawable.setBounds(0, 0, RENDER_SIZE, RENDER_SIZE)
            drawable.draw(canvas)
            val pixels = IntArray(RENDER_SIZE * RENDER_SIZE)
            bitmap.getPixels(pixels, 0, RENDER_SIZE, 0, 0, RENDER_SIZE, RENDER_SIZE)
            return PixArt.downsample(pixels, RENDER_SIZE, RENDER_SIZE, PixArt.TARGET)
        } finally {
            bitmap.recycle()
        }
    }

    private fun encodePng(pixels: IntArray): String {
        val bitmap = Bitmap.createBitmap(PixArt.TARGET, PixArt.TARGET, Bitmap.Config.ARGB_8888)
        try {
            bitmap.setPixels(pixels, 0, PixArt.TARGET, 0, 0, PixArt.TARGET, PixArt.TARGET)
            val bytes = ByteArrayOutputStream().use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    error("PNG encoding failed")
                }
                out.toByteArray()
            }
            return DATA_URI_PREFIX + Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
    }

    /** Drawable icon pixel art for previewing without going through base64. */
    fun generateBitmap(context: Context, packageName: String): Bitmap? {
        val pixels = runCatching {
            val pm = context.packageManager
            val drawables = listOfNotNull(
                runCatching { pm.getApplicationIcon(packageName) }.getOrNull(),
                runCatching { pm.getApplicationInfo(packageName, 0).loadIcon(pm) }.getOrNull(),
            )
            drawables.firstNotNullOfOrNull { d -> runCatching { renderToPixelArt(d) }.getOrNull() }
        }.getOrNull() ?: return null
        return Bitmap.createBitmap(pixels, PixArt.TARGET, PixArt.TARGET, Bitmap.Config.ARGB_8888)
    }
}
