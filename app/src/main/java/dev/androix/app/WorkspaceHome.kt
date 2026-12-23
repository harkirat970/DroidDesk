package dev.androix.app

import android.app.ActivityManager
import android.graphics.BitmapFactory
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.androix.app.runtime.RuntimeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal enum class Workspace(val title: String, val description: String) {
    BOOKWORM("Debian 12", "Bookworm  ·  GNOME X11"),
    TRIXIE("Debian 13", "Trixie  ·  GNOME Wayland"),
    VM("Virtual machine", "KVM")
}

internal fun RuntimeState.primaryWorkspace(allowWayland: Boolean, preferred: String? = null): Workspace = when {
    anlandSocket != null || (busy && waylandSession) -> Workspace.TRIXIE
    busy && !nativeDisplay -> Workspace.VM
    installed && preferred == Workspace.BOOKWORM.name -> Workspace.BOOKWORM
    !busy && allowWayland && waylandInstalled -> Workspace.TRIXIE
    else -> Workspace.BOOKWORM
}

// Keep one downsampled copy while navigating. The full image is only needed by the installer.
@Composable
internal fun rememberDesktopArt(needed: Boolean): ImageBitmap? {
    val resources = LocalResources.current
    return produceState<ImageBitmap?>(null, needed) {
        if (needed && value == null) value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeResource(resources, R.drawable.debian13, BitmapFactory.Options().apply {
                inScaled = false
                inSampleSize = 2
            })?.asImageBitmap()
        }
    }.value
}

@Composable
private fun BoxScope.WorkspaceArt(wayland: Boolean, image: ImageBitmap?) {
    if (wayland) {
        if (image != null) Image(image, null, Modifier.matchParentSize().graphicsLayer {
            translationX = size.width * .23f
            scaleX = 1.26f
            scaleY = 1.26f
        }, contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to Color(0xFF07192C), .32f to Color(0xF0092036), .80f to Color.Transparent
        )))
    } else {
        Canvas(Modifier.matchParentSize()) {
            val origin = Offset(size.width * .94f, size.height * .25f)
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
    }
}

