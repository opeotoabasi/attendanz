package dev.attendanz.app.ui

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.attendanz.app.BuildConfig
import dev.attendanz.app.R
import dev.attendanz.core.TapSequence

/** How the app looks, what it keeps about you, and help. [notices] and [extra] are optional rows. */
@Composable
fun SettingsScreen(
    theme: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    onPrivacy: () -> Unit,
    onAbout: () -> Unit,
    onBack: () -> Unit,
    onTour: () -> Unit = {},
    notices: @Composable () -> Unit = {},
    plan: @Composable () -> Unit = {},
    extra: @Composable () -> Unit = {},
) {
    Page("Settings", onBack) {
        GroupLabel("Appearance")
        SegmentedChoice(ThemeMode.entries.map { it.label }, theme.ordinal) { onTheme(ThemeMode.entries[it]) }
        plan()
        notices()
        GroupLabel("Privacy and help")
        GroupCard {
            ListRow("See how it works", subtitle = "A tour with sample data", leading = { IconBadge(R.drawable.ic_eye) }, onClick = onTour)
            RowDivider()
            ListRow("Privacy and data", subtitle = "What is kept, and who sees it", leading = { IconBadge(R.drawable.ic_lock) }, onClick = onPrivacy)
            RowDivider()
            ListRow("About and help", subtitle = "Version and licences", leading = { IconBadge(R.drawable.ic_info) }, onClick = onAbout)
        }
        extra()
    }
}

/** The text agreed to at sign-up, readable again, and the outside services that handle some of it. */
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    Page("Privacy and data", onBack) {
        Section("What you agreed to") {
            ConsentParagraph(R.drawable.ic_lock, "Data we keep", CONSENT_TEXT)
            ConsentParagraph(R.drawable.ic_speaker, "Sound and camera", CONSENT_SOUND_QR_TEXT)
            ConsentParagraph(R.drawable.ic_image, "Photos of your face", CONSENT_PHOTO_TEXT)
        }
        Section("Others who handle some of it") {
            Text(
                "Brevo, in France, sends your sign-in code, so it receives your email address. " +
                    "If you tap the button in that email, it also sees when.\n\n" +
                    "If you turn on class notifications, Google delivers them: it receives an ID for " +
                    "your phone, and the course and closing time of each notice.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private val LICENCES = listOf(
    "Bricolage Grotesque (titles)" to "BricolageGrotesque-OFL.txt",
    "IBM Plex Sans (text)" to "IBMPlexSans-OFL.txt",
    "IBM Plex Mono (facts)" to "IBMPlexMono-OFL.txt",
    "Material Icons" to "MaterialIcons-Apache-2.0.txt",
)

@Composable
fun AboutScreen(onBack: () -> Unit, onAdmin: () -> Unit = {}) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    // Five quick taps on the version open the stats screen. This only hides the way in: the
    // server decides who may see anything (ADR 0035).
    val taps = remember { TapSequence() }
    Page("About and help", onBack) {
        GroupCard {
            ListRow("Attendanz", subtitle = "Right place. Right person.")
            RowDivider()
            ListRow(
                BuildConfig.VERSION_NAME,
                Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    if (taps.tap(SystemClock.elapsedRealtime())) onAdmin()
                },
                subtitle = "Version",
            )
        }
        Section("Something wrong?") {
            Text(
                "Tell your class rep. They can see your check-ins and mark you present by hand.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        GroupLabel("Fonts and icons")
        GroupCard {
            LICENCES.forEachIndexed { i, (name, file) ->
                if (i > 0) RowDivider()
                ListRow(name, subtitle = if (open == file) "Hide the licence" else "Show the licence", onClick = { open = file.takeIf { open != file } })
                if (open == file) {
                    val text = remember(file) { context.assets.open(file).bufferedReader().use { it.readText() } }
                    Mono(text, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), size = 11.sp)
                }
            }
        }
    }
}
