package app.caboose.ui

import app.caboose.agent.ToolNames
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ExampleTest {
    @Test fun itSaysThatItIsOne() { assertTrue("example" in Example.NOTE); assertTrue("nothing happens" in Example.NOTE) }
    @Test fun itUsesToolsTheAppHas() = Example.steps(Example.At.Asking).forEach { assertNotEquals("${it.name} has a name people read", it.name, ToolNames.plain(it.name)) }
    @Test fun noIsANo() {
        assertEquals("denied", Example.steps(Example.At.Skipped).last().status); assertTrue("did not set" in Example.answer(Example.At.Skipped))
        assertEquals("", Example.answer(Example.At.Asking)); assertFalse("no choice for good in an example", Example.gate.tool.isNotBlank())
    }
    /** Nothing it could store with, ask with or act with is within its reach. */
    @Test fun itHasNothingBehindIt() {
        val t = File("src/main/java/app/caboose/ui/ExampleUi.kt").readText()
        listOf("AppDb", "dao", "Prefs", "Vm", "Rh(", "LocalContext", "Intent", "app.caboose.net", "app.caboose.data").forEach { assertFalse(it, it in t) }
    }
}
