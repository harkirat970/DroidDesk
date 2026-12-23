package dev.androix.app

import dev.androix.app.runtime.ContainerSupport
import dev.androix.app.runtime.RuntimeState
import dev.androix.app.runtime.RuntimeStore
import dev.androix.app.runtime.cleanupStep
import dev.androix.app.runtime.finished
import dev.androix.app.runtime.stopping
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionLifecycleTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun stopHidesLiveControlsBeforeAllowingRestart() {
        val live = RuntimeState(busy = true, desktop = true, waylandSession = true,
            anlandSocket = "broker", stage = "Open Anland to connect", waylandInstalled = true)
        val pending = live.stopping()
        assertTrue(pending.busy)
        assertTrue(pending.waylandSession)
        assertFalse(pending.desktop)
        assertNull(pending.anlandSocket)
        assertEquals(pending, pending.stopping())
        val done = pending.finished()
        assertFalse(done.busy)
        assertFalse(done.waylandSession)
        assertTrue(done.waylandInstalled)
        assertEquals("Stopped", done.stage)
        assertEquals(done, live.finished())
        val x11 = RuntimeState(busy = true, desktop = true, shellReady = true, steamFocus = true)
        assertFalse(x11.stopping().shellReady)
        assertFalse(x11.finished().steamFocus)
    }

    @Test fun cleanupKeepsErrorsAndInstallResults() {
        val failed = RuntimeState(busy = true, desktop = true, error = "Failure", stage = "Needs attention")
        assertEquals(failed.copy(busy = false, desktop = false), failed.finished())
        val installed = RuntimeState(busy = true, stage = "Debian 13 installed", waylandInstalled = true)
        assertEquals(installed.copy(busy = false), installed.finished())
    }

    @Test fun logFailureDoesNotAbortFollowingCleanupOrPrintPrivatePaths() {
        val before = RuntimeStore.state.value
        try {
            RuntimeStore.change { RuntimeState(busy = true) }
            cleanupStep("Session log") { throw IOException("private path") }
            RuntimeStore.change { it.finished() }
            val done = RuntimeStore.state.value
            assertFalse(done.busy)
            assertTrue(done.log.contains("IOException"))
            assertFalse(done.log.contains("private path"))
        } finally {
            RuntimeStore.change { before }
        }
    }

    @Test fun limitsAreRewrittenPerKernelWithoutKeepingStaleQuotas() {
        val control = tmp.newFolder("control")
        val support = ContainerSupport(true, "Ready", memoryLimit = true, cpuLimit = true)
        fun limits() = control.resolve("container-memory").readText() to control.resolve("container-cpu").readText()
        support.writeLimits(control, 4, 2)
        assertEquals("4" to "2", limits())
        support.copy(cpuLimit = false).writeLimits(control, 8, 6)
        assertEquals("8" to "0", limits())
        support.copy(memoryLimit = false).writeLimits(control, 4, 1)
        assertEquals("0" to "1", limits())
        support.writeLimits(control, 0, 0)
        assertEquals("0" to "0", limits())
        support.writeLimits(control, 16, -1)
        assertEquals("0" to "0", limits())
    }
}
