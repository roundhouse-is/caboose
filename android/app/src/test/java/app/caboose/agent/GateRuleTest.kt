package app.caboose.agent

import org.junit.Assert.assertTrue
import org.junit.Test

class GateRuleTest {
    @Test fun everyRiskClassMayBecomeAlways() {
        listOf("read", "local", "phone", "remote", "send", "").forEach { assertTrue(it, GateRule.canAlways(it)) }
    }
}
