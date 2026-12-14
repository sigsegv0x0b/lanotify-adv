package app.lanotify.adv.ui

import android.graphics.Bitmap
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
import app.lanotify.adv.icons.IconUrls

/**
 * A fetched (and disk-cached) preview of a LaMetric icon, drawn pixel-crisp
 * on a black "LED matrix" background. Shows a placeholder while loading,
 * for invalid codes, or if the download fails.
 */
@Composable
fun LaMetricIconPreview(code: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val cache = remember(context.applicationContext) {
        (context.applicationContext as LanotifyApp).iconCache
    }
    val normalized = remember(code) { IconUrls.normalizedCode(code) }
    var bitmap by remember(normalized) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(normalized) {
        bitmap = if (normalized == null) null else cache.load(normalized)
    }

    Box(
        modifier = modifier.background(Color(0xFF111111)),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = normalized?.let { "LaMetric icon $it" },
                filterQuality = FilterQuality.None,
                modifier = Modifier.fillMaxSize().padding(2.dp),
            )
        } else {
            Text(text = normalized?.firstOrNull()?.uppercase() ?: "?", color = Color.White)
        }
    }
}
