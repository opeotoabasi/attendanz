package dev.attendanz.app.ui

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedContent
import dev.attendanz.app.R
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
    val reduced = LocalReducedMotion.current
    Page("Review", onBack, subtitle = if (vm.waiting > 1) "${vm.waiting - 1} more after this" else null) {
        ErrorText(vm.message)
        // Each decision slides the item away and the next one in.
        AnimatedContent(
            targetState = showing,
            transitionSpec = {
                if (reduced) {
                    fadeIn(tween(100)) togetherWith fadeOut(tween(100))
                } else {
                    (slideInHorizontally(tween(320, easing = EnterEasing)) { it / 3 } + fadeIn(tween(320))) togetherWith
                        (slideOutHorizontally(tween(220, easing = ExitEasing)) { -it / 3 } + fadeOut(tween(220)))
                }
            },
            label = "review",
        ) { key ->
            val photo = vm.photos.firstOrNull()
            val item = vm.items.firstOrNull()
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    key == null && vm.busy -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = App.colors.signal)
                    }
                    photo != null -> NewPhoto(vm, photo)
                    item != null -> OneCheckin(vm, item)
                    else -> EmptyStateDone()
                }
            }
        }
    }
}

@Composable
private fun EmptyStateDone() {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(140.dp), contentAlignment = Alignment.Center) {
            SignalRings(active = false, modifier = Modifier.fillMaxSize(), color = App.colors.present)
            Box(Modifier.size(64.dp).clip(CircleShape).background(App.colors.present), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(28.dp), tint = App.colors.surface)
            }
        }
        Text("Nothing is waiting for you", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text("Your own check-ins and photo go to another rep.", style = MaterialTheme.typography.bodyMedium, color = App.colors.inkSoft, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Picture(title: String, image: ImageBitmap?, modifier: Modifier = Modifier, missing: String, tint: Color) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GroupLabel(title, Modifier.padding(start = 0.dp))
        Box(
            Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(tint),
            contentAlignment = Alignment.Center,
        ) {
            if (image != null) {
                Image(image, contentDescription = title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_image), null, Modifier.size(28.dp), tint = App.colors.inkSoft)
                    Hint(missing, align = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun NewPhoto(vm: ReviewViewModel, p: PendingPhotoDto) {
    Section("") {
        StatusPill("New photo", Status.INFO, icon = R.drawable.ic_image)
        Text(p.name ?: p.email.substringBefore('@'), style = MaterialTheme.typography.headlineSmall)
        Hint(p.matricNo ?: "")
        Picture("Photo", vm.reference, Modifier.fillMaxWidth(), "Loading…", App.colors.sunken)
        Text("Approve only if this is clearly the person named, taken live (not a picture of a picture).", style = MaterialTheme.typography.bodyMedium)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PrimaryButton(onClick = { vm.decidePhoto(true) }, enabled = !vm.busy && vm.reference != null, tone = Tone.PRESENT, modifier = Modifier.weight(1f)) { ButtonLabel("Approve") }
        SecondaryButton(onClick = { vm.decidePhoto(false) }, enabled = !vm.busy, danger = true, modifier = Modifier.weight(1f)) { ButtonLabel("Reject") }
    }
}

@Composable
private fun OneCheckin(vm: ReviewViewModel, item: ReviewItemDto) {
    Section("") {
        Hint("${item.courseCode} · ${dateTimeLabel(item.sessionStartedAt)}")
        Text(item.name ?: item.email.substringBefore('@'), style = MaterialTheme.typography.headlineSmall)
        Hint(item.matricNo ?: "")
        item.flags.forEach { Text("• ${reasonWords(it)}", style = MaterialTheme.typography.bodyMedium, color = App.colors.review) }
        if (item.offline) Text("• Sent later, with no internet at the time", style = MaterialTheme.typography.bodyMedium, color = App.colors.review)
        if (item.unsureCount > 0) Notice("Another reviewer was unsure.", NoticeKind.WARNING)
    }
    val gesture = Gesture.fromWire(item.gesture)
    if (item.gesture != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Picture("Their photo", vm.reference, Modifier.weight(1f), if (item.hasEnrolmentPhoto) "Loading…" else "No approved photo yet", App.colors.sunken)
            Picture("Selfie now", vm.selfie, Modifier.weight(1f), "Loading…", App.colors.signalTint)
        }
        gesture?.let {
            Notice(it.instruction.lowercase(), NoticeKind.INFO, title = "They were asked to:", icon = R.drawable.ic_eye)
        }
    }
    // No matching a selfie that has not appeared yet.
    val seen = item.gesture == null || vm.selfie != null
    PrimaryButton(onClick = { vm.decide("match") }, enabled = !vm.busy && seen, tone = Tone.PRESENT, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Match") }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SecondaryButton(onClick = { vm.decide("no_match") }, enabled = !vm.busy, danger = true, modifier = Modifier.weight(1f)) { ButtonLabel("No match") }
        SecondaryButton(onClick = { vm.decide("unsure") }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { ButtonLabel("Unsure") }
    }
    Hint("Match counts them present. No match does not.", Modifier.fillMaxWidth(), align = TextAlign.Center)
}
