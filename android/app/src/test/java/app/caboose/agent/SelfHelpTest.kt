package app.caboose.agent

import app.caboose.connections.ConnState
import app.caboose.connections.ConnRules
import app.caboose.data.ModelServer
import app.caboose.connections.SearchStatusKind
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SelfHelpTest {
    private val vectors = Json { ignoreUnknownKeys = true }.decodeFromString(
        SelfHelpVectors.serializer(),
        javaClass.getResource("/self-help.json")!!.readText(),
    )

    @Test fun everyPartReportAndCardMatchTheSharedCases() {
        assertTrue(vectors.cases.map { it.state.part }.toSet().containsAll(SelfHelp.PARTS))
        vectors.cases.forEach { c ->
            assertEquals(c.name + " lines", c.lines.joinToString("\n"), SelfHelp.lines(c.state).joinToString("\n"))
            assertEquals(c.name + " card", c.card, SelfHelp.card(c.state))
            assertTrue(c.name + " buttons", SelfHelp.card(c.state).buttons.size <= 2)
            val stored = SelfHelp.readState(SelfHelp.encodeState(c.state))
            assertEquals(c.state, stored)
            assertTrue(c.name + " no secret", SelfHelp.lines(c.state).none { it.contains("sk-") || it.contains("rh_") })
        }
    }

    @Test fun aFaultWithAFixAndAllWellHaveTheirButtons() {
        val fault = vectors.cases.single { it.name == "search_fault_with_fix" }.state
        assertEquals(listOf("Use the built-in search", "Open Web search"), SelfHelp.card(fault).buttons)
        val well = vectors.cases.single { it.name == "search_all_well" }.state
        assertEquals("green", SelfHelp.card(well).tone)
        assertEquals(listOf("Open Web search"), SelfHelp.card(well).buttons)
        val setup = vectors.cases.single { it.name == "search_setup" }.state
        assertEquals(listOf("Set up Kagi"), SelfHelp.card(setup).buttons)
    }

    @Test fun forbiddenChangesAreRefusedInEveryMode() {
        assertTrue(vectors.forbidden.isNotEmpty())
        vectors.forbidden.forEach { f ->
            val g = SelfHelp.gate(f.action, f.target, f.value, billedSearch = true, candidates = f.candidates, personText = "please do it")
            assertNotNull("${f.action} must be refused", g.refused)
        }
        listOf("set_key", "paste_key", "sign_in", "sign_out", "remove_server", "remove_service", "remove_run", "set_auto_mode", "set_always", "allow_permission", "set_instructions").forEach {
            assertNotNull(it, SelfHelp.gate(it).refused)
        }
    }

    @Test fun aTapOnTheCardAsksOnlyOutsideAutoMode() {
        val load = FixOpt("download_ear", label = "Download 32 MB", asks = true, confirms = true)
        assertTrue(load.confirms(auto = false)); assertFalse(load.confirms(auto = true))
        assertFalse(FixOpt("check_server", label = "Check again").confirms(auto = false))
    }

    @Test fun billingCheckAndDownloadAsk() {
        val check = SelfHelp.gate("check_search", billedSearch = true)
        assertNull(check.refused); assertTrue(check.asks)
        val free = SelfHelp.gate("check_search", billedSearch = false)
        assertFalse(free.asks)
        val download = SelfHelp.gate("download_ear")
        assertTrue(download.asks)
        val read = SelfHelp.gate("check_server")
        assertFalse(read.asks)
        val fix = SelfHelp.gate("use_builtin_search")
        assertTrue(fix.asks)
    }

    @Test fun modelIsPickedOnlyWhenOneFitsOrThePersonNamedIt() {
        assertTrue(SelfHelp.modelAllowed("studio-draw", listOf("studio-draw"), ""))
        assertFalse(SelfHelp.modelAllowed("studio-draw", listOf("studio-draw", "studio-chat"), ""))
        assertTrue(SelfHelp.modelAllowed("studio-draw", listOf("a", "b"), "Use studio-draw for pictures"))
        assertFalse(SelfHelp.modelAllowed("made-up", listOf("a", "b"), "whatever is best"))
        assertNotNull(SelfHelp.gate("set_model", "images:x", value = "x", candidates = listOf("a", "b"), personText = "").refused)
    }

    @Test fun anOffToolOnlyGoesBackToAsk() {
        assertEquals("ask", SelfHelp.allowAgainTarget("off"))
        assertNull(SelfHelp.allowAgainTarget("ask"))
        assertNull(SelfHelp.allowAgainTarget("auto"))
    }

    @Test fun faultsAreRecordedCountedAndCleared() {
        val f = File.createTempFile("selfhelp", ".json"); f.delete()
        val book = FaultBook(f)
        val a = book.record("search", "kagi", "no_credit", now = 1000)
        assertEquals(1, a.count); assertEquals("no_credit", a.code); assertEquals(1000, a.at)
        val b = book.record("search", "kagi", "no_credit", now = 2000)
        assertEquals(2, b.count); assertEquals(2000, b.at)
        assertEquals(1, book.all("search").size)
        val again = FaultBook(f)
        assertEquals(b, again.get("search", "kagi"))
        again.clear("search", "kagi")
        assertNull(FaultBook(f).get("search", "kagi"))
        f.delete()
    }

    @Test fun toolDescriptionsAreFixedTextWithoutState() {
        val defs = Builtins.all.filter { it.name == SelfHelp.STATUS_NAME || it.name == SelfHelp.CHANGE_NAME }
        assertEquals(2, defs.size)
        assertEquals(SelfHelp.STATUS_DESCRIPTION, defs.first { it.name == SelfHelp.STATUS_NAME }.description)
        assertEquals(SelfHelp.CHANGE_DESCRIPTION, defs.first { it.name == SelfHelp.CHANGE_NAME }.description)
        listOf(SelfHelp.STATUS_DESCRIPTION, SelfHelp.CHANGE_DESCRIPTION).forEach { d ->
            assertTrue(d.isNotBlank())
            assertFalse(d.contains("Kagi"))
            assertFalse(d.contains("studio-chat"))
            assertFalse(d.contains("app_setup"))
        }
        assertEquals(SelfHelp.statusSchema, defs.first { it.name == SelfHelp.STATUS_NAME }.schema)
        assertEquals(SelfHelp.changeSchema, defs.first { it.name == SelfHelp.CHANGE_NAME }.schema)
    }

    @Test fun undoReceiptsMatchTheSharedCases() {
        assertTrue(vectors.undo.isNotEmpty())
        vectors.undo.forEach { u ->
            assertEquals(u.name + " canUndo", u.canUndo, SelfHelp.canUndo(u.action, u.result))
            assertEquals(u.name + " receipt", u.receipt, SelfHelp.receipt(u.result))
        }
        val round = SelfHelp.readUndo(SelfHelp.encodeUndo(SelfHelpUndo("use_builtin_search", old = "kagi")))
        assertEquals(SelfHelpUndo("use_builtin_search", "", "kagi"), round)
    }

    @Test fun tailLineMatchesTheSharedCases() {
        assertTrue(vectors.tail.isNotEmpty())
        val byName = vectors.cases.associateBy { it.name }
        vectors.tail.forEach { c ->
            val before = mapOf(byName.getValue(c.before).state.part to byName.getValue(c.before).state)
            val after = mapOf(byName.getValue(c.after).state.part to byName.getValue(c.after).state)
            assertEquals(c.name, c.line, SelfHelp.changedTail(before, after))
        }
    }

    @Test fun builtInToolNamesArePlainWords() {
        Builtins.all.forEach { def ->
            val words = ToolNames.plain(def.label)
            assertTrue("${def.label} -> $words", words.isNotBlank())
            assertFalse("${def.label} -> $words", words == def.label && (words.contains('.') || words.contains('_')))
            assertFalse("${def.label} -> $words", words in setOf("app.change", "app_change", "app.status", "app_status"))
        }
    }

    @Test fun reportMatchesTheScreenState() {
        val row = ConnRules.searchRow(SearchKind.Kagi, hasKey = true, status = SearchStatusKind.Failed)
        assertEquals(ConnState.NotWorking, row.state)
        val c = vectors.cases.single { it.name == "search_fault_with_fix" }
        assertEquals(ConnState.NotWorking.tag.lowercase(), c.state.status.lowercase())
        assertEquals(row.name, c.state.subject)
        assertTrue(SelfHelp.lines(c.state).any { it == "State: not working." })
    }
}
