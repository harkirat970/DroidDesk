package dev.androix.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.androix.app.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal fun activityLines(text: String, query: String): List<String> {
    val term = query.trim()
    return text.lineSequence().filter { it.isNotBlank() && it.contains(term, ignoreCase = true) }.toList()
}

@Composable
internal fun ActivityView(parent: String, mode: String, wayland: Boolean, bottom: androidx.compose.ui.unit.Dp,
                          onBack: () -> Unit, onStop: () -> Unit, onShare: (String) -> Unit) {
    val context = LocalContext.current
    val live by RuntimeStore.state.collectAsStateWithLifecycle()
    val load = !live.busy && live.log.isBlank()
    val saved by produceState("", mode, wayland, load) {
        value = if (!load) "" else withContext(Dispatchers.IO) {
            runCatching {
                listOfNotNull(RuntimeStore.directory(context), if (wayland) Anland.directory(context) else null)
                    .map { File(it, "last.log") }.filter { it.isFile }
                    .maxByOrNull { it.lastModified() }?.readText().orEmpty()
            }.getOrDefault("")
        }
    }
    val raw = if (load) saved else live.log
    val output = remember(raw) { readableSessionLog(raw) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val lines = remember(output, query) { activityLines(output, query) }
    val list = rememberLazyListState()
    val compact = LocalConfiguration.current.screenHeightDp < 500
    val scheme = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val dismiss = { searching = false; query = "" }
    BackHandler(searching, dismiss)
    var follow by rememberSaveable { mutableStateOf(live.busy) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { moving ->
            if (moving) follow = false else if (list.layoutInfo.totalItemsCount > 0) follow = !list.canScrollForward
        }
    }
    LaunchedEffect(output, query, follow) {
        if (follow && query.isBlank() && lines.isNotEmpty()) list.requestScrollToItem(lines.lastIndex)
    }
    Box(Modifier.fillMaxSize().imePadding().padding(bottom = bottom), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 800.dp).fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to $parent") }
                if (searching) {
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    TextField(query, {
                        query = it
                        follow = false
                        list.requestScrollToItem(0)
                    }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                        placeholder = { Text("Find in log") }, shape = RoundedCornerShape(18.dp),
                        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent))
                    IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, "Close search") }
                } else {
                    Text("Activity", Modifier.weight(1f), fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { searching = true }, enabled = output.isNotBlank()) { Icon(Icons.Rounded.Search, "Search log") }
                    IconButton(onClick = { onShare(output) }, enabled = output.isNotBlank()) { Icon(Icons.Rounded.Share, "Share log") }
                    if (live.busy && !live.removing) IconButton(onClick = onStop) {
                        Icon(Icons.Rounded.StopCircle, "Stop operation", tint = scheme.error)
                    }
                }
            }
            if (!compact || !searching) Text(when {
                query.isNotBlank() -> if (lines.size == 1) "1 matching line" else "${lines.size} matching lines"
                load -> "Last session"
                else -> live.stage
            }, Modifier.padding(horizontal = 10.dp, vertical = if (compact) 2.dp else 12.dp),
                fontSize = 13.sp, maxLines = 2, color = scheme.onSurfaceVariant)
            Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(22.dp)).background(scheme.surface)) {
                if (lines.isEmpty()) Text(when {
                    query.isNotBlank() -> "No matches"
                    live.busy -> "Waiting for output…"
                    else -> "Your next session log will appear here."
                }, Modifier.align(Alignment.Center).padding(20.dp), color = scheme.onSurfaceVariant)
                else SelectionContainer {
                    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(16.dp)) {
                        items(lines) { line ->
                            Text(line, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 19.sp,
                                color = if (line.contains("error", true) || line.contains("failed", true)) scheme.error else scheme.onSurface)
                        }
                    }
                }
                val canJump by remember { derivedStateOf { list.canScrollForward } }
                if (canJump && !follow && !searching && lines.isNotEmpty()) {
                    FilledIconButton(onClick = { follow = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp)) {
                        Icon(Icons.Rounded.KeyboardDoubleArrowDown, "Jump to latest")
                    }
                }
            }
        }
    }
}
