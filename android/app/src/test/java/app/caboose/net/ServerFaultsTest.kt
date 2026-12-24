package app.caboose.net

import app.caboose.MockWebServer
import app.caboose.agent.SearchFaultKind
import app.caboose.agent.SearchKind
import app.caboose.agent.SearchProvider
import app.caboose.calendar.CalDav
import app.caboose.calendar.CalDavFault
import app.caboose.calendar.RemoteCalendar
import app.caboose.data.BackupCodec
import app.caboose.data.BackupFault
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.mem.MemClient
import app.caboose.mem.MemException
import app.caboose.mem.MemHub
import app.caboose.mem.MemStatus
import app.caboose.ui.ConnectionsLogic
import app.caboose.ui.ServerLogic
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.Instant

/** What each answer of a server means, from the table that the iPhone app reads too. */
class ServerFaultsTest {
    private val table = Json.parseToJsonElement(File("src/test/resources/server-faults.json").readText()).jsonObject
    private fun rows(of: String) = table[of]!!.jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.b(k: String) = this[k]!!.jsonPrimitive.boolean
    private val JsonObject.code get() = this["code"]!!.jsonPrimitive.int

    /** The fault of [ask] at a server that gives this answer to everything. */
    private fun fault(code: Int, body: String = "", ask: suspend (String) -> Any?): Throwable? = MockWebServer().use { s ->
        repeat(4) { s.enqueue(MockResponse().setResponseCode(code).setBody(body)) }
        runBlocking { runCatching { ask(s.url("/").toString().trimEnd('/')) }.exceptionOrNull() }
    }

    @Test fun aCalendar() = rows("calendar").forEach { r ->
        val at = Instant.parse("2026-12-24T00:00:00Z")
        val e = fault(r.code) { CalDav().events(RemoteCalendar("work", "Work", "$it/home/work/"), at, at.plusSeconds(60), "alex", "pw") } as CalDavFault
        assertEquals("$r", r.s("line") to r.b("auth"), e.message to e.refused)
    }

    @Test fun aPlaceWhereACalendarCouldBe() = rows("discovery").forEach { r ->
        val e = fault(r.code, "<html></html>") { CalDav().discover(it, "alex", "pw", guessed = r.b("guessed")) } as CalDavFault
        assertEquals(r.s("name"), r.b("auth") to r.b("none"), e.refused to e.none)
    }

    @Test fun aCalendarLink() = rows("link").forEach { r ->
        val e = fault(r.code) { CalDav().fetchIcs("$it/share/family.ics") } as CalDavFault
        assertEquals("$r", r.s("line") to r.b("gone"), e.message to e.refused)
    }

    @Test fun aModelServer() = rows("model").forEach { r ->
        val e = fault(r.code, r.s("answer")) { Rh(ModelServer("x", it, key = "k")).speech("hi", "m", "v") } as RhException
        assertEquals(r.s("line"), e.message); assertEquals("$r", r.b("auth"), e.code == 401)
        MockWebServer().use { s ->
            repeat(3) { s.enqueue(MockResponse().setResponseCode(r.code).setBody(r.s("answer"))) }
            assertEquals("$r", if (r.b("auth")) Rh.Probe.Refused else Rh.Probe.Failed, runBlocking { Rh(ModelServer("x", s.url("/").toString(), key = "k")).probe("m") })
        }
    }

    @Test fun aLookAtAModelServer() = rows("look").forEach { r ->
        val got = MockWebServer().use { s -> s.enqueue(MockResponse().setResponseCode(r.code).setBody(r.s("answer"))); runBlocking { Rh(ModelServer("x", s.url("/").toString(), key = r.s("key"))).look() } }
        assertEquals("$r", when (r.s("found")) { "refused" -> Checked.Refused; "not_allowed" -> Checked.NotAllowed(r.s("said"), "names_key" in r); "needs_key" -> Checked.NeedsKey; "shut" -> Checked.Shut; else -> error("unknown") }, got)
        if (got is Checked.NotAllowed) ServerLogic.card(got).let { assertEquals(if (got.key) "The server refused this key" else "The server does not allow this", it.title); assertTrue(it.body.isNotBlank() && r.s("said").trim() in it.body) }
    }

