package dev.androix.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.androix.app.runtime.AccountInput
import dev.androix.app.runtime.DesktopResolution
import dev.androix.app.runtime.KeyringVault
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

@Composable
fun KeyringDialog(vault: KeyringVault, dismiss: () -> Unit, saved: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() },
        properties = androidx.compose.ui.window.DialogProperties(securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn),
        title = { Text("Unlock GNOME keyring") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Enter the password you set for the default keyring. It may differ from your Debian password. Anyone who can open your desktop can use its saved logins.")
                OutlinedTextField(secret, { secret = it.take(512) }, label = { Text("Keyring password") },
                    singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Text(if (failed) "Couldn’t save the password on this phone." else "DroidDesk will try it when you next start GNOME.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = secret.isNotEmpty() && !busy, onClick = {
            busy = true
            val input = secret
            scope.launch {
                failed = withContext(Dispatchers.IO) { runCatching { vault.save(context, input) }.isFailure }
                secret = ""
                busy = false
                if (!failed) saved()
            }
        }) { Text("Remember") } },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text("Cancel") } })
}

@Composable
fun AccountDialog(currentUser: String?, proot: Boolean, onDismiss: () -> Unit, suggested: String, onSave: (String, String) -> Unit) {
    var username by remember { mutableStateOf(currentUser ?: suggested) }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    val valid = AccountInput.validUsername(username) && AccountInput.validPassword(password) && password == confirmation
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (currentUser == null) "Your Debian account" else "Change Debian password") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(username, { username = it.take(31) }, enabled = currentUser == null,
                    label = { Text("Username") }, singleLine = true,
                    isError = username.isNotEmpty() && !AccountInput.validUsername(username),
                    supportingText = { Text("Lowercase letters, numbers, hyphens and underscores.") })
                OutlinedTextField(password, { password = it.take(128) }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                OutlinedTextField(confirmation, { confirmation = it.take(128) }, label = { Text("Confirm password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = confirmation.isNotEmpty() && confirmation != password)
                Text(if (proot) "8–128 characters. PRoot emulates Linux permissions; it cannot provide real user isolation."
                    else "Use this password for sudo and installing apps in Debian. Your files stay in your home folder.", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(enabled = valid, onClick = { onSave(username, password); password = ""; confirmation = "" }) { Text("Save account") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun DisplayOptions(title: String, options: List<Int>, current: Int, format: (Int) -> String,
                   hint: String, dismiss: () -> Unit, select: (Int) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(hint, style = MaterialTheme.typography.bodySmall)
            for (value in options) {
                TextButton(onClick = { select(value); dismiss() }, modifier = Modifier.fillMaxWidth()) {
                    RadioButton(selected = current == value, onClick = null)
                    Spacer(Modifier.width(10.dp))
                    Text(format(value), Modifier.weight(1f))
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Close") } })
}

@Composable
fun ResolutionDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val presets = listOf("1280x720", "1600x900", "1920x1080")
    val modes = listOf("native", "balanced") + presets
    var choice by remember { mutableStateOf(if (current in modes) current else "custom") }
    var width by remember { mutableStateOf(DesktopResolution.parse(current)?.width?.toString() ?: "1920") }
    var height by remember { mutableStateOf(DesktopResolution.parse(current)?.height?.toString() ?: "1080") }
    val selected = if (choice == "custom") "${width}x$height" else choice
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Desktop resolution") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (option in modes + "custom") {
                TextButton(onClick = { choice = option }, modifier = Modifier.fillMaxWidth()) {
                    RadioButton(selected = choice == option, onClick = null)
                    Spacer(Modifier.width(10.dp))
                    Text(when(option) { "native" -> "Native · landscape"; "balanced" -> "Balanced · landscape"; "custom" -> "Custom"; else -> option.replace("x", " × ") }, Modifier.weight(1f))
                }
            }
            if (choice == "custom") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(width, { width = it.filter(Char::isDigit).take(4) }, label = { Text("Width") }, singleLine = true,
                    modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(height, { height = it.filter(Char::isDigit).take(4) }, label = { Text("Height") }, singleLine = true,
                    modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            Text(if (choice == "native") "Full phone resolution, fixed in landscape for the session. Rotation, fullscreen and the keyboard only scale the view. Applies next session."
                else if (choice == "balanced") "Uses your phone’s aspect ratio at up to 720p for smoother rendering. Applies next session."
                else "Fixed for the session. Applies next session. Up to 4096 pixels per side and 8 megapixels.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(enabled = DesktopResolution.valid(selected), onClick = { onSave(selected) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
