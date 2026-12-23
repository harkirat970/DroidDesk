package dev.androix.app

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.androix.app.runtime.AccountInput
import dev.androix.app.runtime.DesktopResolution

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
    val arm64 = "arm64-v8a" in android.os.Build.SUPPORTED_ABIS
    val canUseAnland = mode != "PROOT" && arm64
    val wayland = canUseAnland && prefer13
    val existing = remember(mode, wayland) {
        root.resolve(when { wayland -> "debian13/installed"; mode == "PROOT" -> "debian-proot/installed"; else -> "debian/installed" }).isFile
    }
    val motion = LocalDeskMotion.current
    val back: () -> Unit = { if (step > 0) step-- else dismiss() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DroidDeskTheme(theme) {
            val focus = LocalFocusManager.current
            val page = updateTransition(step, label = "Setup")
            val next: () -> Unit = {
                // Prevent two taps on the same action from skipping a page.
                if (page.currentState == step) {
                    if (!existing && step < 3) step++
                    else if (existing || AccountInput.validUsername(username)) {
                        focus.clearFocus()
                        finish(SetupChoices(mode, theme, resolution, awake, touch, username, extras.toSet(), wayland))
                    }
                }
            }
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                BoxWithConstraints(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                    val short = maxHeight < 440.dp
                    val editing = maxHeight < 240.dp && step == 3 && WindowInsets.ime.getBottom(LocalDensity.current) > 0
                    Column(Modifier.widthIn(max = 596.dp).fillMaxSize().padding(horizontal = if (maxWidth < 360.dp) 16.dp else 22.dp)) {
                        if (!editing) SetupHeader(step, motion) {
                            focus.clearFocus()
                            back()
                        }
                        page.AnimatedContent(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            transitionSpec = {
                                val dir = if (targetState > initialState) 1 else -1
                                if (!motion) EnterTransition.None togetherWith ExitTransition.None
                                else (fadeIn(tween(170, delayMillis = 60)) +
                                    slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { dir * it / 9 })
                                    .togetherWith(fadeOut(tween(120)) + slideOutHorizontally(tween(200)) { -dir * it / 14 })
                            }
                        ) { index ->
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = if (short) 10.dp else 18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (!editing) Text(
                                    when (index) {
                                        0 -> "Welcome to DroidDesk"
                                        1 -> "Make it yours"
                                        2 -> "Choose your apps"
                                        else -> "Your Debian account"
                                    },
                                    modifier = Modifier.semantics { heading() },
                                    fontSize = if (short) 24.sp else 30.sp,
                                    lineHeight = if (short) 29.sp else 35.sp,
                                    letterSpacing = (-.6).sp, fontWeight = FontWeight.Bold
                                )
                                when (index) {
                                    0 -> {
                                        SetupNote("Choose how to run Debian on your phone.")
                                        SetupGroup {
                                            Choice(Icons.Rounded.PhoneAndroid, "PRoot", "Debian 12 without root. Some features are limited.", mode == "PROOT") { mode = "PROOT" }
                                            Choice(Icons.Rounded.Bolt, "Chroot", "Recommended for rooted phones.", mode == "ROOTED") { mode = "ROOTED" }
                                            Choice(Icons.Rounded.Layers, "Droidspaces", "Needs root, the Droidspaces engine and a compatible kernel.", mode == "DROIDSPACES") { mode = "DROIDSPACES" }
                                        }
                                        if (canUseAnland) SetupGroup("Desktop") {
                                            Choice(Icons.Rounded.DesktopWindows, "Debian 13 · Anland", "For compatible Adreno phones with Anland 5.x.", wayland) { prefer13 = true }
                                            Choice(Icons.Rounded.Laptop, "Debian 12 · X11", "Opens inside DroidDesk.", !wayland) { prefer13 = false }
                                        }
                                        if (existing) SetupNote("Already installed. Your files and settings will stay in place.")
                                    }
                                    1 -> {
                                        SetupGroup("Appearance") {
                                            Choice(Icons.Rounded.DarkMode, "Liquid Black", "Deep black with glass controls", theme == Appearance.GLASS) { theme = Appearance.GLASS }
                                            Choice(Icons.Rounded.Palette, "Material You", "Follow system colors", theme == Appearance.MATERIAL) { theme = Appearance.MATERIAL }
                                        }
                                        if (wayland) SetupNote("Anland manages touch and resolution. GNOME starts at 200% on supported displays.")
                                        else {
                                            SetupGroup("Resolution") {
                                                Choice(Icons.Rounded.Tune, "Balanced", "Up to 720p for smoother motion", resolution == "balanced") { resolution = "balanced" }
                                                Choice(Icons.Rounded.Fullscreen, "Native", "Full landscape resolution", resolution == "native") { resolution = "native" }
                                                if (DesktopResolution.parse(initial.resolution) != null) {
                                                    Choice(Icons.Rounded.AspectRatio, "Custom", initial.resolution.replace("x", " × "), resolution == initial.resolution) { resolution = initial.resolution }
                                                }
                                            }
                                            Choice(Icons.Rounded.TouchApp, "Direct touch", "Use tablet gestures", touch, multiple = true) { touch = !touch }
                                        }
                                        Choice(Icons.Rounded.WbSunny, "Keep screen awake", "While DroidDesk is visible", awake, multiple = true) { awake = !awake }
                                    }
                                    2 -> {
                                        SetupNote(if (wayland) "Chrome and Firefox are included. Codecs install at startup."
                                            else "Firefox, VLC, Files, Terminal and the package installer are included.")
                                        for ((id, label, detail) in listOf(
                                            Triple("office", "LibreOffice", "Writer and Calc"),
                                            Triple("gimp", "GIMP", "Image editor"),
                                            Triple("gedit", "gedit", "Text editor"),
                                            Triple("steam", "Steam ARM64", "Experimental client from Valve")
                                        )) {
                                            if (id == "steam" && !arm64) continue
                                            val icon = when (id) {
                                                "office" -> Icons.Rounded.Description
                                                "gimp" -> Icons.Rounded.Brush
                                                "gedit" -> Icons.Rounded.Edit
                                                else -> Icons.Rounded.SportsEsports
                                            }
                                            Choice(icon, label, detail, id in extras, multiple = true) {
                                                extras = if (id in extras) extras - id else extras + id
                                            }
                                        }
                                        SetupNote("These apps are optional and use extra storage.")
                                    }
                                    3 -> {
                                        val valid = AccountInput.validUsername(username)
                                        OutlinedTextField(username, { username = it.take(31) }, Modifier.fillMaxWidth(),
                                            singleLine = true, label = { Text("Username") }, isError = !valid,
                                            shape = RoundedCornerShape(18.dp),
                                            leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                                                autoCorrectEnabled = false, imeAction = ImeAction.Done),
                                            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                                            supportingText = {
                                                Text(when {
                                                    username.isBlank() -> "Enter a username."
                                                    !valid && username.matches(Regex("[a-z][a-z0-9_-]*")) -> "This username is reserved. Choose another."
                                                    else -> "Start with a lowercase letter. Use lowercase letters, digits, hyphens or underscores."
                                                })
                                            })
                                        val runtime = when (mode) { "PROOT" -> "PRoot"; "DROIDSPACES" -> "Droidspaces"; else -> "Chroot" }
                                        val desktop = if (wayland) "Debian 13 · Anland" else "Debian 12 · X11"
                                        val selected = extras.map { when (it) {
                                            "office" -> "LibreOffice"; "gedit" -> "gedit"; "steam" -> "Steam ARM64"; "gimp" -> "GIMP"; else -> it
                                        } }
                                        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f)) {
                                            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text("$desktop · $runtime", fontWeight = FontWeight.SemiBold)
                                                SetupNote(if (selected.isEmpty()) "Standard apps" else "Standard apps plus ${selected.joinToString()}")
                                            }
                                        }
                                        SetupNote("You’ll choose a sudo password during setup. Downloads start only after you confirm.")
                                    }
                                }
                            }
                        }
                        if (!editing) Button(
                            onClick = next, enabled = step != 3 || AccountInput.validUsername(username),
                            modifier = Modifier.fillMaxWidth().padding(vertical = if (short) 5.dp else 12.dp).heightIn(min = 52.dp)
                        ) {
                            Text(when { existing -> "Open workspace"; step == 3 -> "Review installation"; else -> "Continue" })
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(19.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupHeader(step: Int, motion: Boolean, back: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (step == 0) TextButton(onClick = back) { Text("Later") }
        else IconButton(onClick = back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Spacer(Modifier.weight(1f))
        Icon(painterResource(R.drawable.debian_swirl), null, tint = colors.secondary, modifier = Modifier.size(34.dp))
        Text("Step ${step + 1} of 4", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(4) { index ->
            val tint by animateColorAsState(
                if (index <= step) colors.secondary else colors.onSurface.copy(alpha = .13f),
                tween(if (motion) 230 else 0), label = "Step progress"
            )
            Box(Modifier.weight(1f).height(4.dp).background(tint, RoundedCornerShape(4.dp)))
        }
    }
}

@Composable
private fun SetupGroup(label: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (label != null) Text(label, modifier = Modifier.padding(top = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun SetupNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Choice(icon: ImageVector, title: String, detail: String, selected: Boolean, multiple: Boolean = false, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val duration = if (LocalDeskMotion.current) 180 else 0
    val background by animateColorAsState(
        if (selected) colors.secondary.copy(alpha = .15f) else colors.surface,
        tween(duration), label = "Choice surface"
    )
    val outline by animateColorAsState(
        if (selected) colors.secondary.copy(alpha = .60f) else colors.onSurface.copy(alpha = .10f),
        tween(duration), label = "Choice border"
    )
    val action = if (multiple) Modifier.toggleable(selected, role = Role.Checkbox) { choose() }
        else Modifier.selectable(selected, role = Role.RadioButton, onClick = choose)
    Surface(shape = RoundedCornerShape(20.dp), color = background, contentColor = colors.onSurface,
        border = BorderStroke(1.dp, outline)) {
        Row(Modifier.fillMaxWidth().then(action).padding(horizontal = 16.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (selected) colors.secondary else colors.onSurfaceVariant, modifier = Modifier.size(23.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (multiple) Checkbox(selected, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = colors.secondary,
                checkmarkColor = contentColorFor(colors.secondary)))
            else RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = colors.secondary))
        }
    }
}
