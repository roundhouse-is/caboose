package app.caboose.ui

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

/** Your people by hand, from the first person to Put away, and pictures of every screen of it. All people are invented. */
class PeopleUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx); private val today = LocalDate.now()
    private var at by mutableLongStateOf(0L); private var theme by mutableStateOf("light"); private var turn by mutableIntStateOf(0); private var tag = ""

    @Before fun clean(): Unit = runBlocking { Locale.setDefault(Locale.US); dao.clear() }
    @After fun tidy(): Unit = runBlocking { scale(1f); dao.clear() }

    private fun scale(v: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return; SystemClock.sleep(40) }
        error("font_scale $v did not come")
    }
    private fun shot(name: String) { if (tag.isNotEmpty()) for (t in listOf("light", "dark")) {
        page.runOnIdle { theme = t }; page.waitForIdle(); runCatching { inst.uiAutomation.waitForIdle(400, 5_000) }; page.waitForIdle()
        // The screen shows a new look some frames after the page is idle. A sheet is a window of its own and comes later than the page behind it,
        // which it darkens.
        var b = inst.uiAutomation.takeScreenshot(); val end = SystemClock.uptimeMillis() + 5_000
        fun light(y: Int, from: Float) = (android.graphics.Color.luminance(b.getPixel(b.width / 90, y)) > from) == (t == "light")
        val sheet = sheet(); fun looks() = light(b.height * 9 / 100, 0.05f) && (sheet == null || light(sheet, 0.5f))
        while (!looks() && SystemClock.uptimeMillis() < end) { SystemClock.sleep(40); b = inst.uiAutomation.takeScreenshot() }
        check(looks()) { "$name is not $t" }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-people-$name-$tag-$t.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    } }
    /** The height on the screen of the first words of the sheet that is over the page, or null for none. */
    private fun sheet(): Int? {
        fun words(n: SemanticsNode): SemanticsNode? = if (SemanticsProperties.Text in n.config) n else n.children.firstNotNullOfOrNull(::words)
        val roots = page.onAllNodes(isRoot()).fetchSemanticsNodes(); if (roots.size < 2) return null
        return words(roots.last())?.let { (it.positionOnScreen.y + it.size.height / 2).toInt() }
    }
    private fun named(text: String) = hasText(text, substring = true, ignoreCase = true) or hasContentDescription(text, substring = true, ignoreCase = true)
    private fun there(text: String) = page.onAllNodes(named(text)).fetchSemanticsNodes().isNotEmpty()
    private fun waits(text: String) = page.waitUntil("$text is there", 10_000) { there(text) }
    private fun gone(text: String) = page.waitUntil("$text is gone", 10_000) { !there(text) }
    private fun tap(text: String) { waits(text); page.onAllNodes(hasClickAction() and (named(text) or hasAnyDescendant(named(text)))).onLast().let { runCatching { it.performScrollTo() }; it.performClick() }; page.waitForIdle() }
    /** The control that says exactly [text], such as Add beside Add a person. */
    private fun press(text: String) { page.onAllNodes(hasClickAction() and (hasText(text) or hasContentDescription(text) or hasAnyDescendant(hasText(text)))).onLast().let { runCatching { it.performScrollTo() }; it.performClick() }; page.waitForIdle() }
    private fun down(text: String) { page.onAllNodes(named(text)).onLast().performScrollTo(); page.waitForIdle() }
    private fun type(field: String, text: String) { page.onAllNodes(hasSetTextAction() and hasContentDescription(field)).onLast().let { runCatching { it.performScrollTo() }; it.performTextReplacement(text) }; page.waitForIdle() }
    /** The first field of a form takes what is typed without a tap. */
    private fun typesInto(field: String) = page.waitUntil("$field is ready", 5_000) { page.onAllNodes(hasSetTextAction() and hasContentDescription(field) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
    private fun find(text: String) { waits("Find someone"); type("Find someone by name, or by what you wrote", text) }
    /** Opens a row that the line with Undo may lie over at the end of a page. */
    private fun under(text: String) { page.waitUntil("$text is a row", 10_000) { page.onAllNodes(hasClickAction() and hasText(text)).fetchSemanticsNodes().isNotEmpty() }; page.onAllNodes(hasClickAction() and hasText(text)).onLast().performSemanticsAction(SemanticsActions.OnClick); page.waitForIdle() }
    private fun undo() { waits("Undo"); press("Undo"); gone("Undo") }
    private fun entries() = runBlocking { dao.entriesOnce(at) }.sortedBy { it.id }

    private fun show(size: Float) {
        scale(size); page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { if (at > 0) key(at, turn) { FolderPage(at, "") {} } } }
        val id = runBlocking { PeopleWork(FolderDesk.work(ctx)).folder() }; page.runOnIdle { at = id }
    }
    private fun entry(kind: String, value: String = "", words: String = "", label: String = "", about: Long = 0, due: String = "") = FolderEntry(kind = kind, value = value, words = words, label = label, about = about, due = due, quote = "")
    /** Nine people, one of them put away, with something coming up in the next days. */
    private fun seed(): Unit = runBlocking {
        val w = PeopleWork(FolderDesk.work(ctx)); fun near(n: Long) = today.plusDays(n)
        suspend fun put(vararg e: FolderEntry) = w.save(at, add = e.toList())!!.added.first()
        val sam = put(entry("person", "Sam Okafor", "a friend from school"), entry("date", "${near(3).withYear(1987)}", label = "birthday", about = PeopleWork.FIRST))
        put(entry("person", "Mira", "daughter", about = sam), entry("date", "age:5", label = "birthday", about = PeopleWork.FIRST)); put(entry("person", "Ines", "partner", about = sam))
        put(entry("next", words = "Ask how the interview went", about = sam)); put(entry("next", words = "Tell him about the cabin by the lake", about = sam, due = "${near(6)}"))
        put(entry("owe", words = "He has my drill", about = sam)); put(entry("date", "${near(40)}", "Moves to the new flat", "once", sam)); put(entry("like", words = "Dark chocolate, no nuts", about = sam))
        val ada = put(entry("person", "Ada Lindner", "my neighbour")); put(entry("person", "Tobi", "son", about = ada), entry("date", "${near(8).withYear(today.year - 4)}", label = "birthday", about = PeopleWork.FIRST))
        for ((n, r) in listOf("Aunt Vera" to "my aunt", "Bruno Keller" to "from the choir", "Chidi Eze" to "a colleague", "Farah Haddad" to "Mira's teacher", "Jonas Weber" to "", "Yuki Tanaka" to "met on the train")) put(entry("person", n, r))
        put(entry("person", "Piet de Vries", "landlord until May", "away"))
        page.runOnIdle { turn++ }
    }

    @Test fun byHand() = way(1f)
    @Test fun picturesNormal() { tag = "normal"; way(1f) }
    @Test fun picturesLargest() { tag = "largest"; way(2f) }

    private fun way(size: Float) {
        show(size); waits("Nobody here yet"); shot("01-first")
        // The first person: a name is enough.
        tap("Add a person"); waits("Someone new"); shot("02-form")
        typesInto("Name"); type("Name", "Lea Brandt"); type("Birthday or age", "soon"); waits("Write it like"); type("Birthday or age", "14 June 1990"); waits("14 June 1990, "); type("Who is this to you?", "my sister"); shot("03-form-filled")
        under("Keep"); waits("Your sister"); waits("Nothing else is written here yet"); down("What they like"); shot("04-new-person")
        assertEquals(listOf("person" to "Lea Brandt", "date" to "1990-06-14"), entries().map { it.kind to it.value }); assertEquals(entries()[0].id, entries()[1].about)
        // Somebody close, with an age, and what is open.
        tap("Someone close"); type("Who is this to Lea?", "Son"); type("Birthday or age", "3"); waits("Caboose counts on from today"); under("Keep"); waits("Close to Lea"); waits("Son, 3")
        press("Add"); waits("Open between you"); shot("05-add-person"); tap("Open between you"); typesInto("What is open"); type("What is open", "I have her umbrella"); shot("06-step"); under("Keep"); waits("I have her umbrella")
        page.onNode(isToggleable()).performScrollTo().performClick(); waits("Done"); undo(); page.waitUntil("it is open again", 10_000) { entries().single { it.kind == "owe" }.label.isEmpty() }
        press("Add"); tap("For next time"); type("What to ask or tell", "Ask about the garden"); under("Keep"); tap("Ask about the garden"); waits("You wrote this today"); shot("07-line")
        tap("Change it"); type("What to ask or tell", "Ask about the roses"); under("Keep"); tap("Ask about the roses"); press("Take it out"); gone("Ask about the roses"); undo(); waits("Ask about the roses")
        press("Add"); tap("Once, or every year"); typesInto("What is it?"); type("What is it?", "Wedding day"); waits("Every year"); shot("08-date")
        under("Cancel"); gone("Wedding day")
        press("Add"); tap("What they like"); typesInto("What they like, or do not"); type("What they like, or do not", "Tea with milk"); under("Keep"); waits("Tea with milk")
        // Taking her out takes all of it, and Undo brings it back.
        val before = entries()
        tap("More for Lea Brandt"); waits("Put away"); shot("09-menu"); tap("Take Lea Brandt out"); waits("Nobody here yet"); assertTrue(entries().isEmpty()); undo(); waits("Lea Brandt")
        assertEquals(before, entries())

        seed(); waits("Coming up"); shot("10-list"); down("Put away"); shot("11-list-end"); down("Coming up")
        press("Add"); waits("A name is enough"); shot("12-add"); tap("A name is enough"); waits("Someone new"); under("Cancel"); gone("Someone new")
        press("Add"); tap("For next time, a promise"); waits("Who is it about?"); shot("13-who"); tap("Bruno Keller"); waits("A note about Bruno"); shot("14-note"); tap("For next time"); type("What to ask or tell", "Which songs for spring"); under("Keep"); waits("Which songs for spring"); press("Back to Your people")
        // Search finds people by what is written about them, those put away as well.
        find("drill"); waits("Sam Okafor"); gone("Ada Lindner"); shot("15-find"); find("landlord"); waits("Piet de Vries"); find("nobody like this"); waits("Nobody fits"); find("")
        down("Sam Okafor"); tap("Sam Okafor"); waits("For next time"); shot("16-person"); down("Dark chocolate"); shot("17-person-end")
        page.onAllNodes(isToggleable()).onFirst().performScrollTo().performClick(); waits("Undo"); shot("18-ticked"); under("Done"); waits("Ticked off"); shot("19-done"); press("Back"); waits("Close to Sam")
        tap("More for Sam Okafor"); tap("Off the list and out of your chats"); waits("Put away Sam Okafor"); press("Back to Your people"); under("Put away"); waits("They are off the list"); shot("20-away"); tap("Sam Okafor"); tap("More for Sam Okafor"); tap("Put back on the list"); waits("on the list again")
        press("Back"); waits("They are off the list"); press("Back to Your people"); waits("A to Z")
        tap("More for this folder".let { if (there(it)) it else "More" }); waits("Delete folder"); shot("21-menu"); assertTrue(!there("Tidy") && !there("Share as PDF") && !there("Where to look"))
        tap("Close"); waits("This folder is closed. Nothing can be added."); assertTrue(!there("Add a person")); shot("22-closed")
    }
}
