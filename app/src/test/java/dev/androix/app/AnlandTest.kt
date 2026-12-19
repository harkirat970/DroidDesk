package dev.androix.app

import dev.androix.app.runtime.Anland
import org.junit.Assert.*
import org.junit.Test

class AnlandTest {
    @Test fun acceptsOnlyTheSelectedBroker() {
        assertTrue(Anland.validSocket(Anland.GLOBAL, false))
        assertFalse(Anland.validSocket(Anland.GLOBAL, true))
        for (path in listOf("/data/local/tmp/anland-A8-42.sock", "/data/local/Droidspaces/Net/anland-ab12.sock")) {
            assertTrue(Anland.validSocket(path, true))
            assertFalse(Anland.validSocket(path, false))
        }
        for (path in listOf("", "/data/local/tmp/anland-../a.sock", "/data/local/tmp/anland-x.sock\n", "/tmp/anland-x.sock")) {
            assertFalse(Anland.validSocket(path, true))
        }
    }
}
