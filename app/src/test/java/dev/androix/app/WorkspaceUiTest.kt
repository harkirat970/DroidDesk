package dev.androix.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import dev.androix.app.runtime.RuntimeState
import dev.androix.app.runtime.readableSessionLog
import org.junit.Assert.*
import org.junit.Test

class WorkspaceUiTest {
    private val both = RuntimeState(installed = true, waylandInstalled = true)

    @Test fun pinnedDesktopNeverOverridesAnActiveSessionOrAMissingInstall() {
        val pin = Workspace.BOOKWORM.name
        assertEquals(Workspace.BOOKWORM, both.primaryWorkspace(true, pin))
        assertEquals(Workspace.TRIXIE, both.copy(installed = false).primaryWorkspace(true, pin))
        assertEquals(Workspace.TRIXIE, both.copy(busy = true, waylandSession = true).primaryWorkspace(true, pin))
        assertEquals(Workspace.TRIXIE, both.primaryWorkspace(true, "unknown"))
    }

    @Test fun logMatchesIgnoreCaseAndDiscardBlankLines() {
        assertEquals(listOf("GPU on", "gpu off"), activityLines("GPU on\n\nAudio\ngpu off", " gpu "))
        assertTrue(activityLines("", "").isEmpty())
    }

    @Test fun activityKeepsLogContentAndRemovesShellColorCommands() {
        assertEquals("[+] Ready\n[12] done", readableSessionLog("\u001B[1;32m[+]\u001B[0m Ready\r\n[12] done"))
    }

    @Test fun preferWaylandOnlyWhenInstalledAndSupported() {
        assertEquals(Workspace.TRIXIE, both.primaryWorkspace(true))
        assertEquals(Workspace.BOOKWORM, both.primaryWorkspace(false))
        assertEquals(Workspace.BOOKWORM, RuntimeState().primaryWorkspace(true))
    }

    @Test fun activeSessionOverridesIdlePreference() {
        val busy = both.copy(busy = true)
        assertEquals(Workspace.BOOKWORM, busy.primaryWorkspace(true))
        assertEquals(Workspace.BOOKWORM, busy.copy(shellReady = true).primaryWorkspace(true))
        assertEquals(Workspace.BOOKWORM, busy.copy(desktop = true).primaryWorkspace(true))
        assertEquals(Workspace.VM, busy.copy(nativeDisplay = false).primaryWorkspace(true))
        assertEquals(Workspace.TRIXIE, busy.copy(nativeDisplay = false, waylandSession = true).primaryWorkspace(true))
        assertEquals(Workspace.TRIXIE, busy.copy(anlandSocket = "socket", desktop = true).primaryWorkspace(true))
    }

    @Test fun searchCombinesTermsAndDropsEmptyGroups() {
        fun results(query: String) = SettingsIndex(query).apply {
            group("PERSONALIZE") { row(null, "Debian 13", "Wayland display and account") {} }
            group("INPUT") {
                toggle(Icons.Rounded.Settings, "External keyboard", "USB and Bluetooth", false) {}
                row(null, "Direct touch", "Gestures") {}
            }
        }.groups
        assertEquals(listOf("PERSONALIZE", "INPUT"), results("  ").keys.toList())
        assertEquals(1, results("  blue   INPUT KeY ")["INPUT"]?.size)
        assertEquals(setOf("PERSONALIZE"), results("wayland 13").keys)
        assertTrue(results("keyboard wayland").isEmpty())
    }
}
