package dev.attendanz.app.ui

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.graphics.scale
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.attendanz.app.sound.SoundPermissions
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** A small JPEG of [image], the right way up. The re-encoding leaves no camera metadata. */
private fun jpegOf(image: ImageProxy): ByteArray {
    val raw = image.toBitmap()
    val turn = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
    val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, turn, true)
    val (w, h) = fittedSize(upright.width, upright.height)
    val small = upright.scale(w, h)
    var quality = 85
    while (true) {
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (out.size() <= PHOTO_MAX_BYTES || quality <= 35) return out.toByteArray()
        quality -= 10
    }
}

/**
 * Take one photo with the front camera, in the app only: nothing can be picked from the
 * gallery, and nothing is saved to it. The camera is on only while this screen is open.
 */
@Composable
fun PhotoCaptureScreen(
    title: String,
    instruction: String,
    onPhoto: (ByteArray) -> Unit,
    onBack: () -> Unit,
    onSkip: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(SoundPermissions.hasCamera(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    var taken by remember { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(Unit) { if (!allowed) permission.launch(Manifest.permission.CAMERA) }

    Page(title, onBack) {
        Text(instruction, style = MaterialTheme.typography.titleMedium)
        val photo = taken
        if (photo != null) {
            val picture = remember(photo) { BitmapFactory.decodeByteArray(photo, 0, photo.size).asImageBitmap() }
            Image(picture, contentDescription = "Your photo", modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onPhoto(photo) }) { Text("Use this photo") }
                OutlinedButton(onClick = { taken = null }) { Text("Take again") }
            }
        } else if (allowed) {
            FrontCamera { taken = it }
        } else {
            Text("Attendanz needs the camera permission to take this photo.")
            Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Allow the camera") }
        }
        if (onSkip != null) {
            TextButton(onClick = onSkip) { Text("Check in without a photo (a person will review it)") }
        }
    }
}

@Composable
private fun FrontCamera(onTaken: (ByteArray) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember { PreviewView(context) }
    val capture = remember {
        ImageCapture.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build(),
            )
            .build()
    }

    DisposableEffect(lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                p.unbindAll()
                p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, capture)
            } catch (e: Exception) {
                problem = "The front camera could not be opened: ${e.message ?: "unknown problem"}"
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            provider?.unbindAll()
            executor.shutdown()
        }
    }

    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f))
    Button(enabled = !busy, onClick = {
        busy = true
        problem = null
        capture.takePicture(
            executor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val jpeg = runCatching { image.use(::jpegOf) }
                    ContextCompat.getMainExecutor(context).execute {
                        busy = false
                        jpeg.fold(onTaken) { problem = "The photo could not be processed. Try again." }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    ContextCompat.getMainExecutor(context).execute {
                        busy = false
                        problem = "The photo could not be taken. Try again."
                    }
                }
            },
        )
    }) { Text("Take photo") }
    ErrorText(problem)
}
