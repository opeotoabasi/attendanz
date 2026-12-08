package dev.attendanz.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import dev.attendanz.app.AppContainer
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.DecisionBody
import dev.attendanz.app.net.PendingPhotoDto
import dev.attendanz.app.net.ReviewItemDto
import dev.attendanz.app.net.VerdictBody
import dev.attendanz.app.net.api
import dev.attendanz.app.net.download
import dev.attendanz.core.Gesture

/**
 * The class rep's queue, one at a time: first new students' photos, then check-ins. The
 * lists are loaded for the count on the home screen; pictures are fetched only while the
 * review screen shows them, and kept only in memory.
 */
class ReviewViewModel(private val c: AppContainer) : ActionViewModel() {
    var photos by mutableStateOf<List<PendingPhotoDto>>(emptyList())
        private set
    var items by mutableStateOf<List<ReviewItemDto>>(emptyList())
        private set

    /** The pictures for what is on screen: the stored photo, and the selfie. */
    var reference by mutableStateOf<ImageBitmap?>(null)
        private set
    var selfie by mutableStateOf<ImageBitmap?>(null)
        private set

    val waiting: Int get() = photos.size + items.size

    fun load() = act {
        photos = api { c.api.pendingPhotos() }
        items = api { c.api.reviews() }
    }

    private suspend fun picture(fetch: suspend () -> ByteArray): ImageBitmap? = try {
        val bytes = fetch()
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    } catch (e: ApiException) {
        if (e.code == 404) null else throw e
    }

    fun forgetPictures() {
        reference = null
        selfie = null
    }

    /** Fetch the pictures for whatever is first in the queue. */
    suspend fun showCurrent() {
        forgetPictures()
        try {
            fetchCurrent()
        } catch (e: ApiException) {
            message = e.message
        }
    }

    private suspend fun fetchCurrent() {
        val photo = photos.firstOrNull()
        if (photo != null) {
            reference = picture { download { c.api.photo(photo.userId) } }
            return
        }
        val item = items.firstOrNull() ?: return
        if (item.hasEnrolmentPhoto) reference = picture { download { c.api.photo(item.userId) } }
        if (item.gesture != null) selfie = picture { download { c.api.selfie(item.checkinId) } }
    }

    fun decidePhoto(approve: Boolean) = act {
        val photo = photos.firstOrNull() ?: return@act
        api { c.api.decidePhoto(photo.userId, DecisionBody(approve)) }
        photos = photos.drop(1)
    }

    /** "match", "no_match" or "unsure". */
    fun decide(verdict: String) = act {
        val item = items.firstOrNull() ?: return@act
        api { c.api.decideReview(item.checkinId, VerdictBody(verdict)) }
        items = items.drop(1)
    }
}

@Composable
fun ReviewScreen(vm: ReviewViewModel, onBack: () -> Unit) {
    LaunchedEffect(Unit) { vm.load() }
    val showing = vm.photos.firstOrNull()?.userId ?: vm.items.firstOrNull()?.checkinId
    LaunchedEffect(showing) { vm.showCurrent() }
    DisposableEffect(Unit) { onDispose { vm.forgetPictures() } }
    Page("Review", onBack) {
        if (vm.busy) CircularProgressIndicator()
        ErrorText(vm.message)
        val photo = vm.photos.firstOrNull()
        val item = vm.items.firstOrNull()
        when {
            photo != null -> NewPhoto(vm, photo)
            item != null -> OneCheckin(vm, item)
            !vm.busy -> Text("Nothing is waiting for you. Your own check-ins and photo go to another rep or assistant.")
        }
        if (vm.waiting > 1) Text("${vm.waiting - 1} more after this", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Picture(title: String, image: ImageBitmap?, modifier: Modifier = Modifier, missing: String) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        if (image != null) {
            Image(image, contentDescription = title, modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f))
        } else {
            Text(missing, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun NewPhoto(vm: ReviewViewModel, p: PendingPhotoDto) {
    Section("New photo to approve") {
        Text(p.name ?: p.email, style = MaterialTheme.typography.titleMedium)
        Text(p.matricNo ?: p.email)
        Picture("Photo", vm.reference, Modifier.fillMaxWidth(), "Loading…")
        Text("Approve only if this is clearly the person named, taken live (not a picture of a picture).")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.decidePhoto(true) }, enabled = !vm.busy && vm.reference != null) { Text("Approve") }
            OutlinedButton(onClick = { vm.decidePhoto(false) }, enabled = !vm.busy) { Text("Reject") }
        }
    }
}

@Composable
private fun OneCheckin(vm: ReviewViewModel, item: ReviewItemDto) {
    Section("${item.courseCode} · ${dateTimeLabel(item.sessionStartedAt)}") {
        Text(item.name ?: item.email, style = MaterialTheme.typography.titleMedium)
        Text(item.matricNo ?: item.email)
        item.flags.forEach { Text("• ${reasonWords(it)}") }
        if (item.offline) Text("• Sent later, with no internet at the time")
        if (item.unsureCount > 0) Text("Another reviewer was unsure.")
        val gesture = Gesture.fromWire(item.gesture)
        if (item.gesture != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Picture("Their photo", vm.reference, Modifier.weight(1f), "No approved photo yet")
                Picture("Selfie now", vm.selfie, Modifier.weight(1f), "Loading…")
            }
            gesture?.let {
                Text("They were asked to: ${it.instruction.lowercase()}", style = MaterialTheme.typography.titleSmall)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // No matching a selfie that has not appeared yet.
            val seen = item.gesture == null || vm.selfie != null
            Button(onClick = { vm.decide("match") }, enabled = !vm.busy && seen) { Text("Match") }
            OutlinedButton(onClick = { vm.decide("no_match") }, enabled = !vm.busy) { Text("No match") }
            OutlinedButton(onClick = { vm.decide("unsure") }, enabled = !vm.busy) { Text("Unsure") }
        }
        Text("Match counts them present. No match does not.", style = MaterialTheme.typography.bodySmall)
    }
}
