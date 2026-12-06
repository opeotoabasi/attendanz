package dev.attendanz.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import dev.attendanz.app.net.ServerAddress

/**
 * Testing builds only: point the app at another server, such as a temporary tunnel address.
 * Shows nothing in a release build.
 */
@Composable
fun ServerAddressCard(address: ServerAddress, onChange: (String) -> String?) {
    if (!address.editable) return
    var text by remember { mutableStateOf(address.text) }
    var result by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    Section("Server address (testing build)") {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                result = null
            },
            label = { Text("Server") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = {
            val problem = onChange(text)
            failed = problem != null
            result = problem ?: "Saved. The app now uses ${address.text}"
            if (problem == null) text = address.text
        }) { Text("Use this address") }
        result?.let {
            Text(it, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        }
    }
}
