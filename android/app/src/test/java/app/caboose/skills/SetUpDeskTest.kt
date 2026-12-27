package app.caboose.skills

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.data.AppDb
import app.caboose.data.McpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Undo of set up from a link, on the stores of the app. Invented shop: Korbwerk. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SetUpDeskTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = AppDb.get(ctx).dao()
    private val repo = SkillRuntime.repo(ctx)
    private val url = "https://mcp.korbwerk.example/mcp"
    private val offer = SetupOffer("https://korbwerk.example/skill.md", "Korbwerk",
        SetupSkill("korbwerk-shopper", "How to shop.", "---\nname: korbwerk-shopper\ndescription: How to shop with Korbwerk.\n---\nAsk first.\n"),
        SetupService("Korbwerk", url, signIn = true))

    @Before fun keys() = TestKeyStore.install()
    @After fun clean() = runBlocking { dao.serversOnce().forEach { dao.deleteServer(it.id) }; repo.all().forEach { repo.delete(it.row.id) } }

    @Test fun undoTakesOutWhatTheCardAdded() = runBlocking {
        SetUpDesk.undo(ctx, offer.copy(made = SetUpDesk.setUp(ctx, offer)))
        assertEquals(emptyList<McpServer>(), dao.serversOnce()); assertNull(repo.byName("korbwerk-shopper"))
    }

    @Test fun aServiceAddedAgainByHandAndAnEditedSkillStay() = runBlocking {
        val card = offer.copy(made = SetUpDesk.setUp(ctx, offer))
        dao.deleteServer(card.made!!.service!!)
        val again = dao.insert(McpServer(name = "Korbwerk", url = url, token = "sealed"))
        val s = repo.byName("korbwerk-shopper")!!
        repo.saveVersion(s.row.id, s.content.copy(body = "Ask first, and never over 50 EUR.\n"), "EDIT", "", 1_800_000_000_000)
        SetUpDesk.undo(ctx, card)
        assertEquals(listOf(again), dao.serversOnce().map { it.id })
        assertNotNull(repo.byName("korbwerk-shopper"))
    }

    @Test fun whatWasThereBeforeTheTapStays() = runBlocking {
        dao.insert(McpServer(name = "Korbwerk", url = url))
        val card = offer.copy(made = SetUpDesk.setUp(ctx, offer))
        assertNull(card.made!!.service)
        SetUpDesk.undo(ctx, card)
        assertEquals(1, dao.serversOnce().size); assertNull(repo.byName("korbwerk-shopper"))
    }
}
