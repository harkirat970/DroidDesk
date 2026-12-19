package dev.androix.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.androix.app.runtime.*

@Composable
internal fun WaylandOptions(state: RuntimeState, container: Boolean, link: (String) -> Unit,
                            rates: List<Int>, close: () -> Unit, launch: (String, String, String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("androix", 0) }
    var hz by remember { mutableIntStateOf(prefs.getInt("waylandHz", 0)) }
    val login = remember { Anland.directory(context).resolve("rootfs/etc/droiddesk-login").takeIf { it.isFile }?.readText()?.trim() }
    var username by remember { mutableStateOf(login ?: context.getSharedPreferences("androix", 0).getString("setupUser", "desktop").orEmpty()) }
    var action by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val installing = action == DebianService.INSTALL13
    val deleting = action == DebianService.REMOVE13
    val ready = state.waylandInstalled
    val enabled = !state.busy
    val heading = when {
        installing -> "Install Debian 13"
        deleting -> "Delete Debian 13?"
        action.isNotEmpty() -> if (login == null) "Register your account" else "Change password"
        else -> "Debian 13 · Anland"
    }
    AlertDialog(onDismissRequest = close, title = { Text(heading) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (deleting) {
                Text("This permanently deletes Debian 13, its files and its account. Debian 12 stays on your phone.")
            } else if (action.isNotEmpty()) {
                if (installing) {
                    Text("Download a 1.03 GB third-party GNOME Wayland image from Goldzxcbug on GitHub. Allow 8 GiB free. DroidDesk checks its SHA-256 before extracting it with root.")
                    TextButton(onClick = { link(Anland.SOURCE) }) { Text("View image source ↗") }
                }
                Text("Choose a Debian 13 username and sudo password of 8–128 characters.")
                OutlinedTextField(username, { username = it.take(31) }, singleLine = true, enabled = login == null,
                    isError = !AccountInput.validUsername(username), label = { Text("Username") })
                OutlinedTextField(password, { password = it }, singleLine = true,
                    label = { Text("New password") }, visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(repeat, { repeat = it }, singleLine = true,
                    label = { Text("Repeat password") }, visualTransformation = PasswordVisualTransformation())
            } else {
                Text(if (ready) "Installed · ${login ?: "Gold"} · GNOME Wayland" else "A separate ARM64 desktop. Your Debian 12 apps and files stay in the X11 workspace.")
                Text("Refresh rate", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (rate in listOf(0) + rates.filter { it >= 60 }) {
                        FilterChip(selected = rate == hz, onClick = {
                            hz = rate
                            prefs.edit().putInt("waylandHz", rate).apply()
                        }, label = { Text(if (rate == 0) "Auto" else "$rate Hz") })
                    }
                }
                Text("From the next start, root temporarily requests this minimum for the whole display while Anland is in front. Android may cap it. Auto leaves your settings alone.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("1. Install Anland 5.x and allow it root access. " +
                    (Anland.version(context)?.let { "Detected $it." } ?: "No companion detected."))
                TextButton(onClick = { link(Anland.RELEASES) }) { Text("Get Anland 5.24 ↗") }
                Text(if (container) "2. Enable GPU passthrough in Droidspaces options. Droidspaces starts its own daemon."
                    else "2. Install the anland-daemon module in your root manager and reboot. Chroot uses the default display socket.")
                Text("3. From Home, tap Start Debian 13, then Open Anland. Use this button each time so Anland connects to the right desktop.")
                Text("4. Return to DroidDesk to stop it. Start GNOME opens Debian 12 again.")
                Text("For calls, open Anland Settings → Connection. Turn on the camera and microphone switches, allow Android permissions and reconnect.")
                TextButton(onClick = {
                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .setClassName("com.anland.consumer", "com.anland.consumer.SettingsActivity")) }
                        .onFailure { link(Anland.GUIDE) }
                }) { Text("Open Anland Settings ↗") }
                TextButton(onClick = { link(Anland.GUIDE) }) { Text("Anland setup guide ↗") }
                if (!enabled) Text("Stop the current desktop before making changes.")
                else if (!ready && !state.installed) Text("Install the Droidspaces engine first for its XZ tools.")
                if (ready) TextButton(enabled = enabled, onClick = { action = DebianService.PASSWORD13 }) { Text(if (login == null) "Register your account" else "Change Debian 13 password") }
                if (state.waylandRemovable) TextButton(enabled = enabled, onClick = { action = DebianService.REMOVE13 }) {
                    Text(if (ready) "Delete Debian 13" else "Clear incomplete install", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }, confirmButton = {
        when {
            action.isNotEmpty() -> TextButton(enabled = enabled && (deleting || (password == repeat && AccountInput.validPassword(password) && AccountInput.validUsername(username))),
                onClick = { launch(action, if (deleting) "" else username, password) }) { Text(if (deleting) "Delete" else if (installing) "Install" else "Save") }
            ready -> TextButton(enabled = enabled, onClick = { launch(DebianService.START13, "", "") }) { Text("Start Debian 13") }
            else -> TextButton(enabled = enabled, onClick = { action = DebianService.INSTALL13 }) { Text("Install Debian 13") }
        }
    }, dismissButton = { TextButton(onClick = close) { Text(if (action.isEmpty()) "Done" else "Cancel") } })
}

@Composable
internal fun WaylandCard(installed: Boolean, start: () -> Unit) {
    Card(onClick = start, modifier = Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 164.dp)) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.debian13), null,
                Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Debian 13", style = MaterialTheme.typography.headlineMedium, color = androidx.compose.ui.graphics.Color.White)
                Text("Trixie · GNOME Wayland", color = androidx.compose.ui.graphics.Color(0xFFD3EFFF))
                Button(onClick = start, colors = ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color(0xFFD3EFFF),
                    contentColor = androidx.compose.ui.graphics.Color(0xFF04243A))) {
                    Text(if (installed) "Start Debian 13" else "Set up Debian 13")
                }
            }
        }
    }
}
