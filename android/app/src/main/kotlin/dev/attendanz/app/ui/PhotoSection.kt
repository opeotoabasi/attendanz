package dev.attendanz.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.attendanz.app.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import dev.attendanz.app.AppContainer
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.PhotoBody
import dev.attendanz.app.net.api
import dev.attendanz.core.CheckinFields

/** The student's enrolment photo: what selfies are compared with, by eye (ADR 0020). */
class PhotoViewModel(private val c: AppContainer) : ActionViewModel() {
    /** "none", "pending", "approved", "rejected", or null while unknown. */
    var status by mutableStateOf<String?>(null)
        private set

    fun load() = act { status = api { c.api.myPhoto() }.status }

    fun submit(photo: ByteArray) = act {
        status = api { c.api.submitPhoto(PhotoBody(CheckinFields.b64(photo))) }.status
    }

    fun delete() = act {
        val r = api { c.api.deletePhoto() }
        if (!r.isSuccessful) throw ApiException(r.code(), "The photo could not be deleted.")
        status = "none"
    }
}

@Composable
fun PhotoSection(vm: PhotoViewModel, consented: Boolean, onTake: () -> Unit) {
    Section("") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconBadge(R.drawable.ic_image, tint = App.colors.inkSoft, background = App.colors.sunken, size = 52.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (vm.status) {
                    "approved" -> StatusPill("Approved", Status.PRESENT)
                    "pending" -> StatusPill("Pending", Status.REVIEW)
                    "rejected" -> StatusPill("Rejected", Status.REFUSED)
                    else -> Unit
                }
                Hint(
                    when (vm.status) {
                        "approved" -> "Your selfies are compared with it."
                        "pending" -> "Waiting for your class rep."
                        "rejected" -> "Your class rep did not accept this photo. Take another, facing the camera in good light."
                        "none" -> "You have no photo yet. Add one so your class rep can check your selfies."
                        else -> "…"
                    },
                )
            }
        }
        if (!consented) {
            Notice("Agree to the new privacy text (on Home) first.", NoticeKind.INFO)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.status != null && vm.status != "approved" && vm.status != "pending") {
                    PrimaryButton(onClick = onTake, enabled = !vm.busy, modifier = Modifier.weight(1f)) {
                        ButtonLabel(if (vm.status == "none") "Take photo" else "Take a new one")
                    }
                }
                if (vm.status == "approved") {
                    SecondaryButton(onClick = onTake, enabled = false, modifier = Modifier.weight(1f)) { ButtonLabel("Take a new one") }
                }
                if (vm.status == "approved" || vm.status == "pending") {
                    SecondaryButton(onClick = vm::delete, enabled = !vm.busy, danger = true, modifier = Modifier.weight(1f)) { ButtonLabel("Delete my photo") }
                }
            }
            if (vm.status == "approved") Hint("To change an approved photo, delete it first.")
        }
        ErrorText(vm.message)
    }
}
