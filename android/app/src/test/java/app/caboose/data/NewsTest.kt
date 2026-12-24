package app.caboose.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.BuildConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class NewsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/whats-new.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.contentOrNull
    private fun JsonObject.list(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }

    @Test fun theReaderFollowsTheSharedCases() {
        for (c in doc.getValue("reads").jsonArray.map(JsonElement::jsonObject)) {
            val want = c.getValue("shown").jsonArray.map { it.jsonObject }.map { News.Release(it.s("version")!!, it.s("date")!!, it.list("new"), it.list("fixed")) }
            assertEquals(c.s("id"), want, News.shown(News.read(doc.s("text")!!), c.s("app")!!, c.s("phone")!!))
        }
    }

    @Test fun theLineAndTheRuleFollowTheSharedCases() {
        for (part in listOf(doc, doc.getValue("silent").jsonObject)) for (c in part.getValue("lines").jsonArray.map(JsonElement::jsonObject)) {
            val shown = News.shown(News.read(part.s("text")!!), c.s("app")!!, c.s("phone")!!)
            assertEquals("${c.s("id")}: line", c.getValue("line").jsonPrimitive.boolean, News.line(shown, c.s("had")!!))
            assertEquals("${c.s("id")}: rule", c.s("above")?.let { News.Had(it, c.s("words")!!) }, News.had(shown, c.s("had")!!))
        }
    }

    @Test fun aHeadingThatIsNoVersionEndsTheOneBeforeIt() {
        val c = doc.getValue("headings").jsonObject
        val want = c.getValue("shown").jsonArray.map { it.jsonObject }.map { News.Release(it.s("version")!!, it.s("date")!!, it.list("new"), it.list("fixed")) }
        assertEquals(want, News.read(c.s("text")!!))
    }

    /** One phone after another start, with what it keeps in between. */
    @Test fun whatThePhoneKeepsFollowsTheSharedCases() {
        for (c in doc.getValue("starts").jsonArray.map(JsonElement::jsonObject)) {
            val starts = c.getValue("starts").jsonArray.map(JsonElement::jsonObject)
            val sp = FakePrefs(if ("fresh" in starts.first()) emptyMap() else updated)
            lateinit var p: Prefs
            for (s in starts) {
                val app = s.s("app")!!
                p = Prefs(sp, version = app).started()
                val does = s["does"]?.jsonPrimitive?.content ?: continue
                if (does == "sets_up") { p.update { it.copy(onboarded = true) }; continue }
                p.update { it.copy(newsSeen = News.seen(it.newsSeen, app)) }
                if (does == "opens") p.keep(p.ran.copy(before = ""))
            }
            val shown = News.shown(News.read(doc.s("text")!!), starts.last().s("app")!!, "Android")
            assertEquals("${c.s("id")}: line", c.getValue("line").jsonPrimitive.boolean, News.line(shown, p.value.newsSeen))
            assertEquals("${c.s("id")}: rule", c.s("above")?.let { News.Had(it, c.s("words")!!) }, News.had(shown, p.ran.before))
        }
    }

    @Test fun theAppKeepsTheVersionThatRuns() = assertEquals(BuildConfig.VERSION_NAME, Prefs.get(ApplicationProvider.getApplicationContext()).ran.last)

    @Test fun aFileThatCannotBeReadGivesNoLineAndNoRow() {
        val none = News.from { throw java.io.FileNotFoundException("WHATS-NEW.md") }
        assertEquals(emptyList<News.Release>(), none)
        assertEquals(false, News.line(none, ""))
        assertEquals("", News.row(none))
        assertEquals("the row is there with the file", BuildConfig.VERSION_NAME, News.row(News.from { text }))
    }

    @Test fun aRestoreLeavesWhatWasSeenAndWhatRan() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>(); val prefs = Prefs.get(ctx); val file = File(ctx.cacheDir, "news-test.cbk"); val seen = prefs.value.newsSeen; val ran = prefs.ran
        fun keeps(seen: String, ran: News.Ran) { prefs.update { it.copy(newsSeen = seen) }; prefs.keep(ran) }
        try {
            keeps("1.0.0", News.Ran("1.2.0", "1.1.0"))
            Backup.build(ctx, "a good passphrase", file)
            keeps("2.0.0", News.Ran("2.2.0", "2.1.0"))
            Backup.restore(ctx, file, "a good passphrase")
            assertEquals("2.0.0" to News.Ran("2.2.0", "2.1.0"), prefs.value.newsSeen to prefs.ran)
        } finally { file.delete(); keeps(seen, ran) }
    }

    // The file itself, as it is in the app.

    private val text = ApplicationProvider.getApplicationContext<Context>().assets.open("WHATS-NEW.md").use { it.reader().readText() }

    /** Goes red in the release pull request until the entry of its version is written, see docs/contribution/releases.md. */
    @Test fun theVersionOfTheAppHasAnEntry() = assertNotNull("WHATS-NEW.md has no entry for ${BuildConfig.VERSION_NAME}", News.read(text).firstOrNull { it.version == BuildConfig.VERSION_NAME })

    @Test fun everyEntryIsShortOnEachPhone() {
        val all = News.read(text)
        for (phone in listOf("Android", "iPhone")) for (r in News.shown(all, all.first().version, phone)) {
            val lines = r.new + r.fixed
            assertTrue("${r.version} has ${lines.size} lines on $phone", lines.size <= 6)
            val length = lines.joinToString("\n").length
            assertTrue("${r.version} has $length characters on $phone", length <= 500)
        }
    }

    /** What the reader does not understand, such as a heading with a mistake in it, would be missing in the app without a word. */
    @Test fun nothingInTheFileIsLeftOut() {
        val all = News.read(text)
        val again = "# ${News.TITLE}\n" + all.joinToString("") { r ->
            "\n## ${r.version} (${r.date})\n" + if (r.new.isEmpty() && r.fixed.isEmpty()) "\n${News.SMALL}\n"
            else listOf("New" to r.new, "Fixed" to r.fixed).filter { it.second.isNotEmpty() }.joinToString("") { (t, l) -> "\n### $t\n\n" + l.joinToString("") { "- $it\n" } }
        }
        assertEquals(again, text)
        assertEquals("newest first", all.sortedWith { a, b -> News.order(b.version, a.version) }, all)
    }

    // What the phone keeps, from the stored settings on.

    private val updated = mapOf("onboarded" to true, "servers" to """[{"id":"main","url":"http://127.0.0.1:1","name":"Kite"}]""")

    @Test fun aFirstInstallHasNoNews() {
        val sp = FakePrefs()
        assertEquals("2.0.0", Prefs(sp, version = "2.0.0").value.newsSeen)
        // Opened once and set up only after an update: still nothing that this person had before.
        val p = Prefs(sp, version = "2.1.0")
        assertEquals("2.1.0", p.value.newsSeen)
        p.update { it.copy(onboarded = true) }
        assertEquals("2.1.0", Prefs(sp, version = "2.1.0").value.newsSeen)
        assertEquals("the next update is news", "2.1.0", Prefs(sp, version = "2.2.0").value.newsSeen)
    }

    @Test fun anAppThatHasDataAndKeptNothingWasUpdated() {
        val sp = FakePrefs(updated)
        val p = Prefs(sp, version = "2.0.0")
        assertEquals("", p.value.newsSeen)
        p.update { it.copy(theme = "dark") }
        assertEquals("another change does not end the line", "", Prefs(sp, version = "2.0.0").value.newsSeen)
        assertEquals("signed out", "", Prefs(FakePrefs(updated + ("onboarded" to false) - "servers" + ("url" to "http://127.0.0.1:1")), version = "2.0.0").value.newsSeen)
    }

    @Test fun whatWasSeenIsKept() {
        val sp = FakePrefs(updated)
        Prefs(sp, version = "2.0.0").update { it.copy(newsSeen = "2.0.0") }
        assertEquals("2.0.0", Prefs(sp, version = "2.0.1").value.newsSeen)
    }
}
