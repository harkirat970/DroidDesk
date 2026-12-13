package dev.androix.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable fun DebianShell(session: ShellSession?, status: String, canStart: Boolean, start: () -> Unit,
                            standalone: Boolean, stop: () -> Unit, modifier: Modifier = Modifier) {
    if (session == null) {
        Column(modifier.fillMaxSize().background(Color.Black), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Text("Debian shell", color = Color.White, fontSize = 22.sp)
            Text(status, color = Color.LightGray, modifier = Modifier.padding(16.dp))
            if (canStart) Button(onClick = start) { Text("Start shell") }
        }
        return
    }
    val output by session.output.collectAsState()
    val secret by session.secret.collectAsState()
    var command by remember(secret) { mutableStateOf("") }
    val scroll = rememberScrollState()
    LaunchedEffect(Unit) { session.start() }
    LaunchedEffect(output) { scroll.scrollTo(scroll.maxValue) }
    val send = { session.send(command); command = "" }
    Column(modifier.fillMaxSize().background(Color.Black).imePadding().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Debian", color = Color.White, fontSize = 22.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { session.interrupt() }) { Text("Ctrl+C") }
            if (standalone) TextButton(onClick = stop) { Text("Stop") }
            IconButton(onClick = { session.clear() }) { Icon(Icons.Rounded.ClearAll, "Clear output", tint = Color.Gray) }
            IconButton(onClick = { session.restart() }) { Icon(Icons.Rounded.Refresh, "Restart shell", tint = Color.Gray) }
        }
        SelectionContainer(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            Text(output, color = Color(0xFFE4E4E7), fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$ ", color = Ice, fontFamily = FontFamily.Monospace)
            BasicTextField(command, { command = it }, Modifier.weight(1f), textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                cursorBrush = SolidColor(Color.White), singleLine = true,
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false,
                    keyboardType = if (secret) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Text),
                keyboardActions = KeyboardActions(onSend = { send() }))
            IconButton(onClick = { send() }) { Icon(Icons.Rounded.KeyboardReturn, "Send command", tint = Color.White) }
        }
    }
}
