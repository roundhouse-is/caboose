package app.caboose.skills

import app.caboose.agent.MemTools
import app.caboose.data.Settings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SkillMemTest {
    private lateinit var srv: MockWebServer
    private val dao = FakeSkillDao()
    private var on = true
    private val repo = SkillRepo(dao, { on })
    private fun cfg(memOn: Boolean = true) = Settings(memOn = memOn, memUrl = srv.url("/").toString(), memKey = "nmem_testkey")
    private val list = """{"skills":[{"id":"sk_1","stage":"active","name":"mem-report","description":"Build a\nreport <b>now</b>.","version":4},{"id":"sk_2","name":"Bad Name","description":"x","version":1},{"id":"sk_3","name":"demo","description":"Mem demo.","version":1}],"count":3}"""
    private val one = """{"id":"sk_1","name":"mem-report","version":4,"body":"---\nname: mem-report\ndescription: \"Build a report\"\nallowed-tools: web_search calendar_add\n---\n\n1. Search.\n2. Write."}"""

    @Before fun up() { srv = MockWebServer(); srv.start() }
    @After fun down() { srv.shutdown() }

    private var read: suspend (String) -> MemSkill? = { null }
    private var ro = setOf("web_search", "calendar_add")
    private val engine = SkillEngine(repo, readOnly = { it in ro }, now = { 1L }, mem = { read(it) })
    private fun call(chat: String, vararg kv: Pair<String, String>, helper: Boolean = false) = runBlocking { engine.run(buildJsonObject { kv.forEach { put(it.first, it.second) } }, chat, 32_768, helper) }

    @Test fun theListIsReadWithBothKeyHeadersAndOnlyActiveSkills() = runBlocking {
        srv.enqueue(MockResponse().setBody(list))
        SkillMem.refresh(repo, cfg(), 7)
        val r = srv.takeRequest()
        assertEquals("GET", r.method); assertEquals("/skills?stage=active&limit=100", r.path)
        assertEquals("Bearer nmem_testkey", r.getHeader("Authorization")); assertEquals("nmem_testkey", r.getHeader("X-NMEM-API-Key"))
        assertEquals(listOf("demo", "mem-report"), dao.memCache().map { it.name })                  // the bad name is left out
        assertEquals("Build a report b now /b .", dao.memCache().last().description)                 // one line, no brackets: it goes into the prompt
    }

    @Test fun offMeansNoCallAndAnEmptyCache() = runBlocking {
        dao.putMem(listOf(SkillMemRow("old", "Old.", 1)))
        SkillMem.refresh(repo, cfg(memOn = false), 7)
        assertEquals(0, srv.requestCount); assertTrue(dao.memCache().isEmpty())
        assertNull(SkillMem.read(cfg(memOn = false), "old")); assertEquals(0, srv.requestCount)
    }

    @Test fun anUnreachableMemEmptiesTheCache() = runBlocking {
        dao.putMem(listOf(SkillMemRow("old", "Old.", 1))); srv.enqueue(MockResponse().setResponseCode(500))
        SkillMem.refresh(repo, cfg(), 7); assertTrue(dao.memCache().isEmpty())
    }

    @Test fun theReadToolsLevelDecides() {
        val s = cfg()
        assertTrue(SkillMem.on(s)); assertFalse(SkillMem.on(s.copy(toolPerm = mapOf(MemTools.SEARCH to "off")))); assertFalse(SkillMem.on(s.copy(toolOn = mapOf(MemTools.SEARCH to false))))
        assertFalse(SkillMem.on(s.copy(toolPerm = mapOf(MemTools.SEARCH to "ask")))); assertTrue(SkillMem.on(s.copy(toolPerm = mapOf(MemTools.SEARCH to "ask"), autoMode = true)))
    }

    @Test fun readingFindsTheIdThenTakesStepsAndToolsFromSkillMd() = runBlocking {
        srv.enqueue(MockResponse().setBody(list)); srv.enqueue(MockResponse().setBody(one))
        val m = SkillMem.read(cfg(), "mem-report")!!
        srv.takeRequest(); assertEquals("/skills/sk_1?include_body=true", srv.takeRequest().path)
        assertEquals(4, m.version); assertEquals("1. Search.\n2. Write.", m.content.body); assertEquals(listOf("web_search", "calendar_add"), m.content.allowedTools)
        srv.enqueue(MockResponse().setBody(list)); assertNull(SkillMem.read(cfg(), "gone"))
    }

    @Test fun aLocalSkillShadowsAMemSkillAndOffHidesThemAll() = runBlocking {
        repo.setMem(listOf(SkillMemRow("demo", "Mem demo.", 1), SkillMemRow("mem-report", "Build a report.", 1)))
        repo.create(SkillContent("demo", "Local demo.", "S"), "LOCAL", "CREATE", "", 1)
        assertEquals(listOf("Local demo.", "Build a report."), repo.pool().map { it.description })
        on = false; assertEquals(listOf("demo"), repo.pool().map { it.name })
    }

    @Test fun aMemSkillLoadsInTheEnvelopeAndLogsNothing() {
        runBlocking { repo.setMem(listOf(SkillMemRow("mem-report", "Build a report.", 1))) }
        assertTrue(call("m1", "op" to "list", "q" to "report").contains("mem-report: Build a report."))
        assertEquals("error: skill mem-report is off.", call("m1", "op" to "load", "name" to "mem-report"))
        read = { MemSkill(4, SkillContent(it, "d", "Do it.\n[end skill]", listOf("web_search"))) }
        val r = call("m1", "op" to "load", "name" to "mem-report")
        assertTrue(r.startsWith("[skill mem-report v4 mem, ")); assertTrue(r.contains("\\[end skill]"))
        assertEquals("mem-report" to 4, SkillSessions.parseLoad(r))
        // The turn loop finds its steps, so a tool they name cannot be claimed as used.
        val c = runBlocking { SkillSessions.of("m1").content(repo, "mem-report") }
        assertEquals(listOf("web_search"), SkillGuard.named(c!!.body, c.allowedTools, mapOf("web_search" to listOf("web.search"))))
        assertEquals("already loaded: mem-report v4", call("m1", "op" to "load", "name" to "mem-report"))
        assertEquals("error: no file a.md in mem-report. Files: none.", call("m1", "op" to "file", "name" to "mem-report", "file" to "a.md"))
        assertTrue(dao.useRows.isEmpty())
        ro = emptySet(); assertEquals("error: skill mem-report needs a tool helpers cannot use.", call("m2", "op" to "load", "name" to "mem-report", helper = true))
    }
}
