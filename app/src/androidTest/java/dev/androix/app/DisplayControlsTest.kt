package dev.androix.app

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DisplayControlsTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val app = test.targetContext
    private val ui = test.uiAutomation

    private fun find(label: String): AccessibilityNodeInfo? {
        val root = ui.rootInActiveWindow ?: return null
        if (root.packageName != app.packageName) return null
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { search(it) }?.let { return it }
            }
            return null
        }
        return search(root)
    }

    private fun click(label: String) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 5000
        while (find(label) == null && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(200)
        val match = find(label)
        if (match == null) save("setup-missing")
        var node = checkNotNull(match) { "Missing $label" }
        while (!node.isClickable) node = checkNotNull(node.parent)
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        Thread.sleep(900)
    }

    private fun checkAwake(expected: Boolean) {
        test.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().single()
            assertEquals(expected, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
        }
    }

    private fun save(name: String) {
        assertEquals(app.packageName, ui.rootInActiveWindow?.packageName?.toString())
        val bitmap = checkNotNull(ui.takeScreenshot())
        try {
            File(app.cacheDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { bitmap.recycle() }
    }

    @Test fun homeAndDisplayControls() {
        val prefs = app.getSharedPreferences("androix", Context.MODE_PRIVATE)
        val previous = prefs.getBoolean("keepAwake", false)
        try {
            ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
            test.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Thread.sleep(1800)
            save("home-portrait")
            click("Display")
            save("display-panel")
            checkAwake(previous)
            click("Keep screen awake")
            checkAwake(!previous)
            click("Keep screen awake")
            checkAwake(previous)
            click("Display scale")
            for (label in listOf("250%", "300%", "350%")) assertNotNull(label, find(label))
            click("Close")
            click("Refresh rate")
            assertNotNull(find("System"))
            save("rates-panel")
            ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            Thread.sleep(800)
            ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            Thread.sleep(800)
            ui.setRotation(UiAutomation.ROTATION_FREEZE_90)
            Thread.sleep(1500)
            checkAwake(previous)
            save("home-landscape")
        } finally {
            if (prefs.getBoolean("keepAwake", false) != previous) prefs.edit().putBoolean("keepAwake", previous).commit()
            ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }

    @Test fun newUserCanReviewSetupWithoutInstallingOrChangingTheirWorkspace() {
        org.junit.Assume.assumeFalse(app.noBackupFilesDir.resolve("debian-proot/installed").isFile)
        val captured = java.util.concurrent.atomic.AtomicReference<SetupChoices>()
        try {
            ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
            val activity = test.startActivitySync(Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            test.runOnMainSync {
                activity.setContent {
                    FirstRun(SetupChoices("PROOT", Appearance.GLASS, "balanced", false, true, "desktop", emptySet()),
                        dismiss = {}, finish = { captured.set(it) })
                }
            }
            Thread.sleep(1600)
            save("welcome")
            click("Continue")
            save("setup-theme")
            click("Material You")
            click("Native")
            click("Continue")
            click("GIMP")
            save("choose-apps")
            click("Continue")
            click("Review installation")
            val selected = checkNotNull(captured.get())
            assertEquals(Appearance.MATERIAL, selected.appearance)
            assertEquals("native", selected.resolution)
            assertEquals("desktop", selected.username)
            assertEquals(setOf("gimp"), selected.extras)
        } finally {
            ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }
}