    @Test fun aSearchService() = rows("search").forEach { r ->
        val e = SearchProvider.statusFault(SearchKind.entries.first { it.id == r.s("kind") }, r.code, null, "", r.b("key"))!!
        assertEquals("$r", r.s("why") to r.b("auth"), e.why to e.refused); assertEquals("$r", r.b("auth"), e.kind == SearchFaultKind.KeyRefused)
    }

    @Test fun aRefusalThatNamesTheKey() = rows("key_reasons").forEach { r ->
        assertEquals("$r", r.b("key"), KeyReason.named(r.s("answer")))
        val e = SearchProvider.statusFault(SearchKind.Brave, 403, null, r.s("answer"), true)!!
        assertEquals("$r", r.b("key"), e.refused && e.kind == SearchFaultKind.KeyRefused)
        val said = Reason.of(r.s("answer")).trimEnd('.')
        if (!Reason.machine(said)) assertTrue("${e.why} has the words of $r", e.why.endsWith(". It said: $said"))
        assertEquals("$r", SearchFaultKind.TurnedAway, SearchProvider.statusFault(SearchKind.Tavily, 403, null, r.s("answer"), false)!!.kind)
    }

    @Test fun anAddressThatMoved() = rows("moved").forEach { r ->
        val rq = okhttp3.Request.Builder().url(r.s("asked")).build()
        val a = okhttp3.Response.Builder().request(rq).protocol(okhttp3.Protocol.HTTP_1_1).message("").code(301).apply { r.s("to").takeIf { it.isNotEmpty() }?.let { header("Location", it) } }.build()
        assertEquals("$r", r.s("enter"), a.elsewhere(r.s("base")).orEmpty())
    }

    /** Red while a way that was not followed at the same address was only "Server error 307". */
    @Test fun aWayThatStoppedNamesTheAddress() = rows("stopped").forEach { r ->
        val rq = okhttp3.Request.Builder().url(r.s("asked")).build()
        val a = okhttp3.Response.Builder().request(rq).protocol(okhttp3.Protocol.HTTP_1_1).message("").code(307).apply { r.s("to").takeIf { it.isNotEmpty() }?.let { header("Location", it) } }.build()
        assertEquals("$r", r.s("says"), a.sentOn(r.s("base")).orEmpty())
    }

    @Test fun mem() = rows("mem").forEach { r ->
        val e = fault(r.code) { MemClient(it, "nmem_testkey").search("x") } as MemException
        assertEquals("$r", r.s("line") to r.b("auth"), e.message to (e.kind == MemException.Kind.KeyRefused))
        MockWebServer().use { s ->
            repeat(2) { s.enqueue(MockResponse().setResponseCode(r.code)) }
            val st = runBlocking { MemHub.check(Settings(memOn = true, memUrl = s.url("/").toString(), memKey = "k")) }
            assertEquals("$r", if (r.b("auth")) MemStatus.KeyRefused else MemStatus.Unreachable, st)
            assertTrue("$r", ConnectionsLogic.memLine(st).second.startsWith(r.s("line")))
        }
    }

    @Test fun aBackupThatWasCutShortIsNotBlamedOnThePassphraseAlone() {
        assertEquals("That passphrase does not open this backup, or the file is damaged.", BackupCodec.WRONG_PASS)
        val dir = File.createTempFile("cut", "").let { it.delete(); it.mkdirs(); it }
        try {
            val f = File(dir, "cut.cbk").apply { writeBytes("CBK1".toByteArray() + ByteArray(100) { it.toByte() }) }
            assertEquals(BackupCodec.WRONG_PASS, (runCatching { BackupCodec.open(f, "a good passphrase", File(dir, "media")) }.exceptionOrNull() as BackupFault).message)
        } finally { dir.deleteRecursively() }
    }
}
