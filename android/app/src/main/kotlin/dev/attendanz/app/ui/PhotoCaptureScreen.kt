package dev.attendanz.app.ui

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import dev.attendanz.app.R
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
        Text(instruction, style = MaterialTheme.typography.headlineMedium)
        val photo = taken
        if (photo != null) {
            val picture = remember(photo) { BitmapFactory.decodeByteArray(photo, 0, photo.size).asImageBitmap() }
            Image(
                picture,
                contentDescription = "Your photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium),
            )
            PrimaryButton(onClick = { onPhoto(photo) }, icon = R.drawable.ic_check, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Use this photo") }
            SecondaryButton(onClick = { taken = null }, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Take again") }
        } else if (allowed) {
            FrontCamera { taken = it }
        } else {
            Box(
                Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(App.colors.sunken),
                contentAlignment = Alignment.Center,
            ) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    IconBadge(R.drawable.ic_camera, size = 56.dp)
                    Text("Attendanz needs the camera to take this photo.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    PrimaryButton(onClick = { permission.launch(Manifest.permission.CAMERA) }) { ButtonLabel("Allow camera") }
                }
            }
        }
        if (onSkip != null) {
            Hint("No photo? You can still check in; a person will review it.", Modifier.fillMaxWidth(), align = TextAlign.Center)
            QuietButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Check in without a photo") }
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

    Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(Color(0xFF15151A))) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        // A guide for the face: a dashed oval in the middle.
        Box(
            Modifier.fillMaxSize().drawBehind {
                val w = size.width * 0.56f
                val h = size.height * 0.56f
                drawOval(
                    Color.White.copy(alpha = 0.8f),
                    topLeft = Offset((size.width - w) / 2, (size.height - h) / 2.3f),
                    size = androidx.compose.ui.geometry.Size(w, h),
                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))),
                )
            },
        )
        Pill("Front camera", Color.White, Modifier.align(Alignment.BottomStart).padding(12.dp), tint = Color.Black.copy(alpha = 0.55f))
    }
    PrimaryButton(modifier = Modifier.fillMaxWidth(), icon = R.drawable.ic_camera, enabled = !busy, onClick = {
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
    }) { ButtonLabel("Take photo") }
    ErrorText(problem)
}
