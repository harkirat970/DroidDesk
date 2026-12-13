package dev.androix.app

import android.app.Instrumentation
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object ViewerFullscreenProbe {
    fun check(instrumentation: Instrumentation, activity: MainActivity) {
        var active = activity
        fun openDesktop() = instrumentation.targetContext.startActivity(android.content.Intent(instrumentation.targetContext, MainActivity::class.java)
            .setAction(MainActivity.EXIT_FULLSCREEN).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
        openDesktop()
        var viewer: WebView? = null
        val deadline = System.currentTimeMillis() + 15000
        while (System.currentTimeMillis() < deadline) {
            instrumentation.runOnMainSync {
                active = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() ?: active
                viewer = find(active.window.decorView)
            }
            if (viewer != null && evaluate(instrumentation, viewer!!, "!!document.getElementById('noVNC_control_bar_anchor')") == "true") break
            Thread.sleep(200)
        }
        val web = checkNotNull(viewer) { "Desktop WebView was not created" }
        evaluate(instrumentation, web, """
            (() => {
                window.androixImageProbe = 'pending';
                const c = document.createElement('canvas'); c.width = 4; c.height = 4;
                c.getContext('2d').fillStyle = '#ff0000'; c.getContext('2d').fillRect(0, 0, 4, 4);
                Promise.all(['image/png', 'image/jpeg'].map(type => new Promise((resolve, reject) => {
                    const img = new Image(); img.onload = () => {
                        const output = document.createElement('canvas'); output.width = 4; output.height = 4;
                        const ctx = output.getContext('2d'); ctx.drawImage(img, 0, 0);
                        const pixel = ctx.getImageData(1, 1, 1, 1).data;
                        pixel[0] > 240 && pixel[1] < 15 ? resolve() : reject();
                    }; img.onerror = reject; img.src = c.toDataURL(type);
                }))).then(() => window.androixImageProbe = 'passed', () => window.androixImageProbe = 'failed');
            })();
        """.trimIndent())
        val imageDeadline = System.currentTimeMillis() + 10000
        var imageResult = ""
        while (System.currentTimeMillis() < imageDeadline) {
            imageResult = evaluate(instrumentation, web, "window.androixImageProbe")
            if (imageResult != "\"pending\"") break
            Thread.sleep(100)
        }
        check(imageResult == "\"passed\"") { "Inline PNG/JPEG desktop images did not render: $imageResult" }
        val loginDeadline = System.currentTimeMillis() + 15000
        while (System.currentTimeMillis() < loginDeadline && evaluate(instrumentation, web,
                "document.getElementById('noVNC_credentials_dlg').classList.contains('noVNC_open')") != "true") Thread.sleep(100)
        DesktopFrameProbe.withPassword(instrumentation.targetContext) { password ->
            evaluate(instrumentation, web, "document.getElementById('noVNC_password_input').value = ${org.json.JSONObject.quote(password)}; document.getElementById('noVNC_credentials_button').click();")
        }
        var rendered = false
        val renderDeadline = System.currentTimeMillis() + 20000
        while (System.currentTimeMillis() < renderDeadline) {
            val colors = evaluate(instrumentation, web, """
                (() => { const c = document.querySelector('#noVNC_container canvas');
                    if (!c || !c.width || !c.height) return 0;
                    const p = c.getContext('2d').getImageData(0, 0, c.width, c.height).data;
                    const colors = new Set();
                    for (let i = 0; i < p.length; i += 124) colors.add(p[i] + ',' + p[i+1] + ',' + p[i+2]);
                    return colors.size;
                })()
            """.trimIndent()).toIntOrNull() ?: 0
            if (colors > 64) { rendered = true; break }
            Thread.sleep(200)
        }
        check(rendered) { "GNOME did not render in the actual noVNC canvas" }
        instrumentation.uiAutomation.takeScreenshot()?.let { screenshot ->
            java.io.File(instrumentation.targetContext.cacheDir, "viewer-test.png").outputStream().use {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            val location = IntArray(2)
            var viewWidth = 0; var viewHeight = 0
            instrumentation.runOnMainSync { web.getLocationOnScreen(location); viewWidth = web.width; viewHeight = web.height }
            var colored = 0
            for (y in (location[1] + viewHeight / 10).coerceAtLeast(0) until (location[1] + viewHeight * 8 / 10).coerceAtMost(screenshot.height) step 4) {
                for (x in (location[0] + viewWidth / 10).coerceAtLeast(0) until (location[0] + viewWidth * 9 / 10).coerceAtMost(screenshot.width) step 4) {
                    val pixel = screenshot.getPixel(x, y)
                    val channels = listOf(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel), android.graphics.Color.blue(pixel))
                    if (channels.max() - channels.min() > 30) colored++
                }
            }
            screenshot.recycle()
            check(colored > 200) { "Canvas has desktop pixels but the phone screen is still grey ($colored colored samples)" }
        }
        val display = "(() => { const bar = document.getElementById('noVNC_control_bar_anchor'); return bar ? getComputedStyle(bar).display : 'missing'; })()"
        check(evaluate(instrumentation, web, display).let { it != "\"missing\"" && it != "\"none\"" }) { "Normal viewer toolbar missing" }
        for (hidden in listOf(true, false)) {
            if (hidden) {
                val button = findButton(instrumentation.uiAutomation.rootInActiveWindow, "Fullscreen desktop")
                check(button != null && button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) { "Fullscreen button was unavailable" }
            } else openDesktop()
            val until = System.currentTimeMillis() + 5000
            var matched = false
            while (System.currentTimeMillis() < until) {
                val result = evaluate(instrumentation, web, display)
                if ((result == "\"none\"") == hidden && result != "\"missing\"") { matched = true; break }
                Thread.sleep(100)
            }
            check(matched) { "Fullscreen toolbar visibility did not update ($hidden)" }
        }
    }

    private fun find(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun findButton(node: android.view.accessibility.AccessibilityNodeInfo?, description: String): android.view.accessibility.AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.contentDescription?.toString() == description) {
            var target: android.view.accessibility.AccessibilityNodeInfo = node
            while (!target.isClickable) target = target.parent ?: break
            return target
        }
        for (index in 0 until node.childCount) findButton(node.getChild(index), description)?.let { return it }
        return null
    }

    private fun evaluate(instrumentation: Instrumentation, view: WebView, script: String): String {
        var result = ""
        val latch = CountDownLatch(1)
        instrumentation.runOnMainSync { view.evaluateJavascript(script) { result = it; latch.countDown() } }
        if (!latch.await(5, TimeUnit.SECONDS)) {
            var state = ""
            instrumentation.runOnMainSync { state = "attached=${view.isAttachedToWindow}, visible=${view.windowVisibility}, size=${view.width}x${view.height}, url=${view.url}" }
            error("Viewer JavaScript timed out ($state)")
        }
        return result
    }
}
