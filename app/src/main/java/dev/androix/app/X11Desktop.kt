package dev.androix.app

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.x11.LorieView
import dev.androix.app.runtime.X11Runtime
import dev.androix.app.runtime.DesktopResolution

@Composable
fun X11Desktop(modifier: Modifier = Modifier, keyboardRequest: Int = 0, resolution: String = "1280x720",
               clipboard: Boolean = false, directTouch: Boolean = false, zoom: Int = 100, refresh: Int = 0,
               captureKeyboard: Boolean = false) {
    val context = LocalContext.current
    val server by X11Runtime.server.collectAsState()
    var view by remember { mutableStateOf<LorieView?>(null) }
    DisposableEffect(view, captureKeyboard, context) {
        val target = view
        val window = (context as? android.app.Activity)?.window
        val previous = window?.callback
        val capture = if (target != null && captureKeyboard && previous != null) {
            target.setKeyboardCapture(true)
            object : android.view.Window.Callback by previous {
                override fun dispatchKeyEvent(event: android.view.KeyEvent) =
                    target.routeExternalKey(event) || previous.dispatchKeyEvent(event)
                override fun dispatchKeyShortcutEvent(event: android.view.KeyEvent) =
                    target.routeExternalKey(event) || previous.dispatchKeyShortcutEvent(event)
            }
        } else null
        if (capture != null) window?.callback = capture
        onDispose {
            if (capture != null && window?.callback === capture) window.callback = previous
            target?.setKeyboardCapture(false)
        }
    }
    val size = DesktopResolution.parse(resolution) ?: DesktopResolution(1280, 720)
    var handled by remember { mutableIntStateOf(keyboardRequest) }
    LaunchedEffect(keyboardRequest) {
        if (keyboardRequest != handled) view?.let {
            handled = keyboardRequest
            it.requestFocus()
            val ime = context.getSystemService(InputMethodManager::class.java)
            if (androidx.core.view.ViewCompat.getRootWindowInsets(it)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true)
                ime.hideSoftInputFromWindow(it.windowToken, 0)
            else ime.showSoftInput(it, InputMethodManager.SHOW_IMPLICIT)
        }
    }
    AndroidView(modifier = modifier, factory = { LorieView(it).also { surface -> view = surface } },
        update = {
            it.setResolution(size.width, size.height, resolution == "native")
            it.setDisplayOptions(zoom, refresh)
            it.attachServer(server)
            it.setClipboardSharing(clipboard)
            it.setDirectTouch(directTouch)
        },
        onRelease = {
            if (it.hasFocus()) context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
            view = null
            it.dispose()
        })
}
