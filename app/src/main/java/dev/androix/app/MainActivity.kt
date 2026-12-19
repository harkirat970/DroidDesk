package dev.androix.app

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.androix.app.runtime.*
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        return adjustDesktopVolume(event, true) || super.onKeyDown(keyCode, event)
    }
    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        return adjustDesktopVolume(event, false) || super.onKeyUp(keyCode, event)
    }
    private fun adjustDesktopVolume(event: android.view.KeyEvent, down: Boolean): Boolean {
        val direction = when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_UP -> 1
            android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            else -> return false
        }
        return DesktopMedia.volumeKeys?.invoke(direction, down) == true
    }
    override fun onStart() { super.onStart(); RuntimeStore.visible = true }
    override fun onStop() { RuntimeStore.visible = false; DesktopMedia.stopSharing(); super.onStop() }
    private var desktopExitRequest by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        if (intent?.action == EXIT_FULLSCREEN) desktopExitRequest++
        setContent { DroidDeskApp(desktopExitRequest) }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == EXIT_FULLSCREEN) desktopExitRequest++
    }
    companion object { const val EXIT_FULLSCREEN = "dev.androix.EXIT_FULLSCREEN" }
}

private enum class Page(val title: String, val icon: ImageVector) {
    HOME("Home", Icons.Outlined.Home), DESKTOP("Desktop", Icons.Outlined.DesktopWindows),
    SETTINGS("Settings", Icons.Outlined.Settings), SHELL("Shell", Icons.Outlined.Terminal),
    DEVICE("This phone", Icons.Rounded.Memory), APPEARANCE("Appearance", Icons.Rounded.Palette), VM("KVM", Icons.Rounded.Layers), LOGS("Activity", Icons.Rounded.ReceiptLong)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DroidDeskApp(desktopExitRequest: Int) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("androix", Context.MODE_PRIVATE) }
    var appearance by remember { mutableStateOf(runCatching { Appearance.valueOf(prefs.getString("appearance", "GLASS")!!) }.getOrDefault(Appearance.GLASS)) }
    var reduced by remember { mutableStateOf(prefs.getBoolean("reduceGlass", false)) }
    var keepAwake by remember { mutableStateOf(prefs.getBoolean("keepAwake", false)) }
    val activityWindow = (context as ComponentActivity).window
    DisposableEffect(activityWindow, keepAwake) {
        val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (keepAwake) activityWindow.addFlags(flag) else activityWindow.clearFlags(flag)
        onDispose { activityWindow.clearFlags(flag) }
    }
    var resolution by remember { mutableStateOf(prefs.getString("resolution", "balanced")!!) }
    val rates = remember {
        val display = activityWindow.windowManager.defaultDisplay
        val mode = display.mode
        DesktopResolution.refreshRates(mode.physicalWidth, mode.physicalHeight,
            display.supportedModes.map { Triple(it.physicalWidth, it.physicalHeight, it.refreshRate) })
    }
    var refresh by remember { mutableIntStateOf(prefs.getInt("refresh", 0).takeIf { it in rates } ?: 0) }
    var zoom by remember { mutableIntStateOf(prefs.getInt("zoom", 100).takeIf { it in DesktopResolution.scales } ?: 100) }
    var sound by remember { mutableStateOf(prefs.getBoolean("audio", true)) }
    var linkedVolume by remember { mutableStateOf(prefs.getBoolean("linkedVolume", true)) }
    var directTouch by remember { mutableStateOf(prefs.getBoolean("directTouch", true)) }
    var debianKeyboard by remember { mutableStateOf(prefs.getBoolean("debianKeyboard", false)) }
    var captureKeyboard by remember { mutableStateOf(prefs.getBoolean("captureKeyboard", false)) }
    var exclusiveKeyboard by remember { mutableStateOf(prefs.getBoolean("exclusiveKeyboard", false)) }
    var runtimeMode by remember { mutableStateOf(RuntimeStore.mode(context)) }
    val vault = KeyringVault.forMode(runtimeMode == "DROIDSPACES")
    var unlockKeyring by remember(vault) { mutableStateOf(vault.saved(context)) }
    var keyringSheet by remember { mutableStateOf(false) }
    fun openLink(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            android.widget.Toast.makeText(context, "No browser available", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    var clipboardSharing by remember { mutableStateOf(prefs.getBoolean("clipboard", false)) }
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var keyboardRequest by remember { mutableIntStateOf(0) }
    var report by remember { mutableStateOf<DeviceReport?>(null) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var setup by rememberSaveable {
        mutableStateOf(!prefs.getBoolean("setupSeen", false) && !RuntimeStore.directory(context).resolve("installed").isFile &&
            !RuntimeStore.directory(context).resolve("extracted").exists() && !RuntimeStore.state.value.busy)
    }
    var installSheet by rememberSaveable { mutableStateOf(false) }
    var accountSheet by rememberSaveable { mutableStateOf(false) }
    var resolutionSheet by rememberSaveable { mutableStateOf(false) }
    var displaySheet by rememberSaveable { mutableStateOf(false) }
    val compact = LocalConfiguration.current.screenHeightDp < 500
    val dockPadding = (if (compact) 64.dp else 100.dp) + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var mediaSheet by rememberSaveable { mutableStateOf(false) }
    var steam by remember { mutableStateOf(prefs.getBoolean("steamArm64", false)) }
    var steamSheet by rememberSaveable { mutableStateOf(false) }
    var scaleSheet by rememberSaveable { mutableStateOf(false) }
    var rateSheet by rememberSaveable { mutableStateOf(false) }
    var gpuSheet by rememberSaveable { mutableStateOf(false) }
    var runtimeSheet by rememberSaveable { mutableStateOf(false) }
    var deleteMode by remember { mutableStateOf<String?>(null) }
    var containerSupport by remember { mutableStateOf<ContainerSupport?>(null) }
    var containerMemory by remember { mutableIntStateOf(prefs.getInt("containerMemory", 0)) }
    var containerCpu by remember { mutableIntStateOf(prefs.getInt("containerCpu", 0)) }
    var containerGpu by remember { mutableStateOf(prefs.getBoolean("containerGpu", true)) }
    var containerFiles by remember { mutableStateOf(prefs.getBoolean("containerFiles", false)) }
    var containerOptions by rememberSaveable { mutableStateOf(false) }
    var waylandOptions by rememberSaveable { mutableStateOf(false) }
    var probing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun checkContainer() {
        if (probing) return
        probing = true
        scope.launch {
            try { containerSupport = DroidspacesRuntime.probe(context) }
            finally { probing = false }
        }
    }
    var mirrorSheet by rememberSaveable { mutableStateOf(false) }
    var mirrorError by remember { mutableStateOf<String?>(null) }
    var notificationInfo by remember { mutableStateOf<String?>(null) }
    val runtime by RuntimeStore.state.collectAsStateWithLifecycle()
    DisposableEffect(runtime.desktop, linkedVolume, sound) {
        val activity = context as ComponentActivity
        if (runtime.desktop && sound && linkedVolume)
            activity.volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        onDispose { activity.volumeControlStream = android.media.AudioManager.USE_DEFAULT_STREAM_TYPE }
    }
    LaunchedEffect(runtime.installed, runtime.busy, runtime.username) {
        if (!runtime.busy) unlockKeyring = vault.saved(context)
        if (runtime.installed && !runtime.busy && runtime.username == null && runtime.error == null) accountSheet = true
    }
    val shell = remember(runtime.shellReady) {
        if (runtime.shellReady) ShellSession(RuntimeStore.directory(context).resolve("control")) else null
    }
    DisposableEffect(shell) { onDispose { shell?.close() } }
    val performanceKey = if (runtimeMode == "DROIDSPACES") "containerPerformance" else "performance"
    var performance by remember(performanceKey) { mutableStateOf(prefs.getBoolean(performanceKey, false)) }
    var devicesSheet by rememberSaveable { mutableStateOf(false) }
    var hardwareSheet by remember { mutableStateOf(false) }
    val video by DesktopMedia.playing.collectAsStateWithLifecycle()
    video?.let { GuestPlayer(it) }
    if (hardwareSheet) MediaOptions(runtime.desktop, sound) { hardwareSheet = false }
    val activeRate = if (performance && runtimeMode != "PROOT") rates.maxOrNull() ?: refresh else refresh
    val pending = remember { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        notificationInfo = if (allowed) "Notifications enabled" else "Notifications denied. Progress is still available in DroidDesk."
        pending.value?.invoke(); pending.value = null
    }
    var processHelp by rememberSaveable { mutableStateOf<String?>(null) }
    val launchNow: (String, String) -> Unit = { action, password ->
        val start: () -> Unit = {
            if (action == DebianService.START && runtime.username == null) accountSheet = true
            else runCatching { DebianService.launch(context, action, password, resolution) }
                .onFailure { RuntimeStore.change { old -> old.copy(error = it.message, stage = "Could not start service") } }
        }
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pending.value = start; permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else start()
    }
    val launch: (String, String) -> Unit = { action, password ->
        if (Build.VERSION.SDK_INT >= 31 && runtimeMode == "PROOT" &&
            (action == DebianService.INSTALL || action == DebianService.START) &&
            !prefs.getBoolean("prootProcessTipSeen", false)) {
            processHelp = action
        } else launchNow(action, password)
    }
    val scan: () -> Unit = {
        scope.launch {
            try { report = DeviceScanner.scan(context); scanError = null }
            catch (e: Exception) { scanError = e.message }
        }
    }
    LaunchedEffect(Unit) { RuntimeStore.refresh(context); scan() }
    LaunchedEffect(desktopExitRequest) {
        if (desktopExitRequest > 0) { fullscreen = false; page = Page.DESKTOP }
    }
    val viewing = page == Page.DESKTOP && runtime.desktop
    val immersive = fullscreen && viewing && runtime.anlandSocket == null
    fun openAnland() {
        val socket = runtime.anlandSocket ?: return
        runCatching { Anland.open(context, socket) }.onFailure {
            android.widget.Toast.makeText(context, "Could not open Anland 5.x. Check Settings → Debian 13.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    DisposableEffect(viewing, runtime.nativeDisplay, activeRate, activityWindow) {
        val requested = viewing && runtime.nativeDisplay
        val previous = activityWindow.attributes.preferredRefreshRate
        if (requested) {
            activityWindow.attributes = activityWindow.attributes.apply { preferredRefreshRate = activeRate.toFloat() }
        }
        onDispose {
            if (requested) {
                activityWindow.attributes = activityWindow.attributes.apply { preferredRefreshRate = previous }
            }
        }
    }
    LaunchedEffect(runtime.desktop) { if (!runtime.desktop) fullscreen = false }
    DisposableEffect(immersive) {
        val activity = context as? ComponentActivity
        val bars = activity?.let { WindowCompat.getInsetsController(it.window, it.window.decorView) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersive) bars?.hide(WindowInsetsCompat.Type.systemBars()) else bars?.show(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val pageFade = remember { Animatable(1f) }
    LaunchedEffect(page) {
        if (page == Page.DESKTOP || page == Page.SHELL) pageFade.snapTo(1f)
        else { pageFade.snapTo(.65f); pageFade.animateTo(1f, tween(180)) }
    }
    BackHandler(page !in listOf(Page.HOME)) {
        if (immersive) fullscreen = false
        else page = if (page in listOf(Page.APPEARANCE, Page.DEVICE, Page.LOGS, Page.VM)) Page.SETTINGS else Page.HOME
    }
    DroidDeskTheme(appearance) {
        val backdrop = rememberGraphicsLayer()
        var sourceOrigin by remember { mutableStateOf(Offset.Zero) }
        val glass = appearance == Appearance.GLASS
        Surface(color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().then(if (immersive) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))) {
                Box(Modifier.fillMaxSize().onGloballyPositioned { sourceOrigin = it.positionInRoot() }
                    .then(if (page == Page.DESKTOP) Modifier else Modifier.graphicsLayer { alpha = pageFade.value })
                    .drawWithContent {
                        // WebView's accelerated canvas must render directly. Recording it
                        // into the glass backdrop can leave only its grey background visible.
                        if (page == Page.DESKTOP || !glass || reduced) drawContent()
                        else { backdrop.record { this@drawWithContent.drawContent() }; drawLayer(backdrop) }
                    }) {
                    if (glass && page == Page.HOME) Box(Modifier.fillMaxWidth().height(360.dp)
                        .background(Brush.radialGradient(listOf(Color(0xFF111020), Color.Black), center = Offset(800f, 200f), radius = 700f)))
                    if (page == Page.SHELL) {
                        DebianShell(shell, when {
                            runtime.busy -> runtime.stage
                            runtime.username == null -> "Finish Debian setup on Home first."
                            else -> "Run commands without starting GNOME."
                        }, !runtime.busy && runtime.username != null, { launch(DebianService.SHELL, "") },
                            !runtime.desktop, { DebianService.launch(context, DebianService.STOP) },
                            Modifier.fillMaxSize().padding(bottom = dockPadding))
                    } else if (page == Page.DESKTOP && runtime.anlandSocket != null) {
                        Column(Modifier.align(Alignment.Center).padding(24.dp).padding(bottom = dockPadding),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("Debian 13 · Wayland", style = MaterialTheme.typography.headlineSmall)
                            Caption("Allow Anland root access when prompted. Return here to stop the desktop.")
                            Button(onClick = { openAnland() }) { Text("Open Anland") }
                            TextButton(onClick = { DebianService.launch(context, DebianService.STOP) }) { Text("Stop Debian 13") }
                        }
                    } else if (page == Page.DESKTOP && runtime.desktop) {
                        Column(Modifier.fillMaxSize().padding(bottom = if (immersive) 0.dp else dockPadding)) {
                            if (!immersive) Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (runtime.nativeDisplay) IconButton(onClick = { displaySheet = true }) { Icon(Icons.Rounded.Tune, "Display settings") }
                                IconButton(onClick = { hardwareSheet = true }) { Icon(Icons.Rounded.Videocam, "Media and hardware") }
                                Spacer(Modifier.weight(1f))
                                if (runtime.nativeDisplay) IconButton(onClick = { keyboardRequest++ }) { Icon(Icons.Rounded.Keyboard, "Desktop keyboard") }
                                IconButton(onClick = { mirrorError = null; mirrorSheet = true }) { Icon(Icons.Rounded.Cast, "Mirror desktop") }
                                IconButton(onClick = {
                                    if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                        pending.value = { fullscreen = true }
                                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else fullscreen = true
                                }) { Icon(Icons.Rounded.Fullscreen, "Fullscreen desktop") }
                                TextButton(onClick = { DebianService.launch(context, DebianService.STOP) }) { Text("Stop", color = MaterialTheme.colorScheme.error) }
                            }
                            val exclusive = runtimeMode != "PROOT" && exclusiveKeyboard && runtime.nativeDisplay
                            ExclusiveKeyboard(exclusive)
                            if (runtime.nativeDisplay) X11Desktop(Modifier.fillMaxSize(), keyboardRequest, runtime.sessionResolution, clipboardSharing, directTouch && !runtime.steamFocus, zoom, activeRate, captureKeyboard || exclusive)
                            else DesktopViewer(Modifier.fillMaxSize(), fullscreen = immersive)
                        }
                    } else Column(Modifier.align(Alignment.TopCenter).widthIn(max = 720.dp).fillMaxSize()
                        .verticalScroll(key(page) { rememberScrollState() }).padding(horizontal = 20.dp).padding(top = if (compact) 4.dp else 14.dp, bottom = dockPadding + 18.dp),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 18.dp)) {
                        if (page in listOf(Page.APPEARANCE, Page.DEVICE, Page.LOGS, Page.SHELL, Page.VM)) {
                            TextButton(onClick = { page = if (page == Page.SHELL) Page.HOME else Page.SETTINGS }, contentPadding = PaddingValues(0.dp)) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null); Spacer(Modifier.width(6.dp)); Text(if (page == Page.SHELL) "Home" else "Settings")
                            }
                        }
                        when (page) {
                            Page.HOME, Page.DESKTOP -> {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Title(if (page == Page.HOME) "DroidDesk" else "Desktop", "")
                                    Spacer(Modifier.weight(1f))
                                    IconButton(onClick = { page = Page.LOGS }) {
                                        Icon(Icons.Rounded.History, "Activity log", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                val show13 = runtimeMode != "PROOT" && !runtime.busy
                                val start13 = {
                                    if (runtime.waylandInstalled) {
                                        page = Page.DESKTOP
                                        launch(DebianService.START13, "")
                                    } else waylandOptions = true
                                }
                                if (show13 && page == Page.HOME && runtime.waylandInstalled) WaylandCard(true, start13)
                                Hero(runtime, compact) {
                                    when {
                                        runtime.anlandSocket != null -> openAnland()
                                        runtime.desktop -> page = Page.DESKTOP
                                        runtime.installed -> launch(DebianService.START, "")
                                        else -> setup = true
                                    }
                                }
                                if (show13 && (page == Page.DESKTOP || !runtime.waylandInstalled))
                                    WaylandCard(runtime.waylandInstalled, start13)
                                if ((runtime.busy && !runtime.desktop) || runtime.error != null) {
                                    StatusCard(runtime, { page = Page.LOGS }, { DebianService.launch(context, DebianService.STOP) })
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    QuickAction("Display", "$zoom% · " + if (refresh > 0) "$refresh Hz" else "System", Icons.Rounded.Tune, Modifier.weight(1f)) { displaySheet = true }
                                    QuickAction("This phone", report?.soc ?: "Hardware", Icons.Rounded.Memory, Modifier.weight(1f)) { page = Page.DEVICE }
                                }
                                if (runtime.desktop) TextButton(onClick = { DebianService.launch(context, DebianService.STOP) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                    Text("Stop desktop", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            Page.SETTINGS -> {
                                Title("Settings", "")
                                Label("PERSONALIZE")
                                SettingsGroup {
                                    SettingsRow(Icons.Rounded.Tune, "Display", "Resolution, scale and refresh rate") { displaySheet = true }
                                    if (runtimeMode != "PROOT") SettingsRow(Icons.Rounded.Layers, "Debian 13 · Anland",
                                        if (runtime.waylandInstalled) "Wayland setup and account" else "Install a separate Wayland desktop") { waylandOptions = true }
                                    SettingsSwitch(Icons.Rounded.BatteryChargingFull, "Keep screen awake", "While DroidDesk is visible", keepAwake) { keepAwake = it; prefs.edit().putBoolean("keepAwake", it).apply() }
                                    SettingsRow(Icons.Rounded.Layers, "Runtime", when (runtimeMode) { "PROOT" -> "PRoot · no root"; "DROIDSPACES" -> "Droidspaces · optional"; else -> "Chroot · root required" }) {
                                        if (!runtime.busy) runtimeSheet = true
                                    }
                                    if (runtimeMode == "PROOT" && Build.VERSION.SDK_INT >= 31) {
                                        SettingsRow(Icons.Rounded.Info, "PRoot process limits", "Android Developer options") {
                                            processHelp = "help"
                                        }
                                    }
                                    SettingsRow(Icons.Rounded.Palette, "Appearance", if (glass) "Liquid Black" else "Material You") { page = Page.APPEARANCE }
                                }
                                Label("WORKSPACE")
                                SettingsGroup {
                                    if (runtimeMode == "DROIDSPACES") {
                                        SettingsRow(Icons.Rounded.Layers, "Droidspaces options", "Hardware, graphics and startup") {
                                            containerOptions = true
                                            if (containerSupport == null) checkContainer()
                                        }
                                    }
                                    if (runtimeMode != "PROOT") {
                                        SettingsSwitch(Icons.Rounded.Speed, "High performance", "Boost desktop priority and refresh rate · uses more battery", performance) {
                                            performance = it
                                            prefs.edit().putBoolean(performanceKey, it).apply()
                                        }
                                    }
                                    if (runtimeMode != "PROOT") {
                                        SettingsRow(Icons.Rounded.Usb, "Controllers & USB", "Bluetooth gamepads and USB accessories") { devicesSheet = true }
                                    }
                                    SettingsRow(Icons.Rounded.Cast, "Mirror desktop", "Wireless TV · Miracast") { mirrorError = null; mirrorSheet = true }
                                    SettingsRow(Icons.Rounded.Person, "Debian 12 account", runtime.username ?: "Finish setup", enabled = runtime.installed && !runtime.busy) { accountSheet = true }
                                    if (runtimeMode != "PROOT") SettingsSwitch(Icons.Rounded.Lock, "Remember keyring password",
                                        if (unlockKeyring) "Unlock at desktop start. Turn off to forget." else "Optional · encrypted with Android Keystore", unlockKeyring) {
                                        if (it) keyringSheet = true else {
                                            vault.forget(context)
                                            unlockKeyring = false
                                        }
                                    }
                                }
                                Label("INPUT & MEDIA")
                                SettingsGroup {
                                    SettingsSwitch(Icons.Rounded.VolumeUp, "Desktop sound", "Applies next session", sound) { if (!runtime.busy) { sound = it; prefs.edit().putBoolean("audio", it).apply() } }
                                    if (sound) SettingsSwitch(Icons.Rounded.VolumeDown, "Link media volume", "Sync GNOME and Android while visible. Uses root if needed in rooted sessions.", linkedVolume) {
                                        linkedVolume = it
                                        prefs.edit().putBoolean("linkedVolume", it).apply()
                                    }
                                    SettingsRow(Icons.Rounded.Videocam, "Media & hardware", if (runtime.anlandSocket != null) "Anland camera and microphone" else "Debian 12 video, camera and microphone") {
                                        if (runtime.anlandSocket != null) waylandOptions = true else hardwareSheet = true
                                    }
                                    SettingsSwitch(Icons.Rounded.TouchApp, "Direct touch", "Three fingers · up for Activities, across for workspaces", directTouch) { directTouch = it; prefs.edit().putBoolean("directTouch", it).apply() }
                                    SettingsSwitch(Icons.Rounded.Keyboard, "Debian on-screen keyboard", "Applies next session", debianKeyboard) { if (!runtime.busy) { debianKeyboard = it; prefs.edit().putBoolean("debianKeyboard", it).apply() } }
                                    SettingsSwitch(Icons.Rounded.Keyboard, "Capture external keyboard", "Send keys to the desktop. Android keeps system shortcuts.", captureKeyboard) {
                                        captureKeyboard = it
                                        prefs.edit().putBoolean("captureKeyboard", it).apply()
                                    }
                                    if (runtimeMode != "PROOT") SettingsSwitch(Icons.Rounded.KeyboardAlt, "Exclusive keyboard · root", "Route USB or Bluetooth shortcuts to GNOME. Leave Desktop to release.", exclusiveKeyboard) {
                                        exclusiveKeyboard = it
                                        prefs.edit().putBoolean("exclusiveKeyboard", it).apply()
                                    }
                                    SettingsSwitch(Icons.Rounded.ContentPaste, "Share clipboard", "Text only · while desktop is open", clipboardSharing) { clipboardSharing = it; prefs.edit().putBoolean("clipboard", it).apply() }
                                }
                                Label("SYSTEM")
                                SettingsGroup {
                                    SettingsRow(Icons.Rounded.ReceiptLong, "Installation & session logs", "Progress and troubleshooting") { page = Page.LOGS }
                                    SettingsRow(Icons.Rounded.PlayCircle, "Media & game libraries", "Codecs and Steam dependencies") { mediaSheet = true }
                                    if ("arm64-v8a" in Build.SUPPORTED_ABIS) SettingsSwitch(Icons.Rounded.SportsEsports, "Install Steam ARM64",
                                        if (steam) runtime.steamStatus.ifEmpty { "On next GNOME start" } else "Optional · experimental", steam) {
                                        if (it) steamSheet = true else {
                                            steam = false
                                            prefs.edit().putBoolean("steamArm64", false).apply()
                                        }
                                    }
                                    SettingsRow(Icons.Rounded.Apps, "ARM32 compatibility", "Optional · Debian armhf packages") { if (runtime.installed && !runtime.busy) launch(DebianService.ARM32, "") }
                                    SettingsRow(Icons.Rounded.Memory, "GPU drivers & repositories", if (runtime.gpuInstalled) runtime.renderer else "Automatic on supported Adreno phones") { gpuSheet = true }
                                    SettingsRow(Icons.Rounded.Layers, "Virtual machine", "KVM · compatible devices") { page = Page.VM }
                                }
                                Label("DEVICE & PERMISSIONS")
                                SettingsGroup {
                                    SettingsRow(Icons.Rounded.Memory, "This phone", report?.model ?: "Hardware report") { page = Page.DEVICE }
                                    SettingsRow(Icons.Rounded.Notifications, "Notifications", "Installation progress and stop control") {
                                        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                                    }
                                    SettingsRow(Icons.Rounded.Security, "App permissions", "Managed by Android") {
                                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                                    }
                                    if (runtime.removable || runtime.removing) {
                                        SettingsRow(Icons.Rounded.DeleteOutline, "Delete installation", when {
                                            runtime.removing -> "Deleting installation…"
                                            runtime.busy -> "Stop Debian first"
                                            runtimeMode == "PROOT" -> "PRoot · apps and files"
                                            else -> "Chroot and Droidspaces · shared apps and files"
                                        }, enabled = !runtime.busy) { deleteMode = runtimeMode }
                                    }
                                }
                                notificationInfo?.let { Caption(it) }
                                Label("ABOUT")
                                SettingsGroup {
                                    SettingsRow(Icons.Rounded.Code, "DroidDesk " + BuildConfig.VERSION_NAME, "Source code on GitHub") { openLink("https://github.com/harkirat970/DroidDesk") }
                                    SettingsRow(Icons.Rounded.Person, "Made by @harkirat970", "GitHub profile") { openLink("https://github.com/harkirat970") }
                                    SettingsRow(null, "Telegram chat", "Get help from the group", R.drawable.telegram) { openLink("https://t.me/Deadgroupchat2") }
                                }
                            }
                            Page.APPEARANCE -> {
                                Title("Appearance", "")
                                for (option in Appearance.entries.reversed()) {
                                    val chosen = appearance == option
                                    Surface(onClick = { appearance = option; prefs.edit().putString("appearance", option.name).apply() },
                                        shape = RoundedCornerShape(30.dp), color = if (option == Appearance.GLASS) Color(0xFF101014) else Color(0xFFDDE5F6),
                                        border = BorderStroke(if (chosen) 2.dp else .5.dp, if (chosen) Ice else Color.Gray.copy(alpha = .3f))) {
                                        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                listOf(Color(0xFF38353F), Color(0xFF9AB7E3), Color(0xFFDDD1F1)).forEach { tint ->
                                                    Box(Modifier.padding(end = 8.dp).size(32.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color.White.copy(alpha = .8f), tint, tint.copy(alpha = .3f)))))
                                                }
                                                Spacer(Modifier.weight(1f))
                                                if (chosen) Icon(Icons.Rounded.CheckCircle, "Selected", tint = if (option == Appearance.GLASS) Color.White else Color.Black)
                                            }
                                            Text(if (option == Appearance.GLASS) "Liquid Black" else "Material You", fontSize = 27.sp, fontWeight = FontWeight.SemiBold, color = if (option == Appearance.GLASS) Color.White else Color.Black)
                                            Text(if (option == Appearance.GLASS) "Black with glass effects" else "System and wallpaper colors", color = if (option == Appearance.GLASS) Color(0xFFACABB3) else Color.DarkGray)
                                        }
                                    }
                                }
                                SettingsGroup {
                                    SettingsSwitch(Icons.Rounded.Contrast, "Reduce glass effects", "Opaque dock for clarity and lower GPU use", reduced) { reduced = it; prefs.edit().putBoolean("reduceGlass", it).apply() }
                                }
                                Caption("The dock uses live backdrop blur on Android 12+ and optical edge distortion on Android 13+. Older phones use a translucent fallback.")
                            }
                            Page.DEVICE -> {
                                Title("This phone", "Host hardware and capabilities.")
                                report?.let { device ->
                                    GlassCard {
                                        Detail("Phone", device.model); Detail("Android", device.android); Detail("Chipset", device.soc)
                                        Detail("Architecture", device.abis.joinToString()); Detail("RAM", device.ram); Detail("Available storage", device.freeStorage)
                                        Detail("Virtualization", "KVM node visible: ${device.kvmVisible} · AVF advertised: ${device.avfAdvertised}")
                                    }
                                    GlassCard {
                                        Text("Hardware", fontWeight = FontWeight.SemiBold)
                                        Caption(device.features.joinToString(" · "))
                                        Caption("Detected by Android. This does not imply direct access from Debian.")
                                    }
                                    GlassCard { Text("${device.sensors.size} sensors", fontWeight = FontWeight.SemiBold); device.sensors.forEach { Caption(it) } }
                                    PrimaryButton("Share report", Icons.Rounded.Share) { share(context, "DroidDesk device report", device.text()) }
                                }
                                scanError?.let { Caption(it) }
                                TextButton(onClick = scan) { Text("Refresh hardware") }
                            }
                            Page.LOGS -> {
                                Title("Activity", runtime.stage)
                                val output = runtime.log.ifBlank { remember { File(RuntimeStore.directory(context), "last.log").takeIf { it.exists() }?.readText() }.orEmpty() }
                                GlassCard {
                                    SelectionContainer { Text(output.ifBlank { "No session yet. Install Debian from Home to begin." }, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 19.sp) }
                                }
                                PrimaryButton("Share log", Icons.Rounded.Share) { share(context, "DroidDesk log", output) }
                                if (runtime.busy && !runtime.removing) OutlinedButton(onClick = { DebianService.launch(context, DebianService.STOP) }, modifier = Modifier.fillMaxWidth()) { Text("Stop operation") }
                            }
                            Page.SHELL -> Unit
                            Page.VM -> VmSettings(runtime.busy) { launch(DebianService.VM, it) }
                        }
                    }
                }
                if (!immersive) Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 430.dp).padding(horizontal = 18.dp, vertical = if (compact) 4.dp else 10.dp)
                    .windowInsetsPadding(WindowInsets.navigationBars)) {
                    val nav: @Composable () -> Unit = {
                        Row(Modifier.fillMaxWidth().padding(if (compact) 3.dp else 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(Page.HOME, Page.DESKTOP, Page.SHELL, Page.SETTINGS).forEach { item ->
                                val selected = page == item || (item == Page.SETTINGS && page in listOf(Page.DEVICE, Page.APPEARANCE, Page.LOGS))
                                val tint by animateColorAsState(if (selected) Color.White else Color(0xFF99999F), label = "navigation")
                                val highlight by animateColorAsState(if (selected) Color.White.copy(alpha = .13f) else Color.Transparent, label = "selection")
                                val iconScale by animateFloatAsState(if (selected) 1.06f else 1f, label = "icon")
                                Column(Modifier.weight(1f).clip(RoundedCornerShape(28.dp))
                                    .background(highlight)
                                    .clickable { page = item }.heightIn(min = 48.dp).padding(vertical = if (compact) 0.dp else 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(3.dp)) {
                                    Icon(item.icon, item.title, tint = tint, modifier = Modifier.size(22.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale })
                                    if (!compact) Text(item.title, fontSize = 10.sp, color = tint, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                                }
                            }
                        }
                    }
                    if (glass) GlassDock(backdrop, sourceOrigin, reduced || page == Page.DESKTOP, nav)
                    else Surface(shape = RoundedCornerShape(36.dp), color = Color(0xFF202024), content = nav)
                }
            }
        }
        if (setup && !runtime.busy) FirstRun(
            SetupChoices(if (prefs.contains("runtime")) runtimeMode else if (Anland.version(context) != null) "DROIDSPACES" else "PROOT", appearance, resolution,
                keepAwake, directTouch, prefs.getString("setupUser", "desktop")!!,
                (prefs.getStringSet("setupExtras", emptySet()).orEmpty() - "steam") + if (steam) setOf("steam") else emptySet()),
            dismiss = { setup = false; prefs.edit().putBoolean("setupSeen", true).apply() }
        ) { choice ->
            setup = false
            runtimeMode = choice.mode
            prefs.edit().putBoolean("setupSeen", true).putString("runtime", runtimeMode).apply()
            RuntimeStore.refresh(context)
            page = Page.HOME
            if (!RuntimeStore.state.value.installed || choice.wayland) {
                appearance = choice.appearance
                resolution = choice.resolution
                directTouch = choice.touch
                keepAwake = choice.awake
                steam = "steam" in choice.extras
                prefs.edit().putString("appearance", appearance.name).putString("resolution", resolution)
                    .putBoolean("steamArm64", steam)
                    .putBoolean("directTouch", directTouch).putBoolean("keepAwake", keepAwake)
                    .putString("setupUser", choice.username).putStringSet("setupExtras", choice.extras).apply()
                if (choice.wayland) waylandOptions = true else installSheet = true
            }
        }
        if (keyringSheet) KeyringDialog(vault, { keyringSheet = false }) {
            unlockKeyring = true
            keyringSheet = false
        }
        if (accountSheet) AccountDialog(runtime.username, runtimeMode == "PROOT", { accountSheet = false },
            prefs.getString("setupUser", "desktop")!!) { username, password ->
            accountSheet = false
            DebianService.launch(context, DebianService.ACCOUNT, password, resolution, username)
        }
        processHelp?.let { action ->
            val helpOnly = action == "help"
            var unavailable by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { processHelp = null },
                title = { Text("Keep PRoot running") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Android can close GNOME when too many processes run. In Developer options, turn on “Disable child process restrictions” if available.")
                    Caption("Optional. This affects all apps and may increase battery use. You can continue without changing it.")
                    OutlinedButton(onClick = {
                        unavailable = runCatching {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                        }.isFailure
                    }) { Text("Open Developer options") }
                    if (unavailable) Caption("Open Android Settings and search for Developer options. Some phones hide this setting.")
                } },
                dismissButton = { if (!helpOnly) TextButton(onClick = { processHelp = null }) { Text("Cancel") } },
                confirmButton = {
                    TextButton(enabled = helpOnly || (!runtime.busy && runtimeMode == "PROOT"), onClick = {
                        processHelp = null
                        if (!helpOnly) {
                            prefs.edit().putBoolean("prootProcessTipSeen", true).apply()
                            launchNow(action, "")
                        }
                    }) { Text(if (helpOnly) "Close" else "Continue") }
                }
            )
        }
        deleteMode?.let { mode ->
            val proot = mode == "PROOT"
            AlertDialog(
                onDismissRequest = { deleteMode = null },
                title = { Text(if (proot) "Delete PRoot installation?" else "Delete shared Debian installation?") },
                text = { Text(
                    (if (proot) "This permanently deletes your PRoot account, apps and files. The rooted installation stays."
                     else "Chroot and Droidspaces share this installation. Both will lose the Debian account, apps, files and saved keyring password. PRoot stays.") +
                        "\n\nYour VM disk and Android files are kept. This cannot be undone."
                ) },
                dismissButton = { TextButton(onClick = { deleteMode = null }) { Text("Cancel") } },
                confirmButton = {
                    TextButton(enabled = !runtime.busy && runtime.removable && mode == runtimeMode, onClick = {
                        deleteMode = null
                        page = Page.HOME
                        context.startForegroundService(Intent(context, DebianService::class.java)
                            .setAction(DebianService.REMOVE).putExtra("confirmedMode", mode))
                    }) { Text("Delete installation", color = MaterialTheme.colorScheme.error) }
                }
            )
        }
        if (runtimeSheet) AlertDialog(onDismissRequest = { runtimeSheet = false }, title = { Text("Runtime") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((mode, title) in listOf("ROOTED" to "Chroot · root", "PROOT" to "PRoot · no root", "DROIDSPACES" to "Droidspaces · container")) {
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !runtime.busy && (mode != "DROIDSPACES" || containerSupport?.available == true), onClick = {
                        runtimeMode = mode; prefs.edit().putString("runtime", mode).apply()
                        RuntimeStore.refresh(context); runtimeSheet = false
                    }) { Text(title + if (runtimeMode == mode) " ✓" else "") }
                }
                Caption("Droidspaces is optional and uses your rooted Debian workspace. PRoot has a separate installation.")
                TextButton(enabled = !probing, onClick = { checkContainer() }) { Text(if (probing) "Checking…" else "Check Droidspaces support") }
                containerSupport?.let { Caption(it.detail) }
                TextButton(onClick = { openLink(DroidspacesRuntime.KERNEL_GUIDE) }) { Text("Custom kernel guide ↗") }
            }
        }, confirmButton = { TextButton(onClick = { runtimeSheet = false }) { Text("Close") } })
        if (waylandOptions) WaylandOptions(runtime, runtimeMode == "DROIDSPACES", ::openLink, rates, { waylandOptions = false }) { action, username, password ->
            waylandOptions = false
            page = if (action == DebianService.START13) Page.DESKTOP else Page.HOME
            if (username.isEmpty()) launch(action, password)
            else DebianService.launch(context, action, password, username = username)
        }
        if (containerOptions) AlertDialog(onDismissRequest = { containerOptions = false },
            title = { Text("Droidspaces") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingsRow(Icons.Rounded.Layers, "Anland · Wayland", "Debian 13 setup and instructions") {
                        containerOptions = false
                        waylandOptions = true
                    }
                    SettingsRow(Icons.Rounded.Videocam, "Camera & microphone", if (runtime.anlandSocket != null) "Anland forwarding" else "Share while DroidDesk is visible") {
                        containerOptions = false
                        if (runtime.anlandSocket != null) waylandOptions = true else hardwareSheet = true
                    }
                    SettingsRow(Icons.Rounded.Usb, "USB passthrough", "Choose an accessory or gamepad") {
                        containerOptions = false
                        devicesSheet = true
                    }
                    SettingsRow(Icons.Rounded.Bluetooth, "Bluetooth", "Pair controllers, keyboards and audio in Android") {
                        runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                            .onFailure { android.widget.Toast.makeText(context, "Bluetooth settings unavailable", android.widget.Toast.LENGTH_SHORT).show() }
                    }
                    SettingsSwitch(Icons.Rounded.KeyboardAlt, "Exclusive keyboard · root", "USB or Bluetooth · while Desktop has focus", exclusiveKeyboard) {
                        exclusiveKeyboard = it
                        prefs.edit().putBoolean("exclusiveKeyboard", it).apply()
                    }
                    HorizontalDivider()
                    Caption("These changes apply at the next desktop start.")
                    SettingsSwitch(Icons.Rounded.Lock, "Unlock default keyring", "Use Android Keystore for Droidspaces only", unlockKeyring) {
                        if (it) {
                            containerOptions = false
                            keyringSheet = true
                        } else {
                            vault.forget(context)
                            unlockKeyring = false
                        }
                    }
                    SettingsSwitch(Icons.Rounded.Memory, "GPU passthrough", "Expose GPU devices only · use software if the GPU test fails", containerGpu) {
                        containerGpu = it
                        prefs.edit().putBoolean("containerGpu", it).apply()
                    }
                    if (runtime.desktop && runtime.nativeDisplay) Caption("Current renderer · " + runtime.renderer)
                    SettingsSwitch(Icons.Rounded.Folder, "Open Files", "Show the home folder at startup", containerFiles) {
                        containerFiles = it
                        prefs.edit().putBoolean("containerFiles", it).apply()
                    }
                    if (containerSupport?.memoryLimit == true) {
                        ContainerLimit("Memory limit", listOf(0, 2, 4, 6, 8), containerMemory, "GiB") {
                            containerMemory = it
                            prefs.edit().putInt("containerMemory", it).apply()
                        }
                    }
                    if (containerSupport?.cpuLimit == true) {
                        ContainerLimit("CPU quota", listOf(0, 1, 2, 4, 6), containerCpu, "CPU") {
                            containerCpu = it
                            prefs.edit().putInt("containerCpu", it).apply()
                        }
                    }
                    Caption(if (probing) "Checking…" else containerSupport?.detail.orEmpty())
                    TextButton(onClick = { openLink(DroidspacesRuntime.KERNEL_GUIDE) }) { Text("Custom kernel guide ↗") }
                }
            }, confirmButton = { TextButton(onClick = { containerOptions = false }) { Text("Done") } })
        if (devicesSheet) DevicesDialog { devicesSheet = false }
        if (steamSheet) AlertDialog(onDismissRequest = { steamSheet = false },
            title = { Text("Install Steam ARM64?") },
            text = { Text("Next time GNOME starts, DroidDesk will check for Steam and download missing client files from Valve. Open Steam ARM64 to finish updating. Game compatibility varies. Turning this off keeps your files.") },
            confirmButton = { TextButton(onClick = {
                steamSheet = false
                steam = true
                prefs.edit().putBoolean("steamArm64", true).apply()
                RuntimeStore.change { it.copy(steamStatus = "") }
            }) { Text("Enable") } },
            dismissButton = { TextButton(onClick = { steamSheet = false }) { Text("Cancel") } })
        if (mediaSheet) AlertDialog(
            onDismissRequest = { mediaSheet = false },
            title = { Text("Media & game libraries") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                      if (runtime.waylandInstalled && runtimeMode != "PROOT") {
                          Caption("Debian 13 checks codecs and Steam libraries at startup. Start it to install any missing packages.")
                          TextButton(enabled = !runtime.busy, onClick = {
                              mediaSheet = false
                              page = Page.DESKTOP
                              launch(DebianService.START13, "")
                          }) { Text("Start Debian 13") }
                      }
                      Caption("Debian 12 can also install 32-bit graphics and sound when ARM32 is enabled.")
                    Caption("If you already installed ARM64 Steam, launch it from a Debian terminal with androix-steam.")
                    if (!runtime.installed || runtime.busy) Caption(if (runtime.busy) "Stop the desktop before updating." else "Install Debian first.")
                }
            },
            confirmButton = { TextButton(enabled = runtime.installed && !runtime.busy, onClick = {
                mediaSheet = false
                launch(DebianService.MEDIA, "")
                page = Page.HOME
              }) { Text("Repair Debian 12") } },
            dismissButton = { TextButton(onClick = { mediaSheet = false }) { Text("Close") } }
        )
        if (displaySheet) ModalBottomSheet(onDismissRequest = { displaySheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 22.dp)) {
                Text("Display", Modifier.padding(horizontal = 20.dp), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                SettingsRow(Icons.Rounded.AspectRatio, "Desktop resolution", when (resolution) {
                    "native" -> "Native · fixed landscape"
                    "balanced" -> "Balanced · fixed landscape"
                    else -> resolution.replace("x", " × ")
                }) { resolutionSheet = true }
                SettingsRow(Icons.Rounded.ZoomIn, "Display scale", "$zoom%") { scaleSheet = true }
                SettingsSwitch(Icons.Rounded.TouchApp, "Direct touch", "Turn off to send mouse clicks instead", directTouch) { directTouch = it; prefs.edit().putBoolean("directTouch", it).apply() }
                SettingsRow(Icons.Rounded.Speed, "Refresh rate", if (refresh == 0) "System" else "$refresh Hz") { rateSheet = true }
                SettingsSwitch(Icons.Rounded.BatteryChargingFull, "Keep screen awake", "While DroidDesk is visible", keepAwake) { keepAwake = it; prefs.edit().putBoolean("keepAwake", it).apply() }
            }
        }
        if (scaleSheet) DisplayOptions("Display scale", DesktopResolution.scales, zoom, { "$it%" },
            "Zoom the desktop without resizing windows. Drag with two fingers to pan. Choose 100% to fit.",
            { scaleSheet = false }) {
            zoom = it
            prefs.edit().putInt("zoom", it).apply()
        }
        if (rateSheet) DisplayOptions("Refresh rate", listOf(0) + rates, refresh, { if (it == 0) "System" else "$it Hz" },
            "Higher rates use more power. Android may limit the actual refresh rate.",
            { rateSheet = false }) {
            refresh = it
            prefs.edit().putInt("refresh", it).apply()
        }
        if (resolutionSheet) ResolutionDialog(resolution, { resolutionSheet = false }) {
            resolution = it; prefs.edit().putString("resolution", it).apply(); resolutionSheet = false
        }
        if (gpuSheet) GpuDriversDialog({ gpuSheet = false }) { action -> gpuSheet = false; launch(action, "") }
        if (installSheet) InstallDialog(proot = runtimeMode == "PROOT", onDismiss = { installSheet = false }, onInstall = {
            installSheet = false; launch(DebianService.INSTALL, "")
        })
        if (mirrorSheet) AlertDialog(
            onDismissRequest = { mirrorSheet = false },
            icon = { Icon(Icons.Rounded.Cast, null) },
            title = { Text("Mirror desktop") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Choose your TV in Android’s Cast settings, then return to DroidDesk. The desktop opens in fullscreen.")
                Caption("Your phone and TV must support Miracast. Use Android’s Cast controls to disconnect.")
                if (!runtime.desktop) Caption("Start GNOME to mirror your Debian desktop.")
                mirrorError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS))
                    mirrorSheet = false
                    if (runtime.desktop) { page = Page.DESKTOP; fullscreen = true }
                } catch (_: ActivityNotFoundException) {
                    mirrorError = "Cast settings are unavailable on this phone. Check its Quick Settings for Screen Cast."
                } catch (_: SecurityException) {
                    mirrorError = "Android blocked Cast settings. Open Screen Cast from Quick Settings."
                }
            }) { Text("Choose TV") } },
            dismissButton = { TextButton(onClick = { mirrorSheet = false }) { Text("Close") } }
        )
    }
}

