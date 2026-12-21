package dev.androix.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.androix.app.runtime.AccountInput

data class SetupChoices(
    val mode: String, val appearance: Appearance, val resolution: String,
    val awake: Boolean, val touch: Boolean, val username: String, val extras: Set<String>, val wayland: Boolean = false
)

@Composable
fun FirstRun(initial: SetupChoices, dismiss: () -> Unit, finish: (SetupChoices) -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var mode by rememberSaveable { mutableStateOf(initial.mode) }
    var theme by rememberSaveable { mutableStateOf(initial.appearance) }
    var resolution by rememberSaveable { mutableStateOf(initial.resolution) }
    var awake by rememberSaveable { mutableStateOf(initial.awake) }
    var touch by rememberSaveable { mutableStateOf(initial.touch) }
    var username by rememberSaveable { mutableStateOf(initial.username) }
    var extras by rememberSaveable { mutableStateOf(initial.extras.toList()) }
    val root = LocalContext.current.noBackupFilesDir
    var prefer13 by rememberSaveable { mutableStateOf(initial.wayland) }
    val wayland = mode != "PROOT" && prefer13 && "arm64-v8a" in android.os.Build.SUPPORTED_ABIS
    val existing = remember(mode, wayland) {
        root.resolve(when { wayland -> "debian13/installed"; mode == "PROOT" -> "debian-proot/installed"; else -> "debian/installed" }).isFile
    }
    val titles = listOf("Welcome to DroidDesk", "Make it yours", "Choose your apps", "Your Debian account")
    val back: () -> Unit = { if (step > 0) step-- else dismiss() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DroidDeskTheme(theme) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.safeDrawingPadding().imePadding().widthIn(max = 580.dp).padding(horizontal = 22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = back) { Text(if (step == 0) "Later" else "Back") }
                        Spacer(Modifier.weight(1f))
                        Text("${step + 1} / 4", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    LinearProgressIndicator(progress = { (step + 1) / 4f }, modifier = Modifier.fillMaxWidth())
                    AnimatedContent(step, modifier = Modifier.weight(1f), label = "Setup") { index ->
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(titles[index], fontSize = 30.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold)
                            when (index) {
                                0 -> {
                                    Text("Choose how Debian and GNOME run on this phone.")
                                    Choice("PRoot", "Works without root. Some Linux features are limited.", mode == "PROOT") { mode = "PROOT" }
                                    Choice("Chroot", "Requires root. Recommended for a rooted phone.", mode == "ROOTED") { mode = "ROOTED" }
                                    Choice("Droidspaces", "Requires the Droidspaces engine and a compatible kernel.", mode == "DROIDSPACES") { mode = "DROIDSPACES" }
                                    if (mode != "PROOT" && "arm64-v8a" in android.os.Build.SUPPORTED_ABIS) {
                                        Text("Desktop")
                                        Choice("Debian 13 · Anland", "Recommended for compatible Adreno phones. Requires Anland 5.x.", wayland) { prefer13 = true }
                                        Choice("Debian 12 · X11", "Embedded desktop, no display app needed.", !wayland) { prefer13 = false }
                                    }
                                    if (existing) Text("This workspace is already installed. Open it to keep your files and settings.")
                                }
                                1 -> {
                                    Choice("Liquid Black", "Black background and glass controls", theme == Appearance.GLASS) { theme = Appearance.GLASS }
                                    Choice("Material You", "System colors", theme == Appearance.MATERIAL) { theme = Appearance.MATERIAL }
                                    if (wayland) Text("Anland controls touch and resolution. GNOME starts at 200% on supported phone displays.")
                                    else {
                                    Choice("Balanced", "Smoother motion at up to 720p", resolution == "balanced") { resolution = "balanced" }
                                    Choice("Native", "Full landscape resolution", resolution == "native") { resolution = "native" }
                                    Choice("Direct touch", "Enable tablet gestures", touch, true) { touch = !touch }
                                    }
                                    Choice("Keep screen awake", "While DroidDesk is visible", awake, true) { awake = !awake }
                                }
                                2 -> {
                                    Text(if (wayland) "GNOME, Chrome and Firefox are included. Codecs install at startup." else "Firefox, VLC, Files, Terminal and the package installer are included. Extra apps take more space.")
                                    for ((id, label, detail) in listOf(
                                        Triple("office", "LibreOffice", "Writer and Calc"),
                                        Triple("gimp", "GIMP", "Image editor"),
                                        Triple("gedit", "gedit", "Text editor")
                                    )) Choice(label, detail, id in extras, true) {
                                        extras = if (id in extras) extras - id else extras + id
                                    }
                                    if ("arm64-v8a" in android.os.Build.SUPPORTED_ABIS)
                                        Choice("Steam ARM64", "Experimental · download the client from Valve", "steam" in extras, true) {
                                            extras = if ("steam" in extras) extras - "steam" else extras + "steam"
                                        }
                                }
                                3 -> {
                                    val valid = AccountInput.validUsername(username)
                                    OutlinedTextField(username, { username = it.take(31) }, Modifier.fillMaxWidth(),
                                        singleLine = true, label = { Text("Username") }, isError = !valid,
                                        supportingText = { Text("Start with a lowercase letter. Use letters, digits, hyphens or underscores.") })
                                    Text("Choose a password for this account and sudo during installation.")
                                    Text("The next screen asks for download approval. Downloads begin after confirmation.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Button(onClick = {
                        if (!existing && step < 3) step++
                        else finish(SetupChoices(mode, theme, resolution, awake, touch, username, extras.toSet(), wayland))
                    }, enabled = step != 3 || AccountInput.validUsername(username),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 50.dp)) {
                        Text(when { existing -> "Open workspace"; step == 3 -> "Review installation"; else -> "Continue" })
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(title: String, detail: String, selected: Boolean, multiple: Boolean = false, choose: () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = if (selected) MaterialTheme.colorScheme.secondary.copy(alpha = .18f)
        else MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().clickable(onClick = choose).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            if (multiple) Checkbox(selected, onCheckedChange = null) else RadioButton(selected, onClick = null)
        }
    }
}
