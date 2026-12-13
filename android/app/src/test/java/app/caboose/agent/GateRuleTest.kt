package app.caboose.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GateRuleTest {
    @Test fun readsAndLocalWorkMayBecomeAlways() {
        assertTrue(GateRule.canAlways("read"))
        assertTrue(GateRule.canAlways("local"))
    }

    @Test fun phoneAndRemoteNeverBecomeAlways() {
        assertFalse(GateRule.canAlways("phone"))
        assertFalse(GateRule.canAlways("remote"))
        assertFalse(GateRule.canAlways("send"))
        assertFalse(GateRule.canAlways(""))
    }

    @Test fun hintSaysWhy() {
        assertEquals("Phone actions always ask first.", GateRule.hint("phone"))
        assertTrue(GateRule.hint("remote").contains("write"))
    }
}