@Composable private fun Hero(state: RuntimeState, compact: Boolean, open: () -> Unit) {
    val vm = state.desktop && !state.nativeDisplay && state.anlandSocket == null
    val label = when {
        state.desktop -> "Running"
        state.busy -> "Working"
        !state.installed -> "New"
        state.username == null -> "Setup"
        else -> "Ready"
    }
    val action = when {
        state.anlandSocket != null -> "Open Anland"
        state.desktop -> "Open desktop"
        !state.installed -> "Set up Debian"
        state.username == null -> "Set up account"
        else -> "Start GNOME"
    }
    val shape = RoundedCornerShape(30.dp)
    val ink = Color(0xFFF7F6FF)
    Box(Modifier.fillMaxWidth().clip(shape)
        .background(Brush.linearGradient(listOf(Color(0xFF24233A), Color(0xFF171624), Color(0xFF11111A))))
        .border(1.dp, Brush.linearGradient(listOf(Color(0x55FFFFFF), Color(0x09FFFFFF), Color(0x33FFFFFF))), shape)) {
        Canvas(Modifier.matchParentSize()) {
            val origin = Offset(size.width * .83f, size.height * .25f)
            val radius = minOf(size.width * .32f, size.height * .54f)
            drawCircle(Brush.radialGradient(listOf(Color(0x994C46AA), Color.Transparent), origin, radius * 1.8f), radius * 1.8f, origin)
            // Nested translucent arcs give the card depth without a bitmap or an idle animation.
            for (n in 0..9) {
                val r = radius * (1f + n * .085f)
                val center = origin + Offset(n * radius * .032f, -n * radius * .014f)
                drawArc(Brush.linearGradient(listOf(Color(0x008CDFFF), Color(0x6054ABFF), Color(0x73CEAAFF), Color.Transparent),
                    center - Offset(r, r), center + Offset(r, r)), 32f + n * 5f, 240f, false,
                    center - Offset(r, r), androidx.compose.ui.geometry.Size(2*r, 2*r),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(radius * .079f))
            }
        }
        Column(Modifier.fillMaxWidth().padding(if (compact) 14.dp else 22.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (vm) "Virtual machine" else "Debian", color = ink, fontSize = if (compact) 25.sp else 34.sp,
                        letterSpacing = (-1).sp, fontWeight = FontWeight.SemiBold)
                    Text(if (vm) "KVM" else if (state.anlandSocket != null) "Trixie 13 · Wayland" else "Bookworm 12 · GNOME", color = Color(0xFFD0CFE2), fontSize = 13.sp)
                }
                Row(Modifier.clip(CircleShape).background(Color(0xAA10101B)).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(7.dp).background(if (state.desktop) Color(0xFF69EBA5) else Ice, CircleShape))
                    Text(label, color = ink, fontWeight = FontWeight.Medium, fontSize = 12.sp)
                }
            }
            if (!state.busy || state.desktop) PrimaryButton(action,
                when { state.desktop -> Icons.Rounded.OpenInFull; state.installed -> Icons.Rounded.PlayArrow; else -> Icons.Rounded.Download }, open)
        }
    }
}

