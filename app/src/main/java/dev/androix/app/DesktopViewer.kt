package dev.androix.app

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.*
import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DesktopViewer(modifier: Modifier = Modifier, fullscreen: Boolean = false) {
    val currentFullscreen by rememberUpdatedState(fullscreen)
    var failed by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<WebView?>(null) }
    Box(modifier) {
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
        WebView(context).apply {
            viewer = this
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportMultipleWindows(false)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    view?.setDesktopFullscreen(currentFullscreen)
                }
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame == true) failed = true
                }
                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                    if (request?.isForMainFrame == true) failed = true
                }
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    return uri.scheme != "http" || uri.host != "127.0.0.1" || uri.port != 6080
                }
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    if (uri.scheme == "http" && uri.host == "127.0.0.1" && uri.port == 6080) return null
                    // noVNC decodes Tight JPEG/PNG rectangles and cursor images
                    // through data URLs. Blocking these stalls its render queue.
                    if (!request.isForMainFrame && uri.scheme == "data" &&
                        (uri.schemeSpecificPart.startsWith("image/jpeg;base64,", ignoreCase = true) ||
                         uri.schemeSpecificPart.startsWith("image/png;base64,", ignoreCase = true))) return null
                    return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), "Blocked".byteInputStream())
                }
            }
            loadUrl("http://127.0.0.1:6080/vnc.html?autoconnect=true&resize=scale&reconnect=true")
        }
    }, update = { it.setDesktopFullscreen(fullscreen) }, onRelease = { viewer = null; it.stopLoading(); it.destroy() })
    if (failed) Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).padding(24.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Desktop viewer could not connect")
        TextButton(onClick = { failed = false; viewer?.reload() }) { Text("Reconnect") }
    }
    }
}

private fun WebView.setDesktopFullscreen(fullscreen: Boolean) {
    evaluateJavascript("""
        (() => {
            let style = document.getElementById('androix-fullscreen');
            if (!style) { style = document.createElement('style'); style.id = 'androix-fullscreen'; document.head.appendChild(style); }
            style.textContent = ${if (fullscreen) "\"#noVNC_control_bar_anchor { display: none !important; }\"" else "\"\""};
        })();
    """.trimIndent(), null)
}