@Composable
internal fun WorkspaceCard(
    workspace: Workspace, state: RuntimeState, art: ImageBitmap?, compact: Boolean,
    open: () -> Unit, options: () -> Unit, stop: () -> Unit,
    pinned: Boolean = false, onPin: (() -> Unit)? = null
) {
    val wayland = workspace == Workspace.TRIXIE
    val installed = if (wayland) state.waylandInstalled else state.installed
    val needsUser = workspace == Workspace.BOOKWORM && installed && state.username == null
    val status = when {
        state.desktop -> "Running"
        state.shellReady -> "Shell active"
        state.busy -> "In progress"
        !installed -> "Not installed"
        needsUser -> "Account needed"
        else -> "Ready"
    }
    val action = when {
        state.anlandSocket != null -> "Open Anland"
        state.desktop -> "Open desktop"
        state.shellReady -> "Open shell"
        !installed -> "Set up ${workspace.title}"
        needsUser -> "Set up account"
        else -> "Start desktop"
    }
    val shape = RoundedCornerShape(30.dp)
    val source = remember { MutableInteractionSource() }
    val running = state.desktop || state.shellReady
    val accent = if (wayland) Color(0xFFC0E8FF) else Color(0xFFDBD4FF)
    Box(Modifier.fillMaxWidth().clip(shape).background(if (wayland) Color(0xFF061827) else Color(0xFF1C1931))
            ) {
        WorkspaceArt(wayland, art)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            listOf(Color.White.copy(.045f), Color.Transparent, Color.Black.copy(.19f)))))
        Box(Modifier.matchParentSize().border(1.dp, Brush.linearGradient(
            listOf(Color.White.copy(.32f), Color.White.copy(.025f), Color.White.copy(.16f))), shape))
        Column(Modifier.fillMaxWidth().padding(horizontal = 21.dp, vertical = if (compact) 10.dp else 19.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.background(Color.Black.copy(alpha = .32f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(Modifier.size(7.dp).background(if (state.desktop || state.shellReady) Color(0xFF59ECAB) else accent, CircleShape))
                    Text(status, color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.weight(1f))
                if (onPin != null) IconButton(onClick = onPin) {
                    Icon(if (pinned) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        if (pinned) "On Home" else "Use ${workspace.title} on Home",
                        tint = if (pinned) accent else Color.White)
                }
                if (workspace != Workspace.VM) IconButton(onClick = options) {
                    Box(Modifier.size(38.dp).background(Color.Black.copy(alpha = .38f), CircleShape)
                        .border(1.dp, Color.White.copy(alpha = .22f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.MoreHoriz, "${workspace.title} settings", tint = Color.White)
                    }
                }
            }
            Spacer(Modifier.height(if (compact) 2.dp else 20.dp))
            Text(workspace.title, color = Color.White, fontSize = if (compact) 28.sp else 36.sp, lineHeight = if (compact) 32.sp else 42.sp,
                letterSpacing = (-.9).sp, fontWeight = FontWeight.Bold)
            Text(workspace.description, color = accent, fontSize = 14.sp, lineHeight = 21.sp)
            if (!state.busy || state.desktop || state.shellReady) {
                Spacer(Modifier.height(if (compact) 12.dp else 30.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = open, modifier = Modifier.weight(1f, fill = false).heightIn(min = 50.dp).pressFeedback(source),
                        interactionSource = source,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0A1420)),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
                        Icon(when { running -> Icons.Rounded.OpenInNew; needsUser -> Icons.Rounded.Person; installed -> Icons.Rounded.PlayArrow; else -> Icons.Rounded.Download }, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(action, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (state.desktop || state.shellReady) FilledIconButton(onClick = stop, modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xDF351D2A))) {
                        Icon(Icons.Rounded.Stop, "Stop ${workspace.title}", tint = Color(0xFFFFADAC))
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

private data class Capacity(val available: Long, val total: Long)
private data class ResourcesSnapshot(val ram: Capacity, val disk: Capacity, val warning: String?)

@Composable
internal fun PhoneOverview(open: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val stats by produceState<ResourcesSnapshot?>(null, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = withContext(Dispatchers.IO) {
                    val memory = ActivityManager.MemoryInfo()
                    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
                    val disk = StatFs(context.noBackupFilesDir.path)
                    val hot = Build.VERSION.SDK_INT >= 29 &&
                        context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
                    ResourcesSnapshot(Capacity(memory.availMem, memory.totalMem), Capacity(disk.availableBytes, disk.totalBytes),
                        when {
                            hot -> "Phone is hot. Let it cool before starting a heavy app."
                            memory.lowMemory -> "Low memory. Close unused apps to free up space."
                            else -> null
                        })
                }
                delay(10_000)
            }
        }
    }
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val glass = scheme.background == Color.Black
    Surface(onClick = open, modifier = Modifier.pressFeedback(source), interactionSource = source,
        shape = RoundedCornerShape(24.dp), color = scheme.surface, border = deskBorder(glass)) {
        Column(Modifier.fillMaxWidth().deskSheen(glass).padding(18.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.PhoneAndroid, null, tint = scheme.secondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(9.dp))
                Text(Build.MODEL, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("Android ${Build.VERSION.RELEASE}", fontSize = 12.sp, color = scheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "This phone", tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                CapacityMeter("Available RAM", stats?.ram, scheme.secondary)
                CapacityMeter("Free storage", stats?.disk, if (scheme.background == Color.Black) Color(0xFFB9ACFC) else scheme.tertiary)
            }
            stats?.warning?.let { Text(it, fontSize = 13.sp, color = scheme.error) }
        }
    }
}

@Composable
private fun RowScope.CapacityMeter(label: String, capacity: Capacity?, color: Color) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if (capacity == null) "—" else "%.1f GiB".format(capacity.available / 1073741824.0),
            fontSize = 20.sp, fontWeight = FontWeight.Medium)
        val fraction = if (capacity == null || capacity.total <= 0) 0f else capacity.available.toFloat() / capacity.total
        val progress = animateFloatAsState(fraction.coerceIn(0f, 1f),
            if (LocalDeskMotion.current) tween(460) else snap(), label = label)
        Canvas(Modifier.fillMaxWidth().height(9.dp)) {
            val count = 32
            val pitch = size.width / count
            for (i in 0 until count) {
                val x = (i + .5f) * pitch
                val fill = (progress.value * count - i).coerceIn(0f, 1f)
                drawLine(color.copy(alpha = .16f + .84f * fill), Offset(x, pitch * .25f),
                    Offset(x, size.height - pitch * .25f), pitch * .52f, StrokeCap.Round)
            }
        }
    }
}
