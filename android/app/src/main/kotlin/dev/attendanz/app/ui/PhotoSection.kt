package dev.attendanz.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
    Section("Your photo") {
        Text(
            when (vm.status) {
                "approved" -> "Approved. Your selfies are compared with it."
                "pending" -> "Sent. Waiting for your class rep or an assistant to approve it."
                "rejected" -> "Your photo was not accepted. Take another one, facing the camera in good light."
                "none" -> "Add one photo of your face, so your class rep can check your selfies against it."
                else -> "…"
            },
        )
        if (!consented) {
            Text("Agree to the new consent text (under Check in) first.")
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.status != null && vm.status != "approved") {
                    Button(onClick = onTake, enabled = !vm.busy) {
                        Text(if (vm.status == "none") "Take photo" else "Take a new one")
                    }
                }
                if (vm.status == "approved" || vm.status == "pending") {
                    TextButton(onClick = vm::delete, enabled = !vm.busy) { Text("Delete my photo") }
                }
            }
        }
        ErrorText(vm.message)
    }
}
