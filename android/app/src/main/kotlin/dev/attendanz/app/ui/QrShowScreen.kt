package dev.attendanz.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.qr.Qr
import kotlinx.coroutines.flow.StateFlow

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * The live QR code (ADR 0017): the last resort when neither Bluetooth nor sound works. It
 * changes every window, so a photo of it is stale within seconds. The screen is kept at
 * full brightness and awake while it is open.
 */
@Composable
fun QrShowScreen(status: StateFlow<BroadcastStatus>, onBack: () -> Unit) {
    val s by status.collectAsState()
    val window = LocalContext.current.activity()?.window
    DisposableEffect(window) {
        val before = window?.attributes?.screenBrightness
        window?.let { w -> w.attributes = w.attributes.also { it.screenBrightness = 1f } }
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.let { w ->
                w.attributes = w.attributes.also {
                    it.screenBrightness = before ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
        }
    }
    Page("Show QR", onBack) {
        val live = s as? BroadcastStatus.Live
        if (live == null || live.qrText.isEmpty()) {
            Text("No session is being broadcast from this phone.")
            return@Page
        }
        val image = remember(live.qrText) { bitmapFor(live.qrText).asImageBitmap() }
        // Always black on white, whatever the theme: scanners need the contrast.
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.medium).background(Color.White)
                .border(2.dp, Color(0xFF15171F), MaterialTheme.shapes.medium).padding(12.dp),
        ) {
            Image(bitmap = image, contentDescription = "QR code for ${live.label}", filterQuality = FilterQuality.None, modifier = Modifier.fillMaxSize())
        }
        Text(
            "Students scan this code with Attendanz to check in. It changes every 15 seconds, so it only works in this room, now.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Text("Session code ${live.shortId}", style = MaterialTheme.typography.titleMedium)
    }
}

/** Black modules on white, with the quiet zone the encoder adds. */
private fun bitmapFor(text: String): Bitmap {
    val m = Qr.matrix(text)
    val pixels = IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888)
}
