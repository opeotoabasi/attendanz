package dev.attendanz.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.attendanz.app.BuildConfig
import dev.attendanz.app.sound.SoundPermissions
import dev.attendanz.app.sound.SoundTestLine
import dev.attendanz.app.sound.SoundTestMeter
import dev.attendanz.core.SoundIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

private const val TEST_MILLIS = 120_000L

/**
 * Testing builds only: shows how well this phone hears another phone's sound token. Listens
 * only between Start and Stop, for at most two minutes. Shows nothing in a release build.
 */
@Composable
fun SoundTestCard(soundIn: () -> SoundIn) {
    if (!BuildConfig.TEST_TOOLS) return
    val context = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf(emptyList<SoundTestLine>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        running = granted
        problem = if (granted) null else "The sound test needs the microphone permission."
    }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        try {
            val source = soundIn()
            val meter = SoundTestMeter(source.sampleRate)
            withTimeoutOrNull(TEST_MILLIS) {
                source.chunks().map(meter::feed).flowOn(Dispatchers.Default).collect { lines = it }
            }
        } catch (e: IllegalStateException) {
            problem = e.message ?: "The microphone could not be used."
        } catch (e: SecurityException) {
            problem = "The sound test needs the microphone permission."
        }
        running = false
    }

    DevToolsBox {
        Text("Sound test", style = MaterialTheme.typography.titleMedium)
        Hint("Run a session with sound on the other phone, then listen here.")
        SecondaryButton(modifier = Modifier.fillMaxWidth(), onClick = {
            problem = null
            if (running) {
                running = false
            } else {
                lines = emptyList()
                if (SoundPermissions.hasMicrophone(context)) running = true
                else microphone.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) { ButtonLabel(if (running) "Stop listening" else "Start listening") }
        if (running && lines.isEmpty()) Hint("Listening…")
        lines.forEach { Text(it.words(), style = MaterialTheme.typography.bodySmall) }
        ErrorText(problem)
    }
}
