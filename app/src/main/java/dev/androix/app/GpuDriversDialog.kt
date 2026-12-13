package dev.androix.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.androix.app.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun GpuDriversDialog(onDismiss: () -> Unit, onAction: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("androix", 0) }
    val state by RuntimeStore.state.collectAsState()
    var repo by remember { mutableStateOf(prefs.getString("gpuRepo", "MatrixhKa/mesa-turnip")!!) }
    var assets by remember { mutableStateOf(emptyList<GpuReleaseAsset>()) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var prepared by remember { mutableStateOf<String?>(null) }
    var digest by remember { mutableStateOf("") }
    val enabled = state.installed && !state.busy && !working
    fun fetch(block: suspend () -> Unit) {
        working = true; error = null; prepared = null
        scope.launch { try { block() } catch (e: Exception) { error = e.message ?: "Driver operation failed" } finally { working = false } }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !state.busy) fetch {
            digest = withContext(Dispatchers.IO) {
                val input = File(context.cacheDir, "gpu-import.package")
                try {
                    context.contentResolver.openInputStream(uri)!!.use { GpuDriverPackage.copyBounded(it, input) }
                    GpuDriverPackage.stage(input, File(RuntimeStore.directory(context), "driver-import"), "Local driver")
                } finally { input.delete() }
            }
            prepared = "Local Linux driver"
        }
    }
    AlertDialog(onDismissRequest = { if (!working) onDismiss() }, title = { Text("GPU drivers") }, text = {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Linux ARM64 / glibc · ZIP or .so")
            Text(state.renderer, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = enabled, onClick = { onAction(DebianService.GPU) }) { Text("Recommended") }
                TextButton(enabled = enabled, onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import file") }
            }
            OutlinedTextField(repo, { repo = it }, label = { Text("GitHub repository") }, singleLine = true, enabled = !working)
            TextButton(enabled = enabled, onClick = { fetch {
                assets = withContext(Dispatchers.IO) { GpuRepositories.releases(repo) }
                prefs.edit().putString("gpuRepo", repo).apply()
                if (assets.isEmpty()) error = "No ZIP or shared-library assets in the latest five releases."
            } }) { Text("Fetch releases") }
            for (asset in assets) TextButton(enabled = enabled, onClick = { fetch {
                digest = withContext(Dispatchers.IO) {
                    val file = File(context.cacheDir, "gpu-download.package")
                    try {
                        GpuRepositories.download(asset, file)
                        GpuDriverPackage.stage(file, File(RuntimeStore.directory(context), "driver-import"), "$repo · ${asset.name}", asset.sha256)
                    } finally { file.delete() }
                }
                prepared = asset.name
            } }) { Text("${asset.name} · ${asset.size / 1048576} MB") }
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            prepared?.let {
                Text("Ready: $it")
                Text("SHA-256: $digest", style = MaterialTheme.typography.bodySmall)
                Text("Compatibility checks passed. Runtime support still depends on your GPU. The previous driver is kept for restore.", style = MaterialTheme.typography.bodySmall)
                Button(enabled = enabled, onClick = { onAction(DebianService.DRIVER_IMPORT) }) { Text("Install selected driver") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            TextButton(enabled = enabled && state.gpuInstalled, onClick = { onAction(DebianService.DRIVER_RESTORE) }) { Text("Restore previous driver") }
            if (state.busy) Text("Stop Debian before changing drivers.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(enabled = !working, onClick = onDismiss) { Text("Close") } })
}