@Composable private fun StatusCard(state: RuntimeState, onLogs: () -> Unit, onStop: () -> Unit) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.busy && !state.desktop) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
            Text(state.stage, fontWeight = FontWeight.SemiBold)
        }
        state.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        Row { TextButton(onClick = onLogs) { Text("View log") }; Spacer(Modifier.weight(1f)); if (state.busy && !state.removing) TextButton(onClick = onStop) { Text("Stop") } }
    }
}

@Composable private fun InstallDialog(proot: Boolean, onDismiss: () -> Unit, onInstall: () -> Unit) {
    var accepted by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Install Debian + GNOME") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Caption("Downloads a verified Debian base, then installs GNOME and desktop tools from Debian repositories. Allow 8 GiB of free internal storage and roughly 1–3 GB of downloads. Wi-Fi is recommended.")
                Caption(if (proot) "PRoot runs without root access. A notification keeps the installation visible." else "Your root manager will ask to authorize DroidDesk. A notification keeps the installation visible.")
                Caption("On compatible Adreno phones, setup also downloads a checksum-verified Turnip driver from GitHub. Then choose your Debian username and sudo password.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = accepted, onCheckedChange = { accepted = it })
                    Text("Download packages and install in DroidDesk’s private storage.", fontSize = 13.sp)
                }
            }
        }, confirmButton = { TextButton(enabled = accepted, onClick = onInstall) { Text("Authorize & install") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } })
}

