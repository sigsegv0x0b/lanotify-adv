package app.lanotify.adv.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.lanotify.adv.LanotifyApp
import app.lanotify.adv.icons.AppIconArt
import app.lanotify.adv.icons.IconUrls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun isDataUri(code: String): Boolean = code.startsWith("data:image/")

private fun decodeDataUri(uri: String): Bitmap? = runCatching {
    val payload = uri.substringAfter(',', "")
    val bytes = Base64.decode(payload, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()

/**
 * Preview of a LaMetric icon drawn pixel-crisp on a black "LED matrix"
 * background. Accepts gallery codes (`i555`, `a13710` — fetched and disk
 * cached) or a `data:image/...;base64,...` custom icon (e.g. generated app
 * icon pixel art). Shows a placeholder while loading, for invalid codes, or
 * if the download fails.
 */
@Composable
fun LaMetricIconPreview(code: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val cache = remember(context.applicationContext) {
        (context.applicationContext as LanotifyApp).iconCache
    }
    val trimmed = code?.trim().orEmpty()
    val dataUri = remember(trimmed) { isDataUri(trimmed) }
    val normalized = remember(trimmed) { if (dataUri) null else IconUrls.normalizedCode(trimmed) }
    var bitmap by remember(trimmed) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(trimmed) {
        bitmap = when {
            dataUri -> decodeDataUri(trimmed)
            normalized != null -> cache.load(normalized)
            else -> null
        }
    }

    Box(
        modifier = modifier.background(Color(0xFF111111)),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = if (dataUri) "Custom LaMetric icon" else normalized?.let { "LaMetric icon $it" },
                filterQuality = FilterQuality.None,
                modifier = Modifier.fillMaxSize().padding(2.dp),
            )
        } else {
            val placeholder = when {
                dataUri -> "A"
                normalized != null -> normalized.firstOrNull()?.uppercase() ?: "?"
                code.isNullOrBlank() -> "…"
                else -> "?"
            }
            Text(text = placeholder, color = Color.White)
        }
    }
}

/**
 * Preview of the 8x8 pixel art produced from [packageName]'s own Android
 * icon. Computed in memory (no cache write) so the "App icon (pixel art)"
 * choice always shows a real preview even before the cached data URI exists.
 * On failure falls back to the app's first letter rather than a "?".
 */
@Composable
fun AppPixelIconPreview(packageName: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(packageName) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(packageName) {
        bitmap = withContext(Dispatchers.IO) {
            AppIconArt.generateBitmap(context.applicationContext, packageName)
        }
    }
    Box(
        modifier = modifier.background(Color(0xFF111111)),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "App icon pixel art for $packageName",
                filterQuality = FilterQuality.None,
                modifier = Modifier.fillMaxSize().padding(2.dp),
            )
        } else {
            Text(text = packageName.take(1).uppercase().ifBlank { "A" }, color = Color.White)
        }
    }
}
