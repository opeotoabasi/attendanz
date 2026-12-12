package dev.attendanz.app.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.attendanz.app.qr.Qr
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Scan the live QR code on the rep's phone (ADR 0017). The camera is on only while this
 * screen is open. Frames are read in memory and dropped; only the decoded text goes on, and
 * only if it is an Attendanz code ([onText] says so). Camera permission was asked before
 * coming here.
 */
@Composable
fun QrScanScreen(onText: (String) -> Boolean, onDone: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var problem by remember { mutableStateOf<String?>(null) }
    var seenOther by remember { mutableStateOf(false) }
    val finished = remember { AtomicBoolean(false) }
    val currentOnText by rememberUpdatedState(onText)
    val currentOnDone by rememberUpdatedState(onDone)
    val executor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember { PreviewView(context) }

    DisposableEffect(lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { image ->
                    try {
                        if (finished.get()) return@setAnalyzer
                        val plane = image.planes[0]
                        val buffer = plane.buffer
                        val luma = ByteArray(buffer.remaining()).also { buffer.get(it) }
                        val text = Qr.read(luma, image.width, image.height, plane.rowStride)
                        if (text != null) {
                            // Hand over on the main thread; the view model is not thread-safe.
                            ContextCompat.getMainExecutor(context).execute {
                                if (finished.get()) return@execute
                                if (currentOnText(text)) {
                                    finished.set(true)
                                    currentOnDone()
                                } else {
                                    seenOther = true
                                }
                            }
                        }
                    } finally {
                        image.close()
                    }
                }
                p.unbindAll()
                p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                problem = "The camera could not be opened: ${e.message ?: "unknown problem"}"
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            provider?.unbindAll()
            executor.shutdown()
        }
    }

    Page("Scan QR", onBack) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.medium).background(Color(0xFF15171F))) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            // Four corner brackets: where to put the code.
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val side = size.minDimension * 0.62f
                    val left = (size.width - side) / 2
                    val top = (size.height - side) / 2
                    val arm = side * 0.18f
                    val w = 4.dp.toPx()
                    val white = Color.White
                    for ((x, y, dx, dy) in listOf(
                        listOf(left, top, 1f, 1f), listOf(left + side, top, -1f, 1f),
                        listOf(left, top + side, 1f, -1f), listOf(left + side, top + side, -1f, -1f),
                    )) {
                        drawLine(white, Offset(x, y), Offset(x + dx * arm, y), w, StrokeCap.Round)
                        drawLine(white, Offset(x, y), Offset(x, y + dy * arm), w, StrokeCap.Round)
                    }
                },
            )
        }
        Text("Point the camera at the code on the class rep's phone. Nothing is saved or sent.", style = MaterialTheme.typography.bodyLarge)
        if (seenOther) Notice("That is not an Attendanz code.", NoticeKind.ERROR)
        ErrorText(problem)
    }
}
