package app.caboose.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.computer.ComputerAsServer
import app.caboose.data.AppDb
import app.caboose.data.McpServer
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Undo of an `app_change` puts back its old value only while the one that it wrote still stands. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SelfHelpUndoTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx); private val saved = prefs.value
    @Before fun up() { app.caboose.TestKeyStore.install() }
    /** The other tests read the same database. */
    @After fun down() { prefs.update { saved }; runBlocking { AppDb.get(ctx).dao().let { d -> d.serversOnce().forEach { d.deleteServer(it.id) } } } }

    /** "What is wrong with my models?" names a computer as the person does, not by its row. */
    @Test fun aComputerIsCalledByItsName() = runBlocking {
        for ((name, called) in listOf("Studio" to "Studio", "" to "your computer")) {
            prefs.update { ComputerAsServer.chosen(it, "c-1", name) }
            val told = SelfHelpApp.report(ctx, "models")!!
            assertTrue(told, "Chat: $called. " in told); assertFalse(told, "answers" in told)
        }
    }

    private suspend fun change(action: String, target: String, value: String = ""): SelfHelpUndo {
        val env = ToolEnv(ctx, AppDb.get(ctx), prefs, {}, userText = value)
        val said = SelfHelpApp.change(ctx, buildJsonObject { put("action", action); put("target", target); put("value", value) }, env)
        // As it is kept with the step.
        return SelfHelp.readUndo(env.undo) ?: throw AssertionError(said)
    }
    private val model get() = prefs.value.pick(ModelJob.Chat).model

    @Test fun anOlderModelChangeWaitsForTheLaterOne() = runBlocking {
        prefs.update { it.choose(ModelJob.Chat, "piano") }
        val one = change("set_model", ModelJob.Chat.key, "violin"); val two = change("set_model", ModelJob.Chat.key, "cello")
        assertNull(SelfHelpApp.undo(ctx, one)); assertEquals("cello", model)
        assertNotNull(SelfHelpApp.undo(ctx, two)); assertNotNull(SelfHelpApp.undo(ctx, one)); assertEquals("piano", model)
        val three = change("set_model", ModelJob.Chat.key, "viola"); prefs.update { it.choose(ModelJob.Chat, "flute") }
        assertNull(SelfHelpApp.undo(ctx, three)); assertEquals("flute", model)
        // A receipt of an older version does not say what it wrote.
        assertNotNull(SelfHelpApp.undo(ctx, three.copy(now = null))); assertEquals("piano", model)
    }

    @Test fun whatThePersonSetSinceStays() = runBlocking {
        prefs.update { it.copy(searchBy = SearchKind.Kagi.id) }
        val search = change("use_builtin_search", ""); prefs.update { it.copy(searchBy = SearchKind.Brave.id) }
        assertNull(SelfHelpApp.undo(ctx, search)); assertEquals(SearchKind.Brave, prefs.value.searchKind)
        prefs.update { it.copy(searchBy = "") }; assertNotNull(SelfHelpApp.undo(ctx, search)); assertEquals(SearchKind.Kagi, prefs.value.searchKind)

        prefs.update { ToolLevels.set(it, "weather", "off") }
        val tool = change("allow_again", "weather"); prefs.update { ToolLevels.set(it, "weather", "auto") }
        assertNull(SelfHelpApp.undo(ctx, tool)); assertEquals("auto", ToolLevels.level(prefs.value, "weather"))
        prefs.update { ToolLevels.set(it, "weather", "ask") }; assertNotNull(SelfHelpApp.undo(ctx, tool)); assertEquals("off", ToolLevels.level(prefs.value, "weather"))
    }

    @Test fun aServiceKeepsWhatThePersonSetSince() = runBlocking {
        val dao = AppDb.get(ctx).dao(); val id = dao.insert(McpServer(name = "Music school", url = "https://music.example.test/mcp", enabled = false, permission = "off"))
        suspend fun now() = dao.serversOnce().single { it.id == id }
        val on = change("switch_service", "$id:on"); dao.update(now().copy(permission = "auto"))
        assertNull(SelfHelpApp.undo(ctx, on)); assertTrue(now().enabled && now().permission == "auto")
        dao.update(now().copy(permission = "ask")); assertNotNull(SelfHelpApp.undo(ctx, on)); assertFalse(now().enabled)
    }
}
