package dev.androix.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.androix.app.runtime.*
import kotlinx.coroutines.*
import java.io.File
import android.os.StatFs

@Composable fun VmSettings(busy: Boolean, onStart: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Requires root, KVM and a bootable disk matching the phone’s architecture.") }
    var importing by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val image = remember { File(context.noBackupFilesDir, "debian/vm/guest.qcow2") }
    var imported by remember { mutableStateOf(image.isFile) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            importing = true
            try {
                withContext(Dispatchers.IO) {
                    image.parentFile!!.mkdirs()
                    val temporary = File(image.parentFile, "import.part")
                    try {
                        context.contentResolver.openInputStream(uri)!!.use { input ->
                            val header = ByteArray(104); var n = 0
                            while (n < header.size) { val count = input.read(header, n, header.size - n); check(count > 0); n += count }
                            VmDisk.validateHeader(header)
                            temporary.outputStream().use { out ->
                                out.write(header); val buffer = ByteArray(65536); var total = 104L
                                while (true) {
                                    val count = input.read(buffer); if (count < 0) break
                                    total += count
                                    check(total <= 32L * 1024 * 1024 * 1024 && StatFs(image.parentFile!!.path).availableBytes > 512L * 1024 * 1024) { "Insufficient storage or image exceeds 32 GiB" }
                                    out.write(buffer, 0, count)
                                }
                            }
                        }
                        check(temporary.renameTo(image)) { "Could not save disk" }
                    } finally { temporary.delete() }
                }
                imported = true; status = "Disk imported."
            } catch (e: Exception) { status = e.message ?: "Import failed" }
            finally { importing = false }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("KVM", style = MaterialTheme.typography.headlineMedium)
        Text(status, style = MaterialTheme.typography.bodySmall)
        Text("Uses the rooted Debian installation as its QEMU host. Import a preconfigured ARM64 (or x86-64) QCOW2 disk. This boots your image; it does not install GNOME inside the VM.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled = !busy && !importing, onClick = {
            scope.launch { status = ShellRunner.run("if [ -c /dev/kvm ]; then echo 'KVM device present; VM launch will verify access.'; else echo 'KVM unavailable on this kernel.'; fi", context.filesDir, true).output }
        }) { Text("Check KVM") }
        OutlinedButton(enabled = !busy && !importing, onClick = { chooser.launch(arrayOf("application/octet-stream", "application/x-qemu-disk", "*/*")) }) { Text(if (importing) "Importing…" else if (imported) "Replace disk" else "Import disk") }
        OutlinedTextField(password, { password = it.take(8) }, label = { Text("Viewer password · 8 characters") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
        Button(enabled = !busy && !importing && imported && password.length == 8 && password.all { it.code in 33..126 }, onClick = { onStart(password); password = "" }) { Text("Start VM") }
    }
}
