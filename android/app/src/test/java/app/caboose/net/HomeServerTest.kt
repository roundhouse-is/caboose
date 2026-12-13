package app.caboose.net

import app.caboose.agent.SavedList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HomeServerTest {
    private val listed = Checked.Listed(SavedList(listOf(RhModel("m", "text", "m", false))))
    private fun find(raw: String, vararg at: Pair<String, Checked>): Pair<HomeServer.Found, List<String>> {
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        return runBlocking { HomeServer.find(raw, "") { asked += it.url; at.toMap()[it.url] ?: Checked.NoAnswer } } to asked
    }

    @Test fun lemonadeComesBeforeTheOthersWhenBothAnswer() {
        val (f, _) = find("192.168.1.20", "http://192.168.1.20:11434" to listed, "http://192.168.1.20:13305" to listed)
        assertEquals("http://192.168.1.20:13305", f.url); assertEquals(listOf("http://192.168.1.20:11434"), f.others)
    }
    @Test fun onlyTheTypedComputerIsAsked() {
        val (f, asked) = find("studio.local"); assertEquals(Checked.NoAnswer, f.found)
        assertTrue(asked.all { it.substringAfter("://").startsWith("studio.local") }); assertEquals(HomeServer.PORTS.size + 2, asked.size)
    }
    @Test fun aTypedPortIsTheOnlyOneAndHttpGoesFirst() {
        assertEquals(listOf("http://192.168.1.20:9000", "https://192.168.1.20:9000"), HomeServer.candidates("192.168.1.20:9000"))
        assertEquals(listOf("http://192.168.1.20:9000"), HomeServer.candidates("http://192.168.1.20:9000/v1"))
    }
    @Test fun anAddressOfTheNewKindKeepsItsBrackets() { assertFalse(HomeServer.hasPort("[fd00::1]")); assertTrue(HomeServer.hasPort("[fd00::1]:8080")); assertTrue("http://[fd00::1]:13305" in HomeServer.candidates("[fd00::1]")) }
    @Test fun aRouterPageOnAUsualPortIsNoServer() {
        assertEquals(Checked.NotAServer, find("192.168.1.1", "http://192.168.1.1:8080" to Checked.NoList).first.found)
        assertEquals("a typed port is meant", Checked.NoList, find("192.168.1.1:8080", "http://192.168.1.1:8080" to Checked.NoList).first.found)
    }
    @Test fun aServerThatWantsAKeyIsFoundToo() {
        val f = find("192.168.1.20", "http://192.168.1.20:13305" to Checked.NeedsKey, "http://192.168.1.20:8080" to Checked.NotAServer).first
        assertEquals(Checked.NeedsKey, f.found); assertEquals("http://192.168.1.20:13305", f.url)
    }
    @Test fun nothingAndLocalhostAreTold() {
        assertEquals(Checked.BadAddress, find(" ").first.found)
        listOf("localhost", "127.0.0.1:11434", "http://0.0.0.0:8080").forEach { assertTrue(it, HomeServer.isPhone(it)) }; assertFalse(HomeServer.isPhone("192.168.1.20"))
    }

    @Test fun aComputerThatIsOnButKeepsThePhoneOutIsNotSilent() {
        val shut = HomeServer.PORTS.map { "http://192.168.1.20:$it" to Checked.Shut }.toTypedArray<Pair<String, Checked>>()
        assertEquals(Checked.Shut, find("192.168.1.20", *shut).first.found)
        assertEquals("a router page on port 80 says nothing about the program", Checked.Shut, find("192.168.1.20", *shut, "http://192.168.1.20" to Checked.NotAServer).first.found)
        assertEquals("a typed port names the program", Checked.NotAServer, find("192.168.1.20:9000", "http://192.168.1.20:9000" to Checked.NotAServer, "https://192.168.1.20:9000" to Checked.Shut).first.found)
    }
    @Test fun onlyTheChosenServerSeesTheKey() = runBlocking {
        val seen = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val f = HomeServer.find("192.168.1.20", "secret") { seen += it.url to it.key; when { !it.url.endsWith(":13305") -> Checked.NotAServer; it.key == "secret" -> listed; else -> Checked.NeedsKey } }
        assertEquals(listed, f.found); assertEquals(listOf("http://192.168.1.20:13305"), seen.filter { it.second.isNotEmpty() }.map { it.first })
    }
    @Test fun portsThatStaySilentDoNotHoldUpAnAnswer() {
        val t = System.nanoTime()
        val f = runBlocking { HomeServer.find("192.168.1.20", "") { if (it.url.endsWith(":11434")) listed else { kotlinx.coroutines.delay(60_000); Checked.NoAnswer } } }
        assertEquals(listed, f.found); assertTrue((System.nanoTime() - t) / 1_000_000 < 5_000)
    }
    @Test fun theProgramHasAName() = runBlocking {
        assertEquals(HomeProgram.Ollama, HomeServer.find("192.168.1.20:11434", "") { Checked.Listed(listed.list.copy(program = HomeProgram.Ollama)) }.program)
        assertEquals(HomeProgram.Lemonade, HomeServer.find("http://192.168.1.20:13305", "", { HomeProgram.Lemonade }) { Checked.Empty }.program)
    }
}