@Composable private fun Title(text: String, subtitle: String) { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(text, fontSize = 34.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Bold); if (subtitle.isNotBlank()) Caption(subtitle)
} }
@Composable private fun Caption(text: String) { Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 19.sp) }
@Composable private fun Label(text: String) { Text(text, fontSize = 10.sp, letterSpacing = 1.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp)) }
@Composable private fun Detail(label: String, value: String) { Column { Caption(label); Text(value, fontSize = 15.sp) } }
@Composable private fun PrimaryButton(text: String, icon: ImageVector, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = CircleShape) {
        Icon(icon, null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
@Composable private fun QuickAction(title: String, subtitle: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick, modifier, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
        if (LocalConfiguration.current.screenHeightDp < 500) Row(
            Modifier.heightIn(min = 52.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.secondary)
            Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp)
        } else Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.secondary); Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold); Text(subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}
@Composable private fun InfoRow(icon: ImageVector, title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, tint = Ice, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(15.dp)); Column { Text(title, fontSize = 14.sp); Caption(subtitle) } }
}
@Composable private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) { Column(content = content) }
}
@Composable private fun SettingIcon(icon: ImageVector) {
    val tint = MaterialTheme.colorScheme.secondary
    Box(Modifier.size(34.dp).background(tint.copy(alpha = .13f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
    }
}
@Composable private fun ContainerLimit(title: String, choices: List<Int>, value: Int, unit: String, select: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    fun label(n: Int) = if (n == 0) "No limit" else "$n $unit"
    Box {
        SettingsRow(null, title, label(value)) { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { n ->
                DropdownMenuItem(text = { Text(label(n)) }, onClick = { select(n); expanded = false })
            }
        }
    }
}

@Composable private fun SettingsRow(icon: ImageVector?, title: String, subtitle: String, logo: Int? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (logo != null) Image(androidx.compose.ui.res.painterResource(logo), null, Modifier.size(34.dp))
        else if (icon != null) SettingIcon(icon)
        Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(title, fontSize = 15.sp); Caption(subtitle) }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}
@Composable private fun SettingsSwitch(icon: ImageVector, title: String, subtitle: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = onChange)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingIcon(icon)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { Text(title, fontSize = 15.sp); Caption(subtitle) }
        Spacer(Modifier.width(8.dp))
        Switch(value, onCheckedChange = null)
    }
}
private fun share(context: Context, title: String, content: String) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, content), title))
}
