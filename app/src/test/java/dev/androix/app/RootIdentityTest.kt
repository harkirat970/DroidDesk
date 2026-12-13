package dev.androix.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootIdentityTest {
    @Test fun acceptsActualRootIdentity() {
        assertTrue(RootIdentity.granted(ShellResult("0\n", 0, false)))
    }
    @Test fun rejectsAndroidAppIdentity() {
        assertFalse(RootIdentity.granted(ShellResult("10234\n", 0, false)))
    }
    @Test fun rejectsFailureEvenWithRootLookingOutput() {
        assertFalse(RootIdentity.granted(ShellResult("0\n", 1, false)))
        assertFalse(RootIdentity.granted(ShellResult("0\n", 0, true)))
        assertFalse(RootIdentity.granted(ShellResult("error 0\n", 0, false)))
    }
}
