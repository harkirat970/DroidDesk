package dev.androix.app

import android.Manifest
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.androix.app.runtime.*
import kotlinx.coroutines.delay

@Composable
internal fun MediaOptions(running: Boolean, sound: Boolean, dismiss: () -> Unit) {
    val context = LocalContext.current
    val mic by DesktopMedia.mic.collectAsStateWithLifecycle()
    val camera by DesktopMedia.camera.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) Toast.makeText(context, "Permission denied. Sharing stays off.", Toast.LENGTH_SHORT).show()
        else if (RuntimeStore.visible && RuntimeStore.state.value.desktop) {
            when (pending) {
                "MIC" -> DesktopMedia.mic.value = true
                "Front", "Rear" -> DesktopMedia.camera.value = pending
            }
        }
        pending = ""
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Media & hardware") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Use DroidDesk Player in Debian for Android playback. Export Video saves an H.264 copy. For recording and streaming, run droiddesk-video --help.")
            HorizontalDivider()
            Text(if (running) "Sharing gives apps in Debian access until you turn it off or leave DroidDesk."
                else "Start the desktop to share the camera or microphone.")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Microphone", Modifier.weight(1f))
                Switch(checked = mic, enabled = running && sound && pending.isEmpty(), onCheckedChange = {
                    if (it) {
                        pending = "MIC"
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        DesktopMedia.mic.value = false
                        DesktopMedia.captureSockets["MIC"]?.close()
                    }
                })
            }
            Text(if (sound) "Available as a PulseAudio input." else "Turn on Desktop sound first.", style = MaterialTheme.typography.bodySmall)
            Text("Camera")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (lens in listOf("Off", "Front", "Rear")) {
                    FilterChip(selected = lens == (camera ?: "Off"), enabled = running && pending.isEmpty(),
                        label = { Text(lens) }, onClick = {
                            DesktopMedia.camera.value = null
                            DesktopMedia.captureSockets["CAMERA"]?.close()
                            if (lens != "Off") {
                                pending = lens
                                permission.launch(Manifest.permission.CAMERA)
                            }
                        })
                }
            }
            Text("Choose DroidDesk Camera in PipeWire apps or open Phone Camera to preview it. Allow camera access in your browser too.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Done") } })
}

@Composable
internal fun GuestPlayer(video: GuestVideo) {
    val context = LocalContext.current
    val player = remember(video) { MediaPlayer() }
    var ready by remember(video) { mutableStateOf(false) }
    var playing by remember(video) { mutableStateOf(false) }
    var position by remember(video) { mutableFloatStateOf(0f) }
    var seeking by remember(video) { mutableStateOf(false) }
    var ratio by remember(video) { mutableFloatStateOf(16f / 9f) }
    fun failed() {
        Toast.makeText(context, "Cannot play this file. Try VLC in Debian.", Toast.LENGTH_LONG).show()
        video.close()
    }
    DisposableEffect(player) {
        onDispose {
            video.close()
            player.release()
        }
    }
    LaunchedEffect(playing, seeking) {
        while (playing && !seeking) {
            position = player.currentPosition.toFloat()
            delay(400)
        }
    }
    Dialog(onDismissRequest = video::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            AndroidView(modifier = Modifier.aspectRatio(ratio), factory = { ctx ->
                SurfaceView(ctx).apply {
                    keepScreenOn = true
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, height: Int) = Unit
                        override fun surfaceDestroyed(h: SurfaceHolder) { runCatching { player.setDisplay(null) } }
                        override fun surfaceCreated(h: SurfaceHolder) {
                            runCatching {
                                player.setDisplay(h)
                                if (ready) return
                                player.setOnVideoSizeChangedListener { _, w, height ->
                                    if (w > 0 && height > 0) ratio = w.toFloat() / height
                                }
                                player.setOnPreparedListener {
                                    ready = true
                                    it.start()
                                    playing = true
                                    RuntimeStore.log("Android video playback started · ${it.videoWidth} × ${it.videoHeight}")
                                }
                                player.setOnCompletionListener { video.close() }
                                player.setOnErrorListener { _, _, _ -> failed(); true }
                                player.setDataSource(video)
                                player.prepareAsync()
                            }.onFailure { failed() }
                        }
                    })
                }
            })
            if (ready) Row(Modifier.align(Alignment.BottomCenter).background(Color.Black.copy(alpha = .55f))
                .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    if (playing) player.pause() else player.start()
                    playing = !playing
                }) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play or pause", tint = Color.White) }
                Slider(position, { seeking = true; position = it }, Modifier.weight(1f),
                    valueRange = 0f..player.duration.coerceAtLeast(1).toFloat(),
                    onValueChangeFinished = { player.seekTo(position.toInt()); seeking = false })
                IconButton(onClick = video::close) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
            } else CircularProgressIndicator()
        }
    }
}
