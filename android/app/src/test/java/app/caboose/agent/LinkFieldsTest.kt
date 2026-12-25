package app.caboose.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.net.parseModels
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** No tool takes an address from the model without a decision what it is worth. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LinkFieldsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    /** What the registry offers with everything set up. A tool that it only has with something on the phone is in [Builtins] already. */
    private fun offered(): List<ToolDef> = runBlocking {
        TestKeyStore.install(); val prefs = Prefs.get(app); val was = prefs.value; val now = System.currentTimeMillis()
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:9", key = "x")), jobs = mapOf(ModelJob.Chat to JobPick("", "m")), memOn = true, memUrl = "http://127.0.0.1:9") }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[{"id":"m","capabilities":["chat","tools"]}]}"""), url = "http://127.0.0.1:9", at = now), keep = false)
        val mail = MailHub.accounts(app).save(MailAccount(address = "tools@example.test", imapHost = "127.0.0.1", imapPort = 9, smtpHost = "127.0.0.1", smtpPort = 9, secret = "x"), "", now).also { a -> a.store.update { it.copy(send = true) } }.id
        val folder = FolderDesk.dao(app).insert(Folder(name = "Health", kind = Folder.HEALTH, state = Folder.KEPT, createdAt = now, checkedAt = now))
        try { (ToolRegistry(app, AppDb.get(app)).all("tools") + Builtins.all).distinctBy { it.name } }
        finally { FolderDesk.dao(app).drop(folder); MailHub.accounts(app).remove(mail); prefs.update { was }; Catalog.forget(ModelServer.FIRST) }
    }
    private val web = Regex("\\b(url|link|links|https?|site(?! name)|web page|service addresses|page's address|web address)\\b", RegexOption.IGNORE_CASE)

    private class Field(val path: String, val about: String)
    /** The fields of [o] that take words of the model. */
    private fun fields(o: JsonObject, path: String = ""): List<Field> = (o["properties"] as? JsonObject).orEmpty().flatMap { (k, v) ->
        val f = v.jsonObject; val at = if (path.isEmpty()) k else "$path.$k"; val items = f["items"] as? JsonObject
        val open = f["type"]?.jsonPrimitive?.contentOrNull == "string" && "enum" !in f || items?.get("type")?.jsonPrimitive?.contentOrNull == "string" || f["type"]?.jsonPrimitive?.contentOrNull == "object" && "properties" !in f
        (if (open) listOf(Field(at, f["description"]?.jsonPrimitive?.contentOrNull.orEmpty())) else emptyList()) + fields(f, at) + (items?.let { fields(it, at) }.orEmpty())
    }

    /** What nobody has decided, for a tool. */
    private fun undecided(name: String, schema: JsonObject): List<String> {
        val all = fields(schema); val known = LinkFields.all[name]
        if (all.isEmpty()) return emptyList()
        if (known == null && name !in LinkFields.none) return listOf("$name stands nowhere in LinkFields")
        return all.filter { (web.containsMatchIn(it.path.replace('_', ' ')) || web.containsMatchIn(it.about)) && it.path !in known.orEmpty() }.map { "$name.${it.path} takes an address: ${it.about}" } +
            known.orEmpty().keys.filter { k -> all.none { it.path == k || it.path == "events.$k" } }.map { k -> "$name.$k is not a field any more" }
    }

    @Test fun everyToolThatTakesAnAddressSaysWhatItIsWorth() {
        val tools = offered(); val names = tools.map { it.name }
        // Those that stand in no list of the app's own tools are there too.
        for (n in listOf("email_send", "folder", "doctors", MemTools.SEARCH, "web_fetch", "browser_open")) assertTrue("$n is offered", n in names)
        assertEquals("", tools.flatMap { undecided(it.name, it.schema) }.joinToString("\n"))
    }

    @Test fun aNewToolWithAnAddressIsFound() {
        assertEquals(listOf("page_pin stands nowhere in LinkFields"), undecided("page_pin", obj("where" to "Something")))
        assertEquals(1, undecided("weather", obj("more" to "A link to a map")).size)
        assertEquals(1, undecided("web_fetch", obj("url" to "Full https address", "back_url" to "Where to go after it")).size)
    }

    @Test fun wordsKeepOnlyTheAddressesThatASourceGave() = runBlocking {
        val known = FoundLinks.Known(listOf(FoundLinks.Found("https://teehaus-nord.example/alma", FoundLinks.From.PAGE)))
        val a = Json.parseToJsonElement("""{"to":"https://a.example/1","body":"See https://teehaus-nord.example/alma and [this](https://a.example/2).\nBye"}""").jsonObject
        val out = LinkFields.plain("email_send", a) { known }
        assertEquals("See https://teehaus-nord.example/alma and this.\nBye", out["body"]!!.jsonPrimitive.content)
        assertEquals("another field stays", a["to"], out["to"])
        val event = Json.parseToJsonElement("""{"events":[{"title":"Tea","notes":"https://a.example/3"},{"title":"Cake"}]}""").jsonObject
        assertEquals("a.example/3", LinkFields.plain("calendar_add", event) { known }["events"]!!.jsonArray[0].jsonObject["notes"]!!.jsonPrimitive.content)
        assertSame("nothing to change", event["events"]!!.jsonArray[1], LinkFields.plain("calendar_add", event) { known }["events"]!!.jsonArray[1])
        assertSame(a, LinkFields.plain("web_fetch", a) { known })
    }
}
