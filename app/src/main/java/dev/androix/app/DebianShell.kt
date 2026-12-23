package dev.androix.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

@Composable fun DebianShell(session: ShellSession?, status: String, canStart: Boolean, start: () -> Unit,
                            standalone: Boolean, stop: () -> Unit, modifier: Modifier = Modifier) {
    if (session == null) {
        Column(modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Rounded.Terminal, null, tint = Ice,
                modifier = Modifier.background(Ice.copy(alpha = .12f), CircleShape).padding(16.dp).size(30.dp))
            Spacer(Modifier.height(16.dp))
            Text("Debian shell", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(status, color = Color(0xFFB1B1BA), modifier = Modifier.padding(vertical = 12.dp), textAlign = TextAlign.Center)
            if (canStart) Button(onClick = start, colors = ButtonDefaults.buttonColors(containerColor = Ice, contentColor = Color.Black)) {
                Text("Start shell")
            }
        }
        return
    }
    key(session) { ShellConsole(session, standalone, stop, modifier) }
}

@Composable private fun ShellConsole(session: ShellSession, standalone: Boolean, stop: () -> Unit, modifier: Modifier) {
    val output by session.output.collectAsStateWithLifecycle()
    val secret by session.secret.collectAsStateWithLifecycle()
    val ready by session.ready.collectAsStateWithLifecycle()
    // Do not persist input to the activity state bundle, especially at a password prompt.
    var command by remember(secret, ready) { mutableStateOf(TextFieldValue()) }
    var focused by remember { mutableStateOf(false) }
    val accent by animateColorAsState(if (focused) Ice else Color(0xFF888A93), label = "Shell focus")
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(session) { session.start() }
    // Follow layout changes (including the IME) only while reading the end.
    LaunchedEffect(scroll) {
        var previous = Int.MAX_VALUE
        snapshotFlow { scroll.maxValue }.collect { bottom ->
            if (bottom != Int.MAX_VALUE && (previous == Int.MAX_VALUE || scroll.value >= previous)) {
                scroll.scrollTo(bottom)
            }
            previous = bottom
        }
    }
    fun send() {
        if (!ready || secret != session.secret.value) return
        if (session.submit(command.text)) command = TextFieldValue()
        scope.launch { scroll.scrollTo(scroll.maxValue) }
    }
    fun interrupt() {
        session.interrupt()
        command = TextFieldValue()
    }
    val compact = LocalConfiguration.current.screenHeightDp < 480 &&
        WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val interruptButton = @Composable {
        TextButton(onClick = ::interrupt, enabled = ready,
            colors = ButtonDefaults.textButtonColors(contentColor = Ice, disabledContentColor = Color.Gray)) {
            Text("Ctrl+C", fontFamily = FontFamily.Monospace)
        }
    }
    Column(modifier.fillMaxSize().background(Color.Black).imePadding().padding(horizontal = 14.dp)) {
        if (!compact) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Debian", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, modifier = Modifier.weight(1f))
            interruptButton()
            IconButton(onClick = session::clear) { Icon(Icons.Rounded.ClearAll, "Clear output", tint = Color.LightGray) }
            IconButton(onClick = session::restart) { Icon(Icons.Rounded.Refresh, "Restart shell", tint = Color.LightGray) }
            if (standalone) IconButton(onClick = stop) {
                Icon(Icons.Rounded.StopCircle, "Stop shell", tint = Color(0xFFFF9998))
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            SelectionContainer(Modifier.fillMaxSize().verticalScroll(scroll)) {
                Text(output, color = Color(0xFFE4E4E7), fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)
            }
            androidx.compose.animation.AnimatedVisibility(visible = scroll.canScrollForward, modifier = Modifier.align(Alignment.BottomEnd),
                enter = fadeIn(), exit = fadeOut()) {
                IconButton(onClick = { scope.launch { scroll.animateScrollTo(scroll.maxValue) } },
                    modifier = Modifier.background(Color(0xFF26272D), CircleShape)) {
                    Icon(Icons.Rounded.ArrowDownward, "Latest output", tint = Ice)
                }
            }
        }
        val shape = RoundedCornerShape(18.dp)
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(Color(0xFF121316), shape)
            .border(1.dp, accent.copy(alpha = if (focused) .7f else .26f), shape), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(command, { command = it }, enabled = ready, modifier = Modifier.weight(1f)
                .onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = if (secret) "Hidden input" else "Shell command" }
                .onPreviewKeyEvent { event ->
                    when {
                        event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) send()
                            true
                        }
                        event.key == Key.C && event.isCtrlPressed && command.selection.collapsed -> {
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) interrupt()
                            true
                        }
                        else -> false
                    }
                },
                textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 15.sp),
                cursorBrush = SolidColor(Ice), singleLine = true,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false,
                    keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text),
                keyboardActions = KeyboardActions(onSend = { send() }),
                decorationBox = { field ->
                    Row(Modifier.heightIn(min = 48.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (secret) Icon(Icons.Rounded.Lock, null, tint = accent, modifier = Modifier.size(18.dp))
                        else Text("$", color = accent, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f)) { field() }
                    }
                })
            if (compact) interruptButton()
            IconButton(onClick = ::send, enabled = ready) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardReturn, "Send command", tint = if (ready) Ice else Color.Gray)
            }
        }
    }
}
