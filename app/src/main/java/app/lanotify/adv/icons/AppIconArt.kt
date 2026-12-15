package app.lanotify.adv.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Converts an Android app icon into an 8x8 PNG data URI accepted by the
 * LaMetric local API for notification frames (`data:image/png;base64,...`).
 */
object AppIconArt {

    const val DATA_URI_PREFIX = "data:image/png;base64,"
    private const val RENDER_SIZE = 64

    /** Generates the pixel-art data URI for [packageName], or null if the icon cannot be loaded. */
    fun generate(context: Context, packageName: String): String? {
        val drawable = runCatching { context.packageManager.getApplicationIcon(packageName) }
            .getOrNull() ?: return null
        val pixels = runCatching { renderToPixelArt(drawable) }.getOrNull() ?: return null
        val bitmap = Bitmap.createBitmap(PixArt.TARGET, PixArt.TARGET, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, PixArt.TARGET, 0, 0, PixArt.TARGET, PixArt.TARGET)
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        bitmap.recycle()
        return DATA_URI_PREFIX + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /** Renders a drawable into an opaque 64x64 bitmap, composites transparency onto black, returns downsampled 8x8 ARGB. */
    fun renderToPixelArt(drawable: Drawable): IntArray {
        val bitmap = Bitmap.createBitmap(RENDER_SIZE, RENDER_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // Dark backdrop matches the LaMetric LED background; most adaptive
        // icons are opaque and fill the whole square anyway.
        canvas.drawColor(Color.BLACK)
        drawable.setBounds(0, 0, RENDER_SIZE, RENDER_SIZE)
        drawable.draw(canvas)
        val pixels = IntArray(RENDER_SIZE * RENDER_SIZE)
        bitmap.getPixels(pixels, 0, RENDER_SIZE, 0, 0, RENDER_SIZE, RENDER_SIZE)
        bitmap.recycle()
        return PixArt.downsample(pixels, RENDER_SIZE, RENDER_SIZE, PixArt.TARGET)
    }

    /** Drawable icon pixel art for previewing without going through base64. */
    fun generateBitmap(context: Context, packageName: String): Bitmap? {
        val drawable = runCatching { context.packageManager.getApplicationIcon(packageName) }
            .getOrNull() ?: return null
        val pixels = runCatching { renderToPixelArt(drawable) }.getOrNull() ?: return null
        return Bitmap.createBitmap(pixels, PixArt.TARGET, PixArt.TARGET, Bitmap.Config.ARGB_8888)
    }
}
