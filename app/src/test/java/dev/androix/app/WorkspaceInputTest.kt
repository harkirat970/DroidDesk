package dev.androix.app

import dev.androix.app.runtime.AccountInput
import dev.androix.app.runtime.DesktopResolution
import org.junit.Assert.*
import org.junit.Test

class WorkspaceInputTest {
    @Test fun displayOptionsKeepTheDesktopProportionalAndUseAvailableRates() {
        assertArrayEquals(intArrayOf(0, 0, 2400, 1080), DesktopResolution.viewport(2400, 1080, 1600, 720))
        assertArrayEquals(intArrayOf(0, 357, 1080, 486), DesktopResolution.viewport(1080, 1200, 2400, 1080))
        assertArrayEquals(intArrayOf(240, 0, 1920, 1080), DesktopResolution.viewport(2400, 1080, 1280, 720))
        assertTrue(DesktopResolution.scales.containsAll(listOf(100, 250, 300, 350)))
        val modes = listOf(Triple(1080, 2400, 120f), Triple(1080, 2400, 59.94f),
            Triple(1080, 2400, 119.9f), Triple(1440, 3200, 144f))
        assertEquals(listOf(60, 120), DesktopResolution.refreshRates(1080, 2400, modes))
    }
    @Test fun balancedLandscapePreservesThePhonesShapeWithoutUpscaling() {
        assertEquals(DesktopResolution(2400, 1080), DesktopResolution.landscape(1080, 2400))
        assertEquals(DesktopResolution(1600, 720), DesktopResolution.landscape(2400, 1080, true))
        assertEquals(DesktopResolution(1600, 720), DesktopResolution.landscape(1080, 2400, true))
        assertEquals(DesktopResolution(1200, 600), DesktopResolution.landscape(600, 1200, true))
    }
    @Test fun accountNamesCannotTargetSystemAccountsOrEscapeHome() {
        for (name in listOf("root", "messagebus", "_apt", "../test", "test/name", "a\nroot", "bad:name", "name;id", "")) assertFalse(name, AccountInput.validUsername(name))
        assertTrue(AccountInput.validUsername("alex-12"))
    }
    @Test fun passwordProtocolRejectsExtraLinesButSupportsLongPasswords() {
        assertFalse(AccountInput.validPassword("1234567"))
        assertFalse(AccountInput.validPassword("eight123\nroot:newpass"))
        assertFalse(AccountInput.validPassword("eight123\u0000"))
        assertTrue(AccountInput.validPassword("long password:with spaces"))
    }
    @Test fun resolutionsCannotOverflowOrAllocateUnboundedFrames() {
        assertTrue(DesktopResolution.valid("native"))
        assertEquals(DesktopResolution(2560, 1440), DesktopResolution.parse("2560x1440"))
        for (value in listOf("0x0", "-1x720", "9999999999x720", "4096x4096", "1920x1080x2", "1920;id", "319x240")) assertNull(value, DesktopResolution.parse(value))
    }
}
