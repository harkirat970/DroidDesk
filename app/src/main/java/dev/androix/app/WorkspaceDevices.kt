package dev.androix.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.view.InputDevice
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.io.File

/** Grants are tied to a USB attachment, never a remembered vendor or product. */
object WorkspaceDevices {
    @Volatile private var requested: UsbDevice? = null
    private val busPath = Regex("/dev/bus/usb/[0-9]{3}/[0-9]{3}")
    fun attached(context: Context): List<UsbDevice> =
        context.getSystemService(UsbManager::class.java)?.deviceList?.values.orEmpty().filter {
            busPath.matches(it.deviceName) && it.deviceClass != UsbConstants.USB_CLASS_HUB
        }

    fun selected(context: Context): UsbDevice? {
        val old = requested ?: return null
        val device = attached(context).firstOrNull { it.deviceName == old.deviceName &&
            it.productId == old.productId && it.vendorId == old.vendorId }
        if (device == null) requested = null
        return device?.takeIf { context.getSystemService(UsbManager::class.java).hasPermission(it) }
    }

    fun choose(context: Context, device: UsbDevice?) {
        requested = device
        if (device == null) return
        val manager = context.getSystemService(UsbManager::class.java)
        if (!manager.hasPermission(device)) {
            val result = Intent(context.packageName + ".USB_PERMISSION").setPackage(context.packageName)
            manager.requestPermission(device, PendingIntent.getBroadcast(context, device.deviceId, result,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
    }

    fun controllers(): List<InputDevice> = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
        .filter { !it.isVirtual && (it.supportsSource(InputDevice.SOURCE_GAMEPAD) || it.supportsSource(InputDevice.SOURCE_JOYSTICK)) }

    fun sync(context: Context, control: File, container: Boolean = false) {
        val prefs = context.getSharedPreferences("androix", Context.MODE_PRIVATE)
        val usb = selected(context)
        val pads = if (prefs.getBoolean("controllers", true)) controllers() else emptyList()
        val data = buildString {
            if (usb != null) append("usb ${usb.deviceName} ${usb.vendorId} ${usb.productId}\n")
            for (pad in pads) append("pad ${pad.vendorId} ${pad.productId}\n")
            if (prefs.getBoolean(if (container) "containerPerformance" else "performance", false)) append("performance\n")
        }
        val file = File(control, "devices")
        if (file.isFile && file.readText() == data) return
        val tmp = File(control, "devices.new")
        tmp.writeText(data)
        android.system.Os.rename(tmp.path, file.path)
    }
}

@Composable
fun DevicesDialog(dismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("androix", Context.MODE_PRIVATE) }
    var pads by remember { mutableStateOf(prefs.getBoolean("controllers", true)) }
    var names by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf(emptyList<UsbDevice>()) }
    var active by remember { mutableStateOf<UsbDevice?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            devices = WorkspaceDevices.attached(context)
            active = WorkspaceDevices.selected(context)
            names = WorkspaceDevices.controllers().joinToString { it.name }
            delay(1000)
        }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Controllers & USB") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Game controllers", Modifier.weight(1f))
                Switch(pads, { pads = it; prefs.edit().putBoolean("controllers", it).apply() })
            }
            Text(names.ifBlank { "Pair a Bluetooth controller or connect one over USB OTG." })
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
                    .onFailure { error = "Bluetooth settings unavailable." }
            }) { Text("Pair Bluetooth device") }
            HorizontalDivider()
            Text("USB passthrough", style = MaterialTheme.typography.titleMedium)
            Text("Choose one accessory to give Debian direct access until you unplug it. Close apps using it before disconnecting.")
            if (devices.isEmpty()) Text("No USB accessories connected.")
            devices.forEach { device ->
                val connected = active == device
                OutlinedButton(onClick = {
                    error = null
                    runCatching { WorkspaceDevices.choose(context, if (connected) null else device) }
                        .onFailure { error = "Android could not grant access to this device." }
                }) {
                    Text((if (connected) "Disconnect " else "Connect ") + (device.productName ?: device.deviceName))
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Done") } })
}
