package app.caboose.computer

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import app.caboose.agent.TempChat
import app.caboose.data.mediaItems
import app.caboose.mail.PlainBox
import app.caboose.ui.CabooseTheme
import app.caboose.ui.FileHere
import app.caboose.ui.FileKind
import app.caboose.ui.LibraryEntry
import app.caboose.ui.asked
import app.caboose.ui.classify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Collections
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A file of a folder, from the computer in the real store to the file that is shown, with the pretend computer of a debug build. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ComputerFetchTest {
    @get:Rule val dir = TemporaryFolder()
    @get:Rule val page = createComposeRule()
    private val store by lazy { ComputerStore(File(dir.root, "store"), PlainBox()) }
    private val pretend = PretendComputers("")
    private val opened = Collections.synchronizedList(mutableListOf<String>()); private val from = Collections.synchronizedList(mutableListOf<Long>())
    private var mobile = false; private var free = Long.MAX_VALUE / 2
    private val here by lazy { File(dir.newFolder(), "one") }

    private suspend fun connect() = withTimeout(10_000) {
        val p = ComputerPairing(store, pretend, { id, _ -> pretend.line(id) }, { NOW }) { f -> runBlocking { f() } }
        val run = async(Dispatchers.Default) { p.run(pretend.code) }
        p.step.first { it is ComputerPairing.Step.Words }; pretend.yes(); run.await()
        assertEquals(1, store.book.computers.size)
    }

    private open inner class Watched(val real: ComputerLine) : ComputerLine by real, ComputerChanges by (real as ComputerChanges) {
        override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? { if (call is ComputerCall.Open) opened += call.content.path; return real.call(contract, call, id) }
        override suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? { this@ComputerFetchTest.from += from; return real.parcel(contract, parcel, from, take) }
    }
    private fun desk(bound: Duration = 30.seconds, line: (ComputerLine) -> ComputerLine = { Watched(it) }) = ComputerDesk(store, PretendComputers.FIRST, { id, _ -> line(pretend.line(id)) }, bound) { NOW }
    private fun item(name: String) = ComputerItem(name, name, null, 100, NOW)
    private fun fetch(name: String, desk: ComputerDesk = desk(), folder: String = "f-1", dir: File = here) = ComputerFetch(item(name), { desk.open(folder, name) }, desk::bytes, desk::have, dir, { free }, { mobile })
    private val ComputerFetch.why get() = (step.value as ComputerFetch.Step.Not).why
    private val ComputerFetch.here get() = step.value as ComputerFetch.Step.Here

    /** Any file of the computer: found, confirmed by the person, and then fetched like one of a folder. */
    @Test fun aFileFromAnywhereComesOnlyWithTheHandOfThePerson() = runBlocking {
        connect(); val desk = desk(); val mine = pretend.public(PretendComputers.FIRST)!!; val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        fun fetch(f: ComputerFound) = ComputerFetch.of(ctx, desk, PretendComputers.FIRST, "notes", f.list, f.files.first(), pretend, "Studio")
        suspend fun end(words: String, f: ComputerFetch): ComputerFetch.Step { pretend.set(words); f.go(); return f.step.value }
        fun not(said: ComputerDesk.Said) = ComputerFetch.Step.Not(ComputerFetch.Why.There(said))
        assertEquals(ComputerDesk.Said.NotSwitchedOn, desk.find("notes", mine))
        pretend.set("anyfile"); val found = (desk.find("notes", mine) as ComputerDesk.Said.Found).found; assertEquals(listOf("Notes.txt"), found.files.map { it.name })
        val one = fetch(found); assertEquals(not(ComputerDesk.Said.NotConfirmed), end("anyfile+nohand", one))
        // The second try asks the person again.
        val here = end("anyfile", one); assertTrue("$here", here is ComputerFetch.Step.Here); one.close()
        assertEquals(not(ComputerDesk.Said.TooOld), end("anyfile+tooold", fetch(found))); assertEquals(not(ComputerDesk.Said.NotSwitchedOn), end("fetch", fetch(found)))
    }

    /** Asking for the hand covers the app, so the page is in front again each time. That is no wish for another try. */
    @Test fun onlyATapAsksForTheHandAgain() = runBlocking<Unit> {
        connect(); val desk = desk(); val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        pretend.set("anyfile"); val found = (desk.find("notes", pretend.public(PretendComputers.FIRST)!!) as ComputerDesk.Said.Found).found
        var hands = 0; lateinit var f: ComputerFetch; var under = {}
        val hand = object : PickKey by pretend { override suspend fun sign(text: String, computer: ComputerId, reads: ComputerPageWords.Line): String? { check(++hands < 5) { "asked again and again" }; under(); f.back(); return pretend.sign(text, computer, reads) } }
        f = ComputerFetch.of(ctx, desk, PretendComputers.FIRST, "notes", found.list, found.files.first(), hand, "Studio")
        under = { pretend.set("off") }; f.go()
        assertEquals(ComputerFetch.Why.There(ComputerDesk.Said.NotReached), f.why); assertEquals(1, hands)
        pretend.set("anyfile"); under = {}; f.back(); assertEquals("coming back asks nobody", 1, hands)
        // It breaks off in the middle, and the rest needs no hand.
        under = { pretend.set("anyfile+cut") }; f.go(); assertEquals(2, hands); assertEquals(2, from.size); assertEquals(PretendComputers.NOTES, f.here.file.readText()); f.close()
    }

    /** The end of a pause asks for the hand once. Coming back to the page during it does not, because the question itself does that. */
    @Test fun aPickedFileGoesOnAfterAPause() = runBlocking<Unit> {
        var hands = 0; var pause = true; val words = PretendComputers.NOTES.toByteArray()
        val sum = java.security.MessageDigest.getInstance("SHA-256").digest(words).joinToString("") { "%02x".format(it) }
        lateinit var f: ComputerFetch; val paused = ComputerDesk.Said.Paused(NOW + 3600)
        f = ComputerFetch(item("Notes.txt"), { check(++hands < 5) { "asked again and again" }; f.back(); if (pause) paused else ComputerDesk.Said.Ready(ComputerParcel("p-1", "Notes.txt", words.size.toLong(), sum, NOW)) },
            { _, _, take -> take(words); ComputerDesk.Said.Done }, {}, here, { free }, { mobile }, confirms = true)
        f.go(); assertEquals(ComputerFetch.Why.There(paused), f.why); f.back(); assertEquals("coming back asks nobody", 1, hands)
        f.back(pauseOver = true); assertEquals("a new pause", ComputerFetch.Why.There(paused), f.why); assertEquals(2, hands)
        pause = false; f.back(pauseOver = true); assertEquals(PretendComputers.NOTES, f.here.file.readText()); assertEquals(3, hands); f.close()
    }

    @Test fun aTapBringsTheFileAndLeavingTakesItAway() = runBlocking {
        connect(); val f = fetch("Notes.txt"); assertEquals(emptyList<String>(), opened)
        f.go()
        assertEquals(PretendComputers.NOTES, f.here.file.readText()); assertEquals("Notes.txt", f.here.file.name); assertEquals(ComputerFileRules.Kind.Text, f.here.kind)
        assertEquals("the computer still keeps it", 0, pretend.waiting)
        f.go(); assertEquals(listOf("Notes.txt"), opened)
        f.close(); assertFalse(here.exists())
    }

    @Test fun itGoesOnWhereItBrokeOff() = runBlocking {
        connect(); pretend.set("cut"); val f = fetch(FILM)
        f.go(); assertEquals(ComputerFetch.Why.BrokeOff(24 * MB, 48 * MB), f.why)
        pretend.set(""); f.back()
        assertEquals(48 * MB, f.here.file.length()); assertEquals(listOf(0L, 24 * MB), from); assertEquals(listOf(FILM), opened); assertEquals(ComputerFileRules.Kind.Other, f.here.kind)
    }

    /** The system may stop the app in the background, so it can be in front again before it hears that the line broke. */
    @Test fun aBreakThatIsHeardAfterComingBackGoesOnToo() = runBlocking {
        connect(); pretend.set("slow"); val f = fetch(FILM)
        val run = launch(Dispatchers.Default) { f.go() }
        withTimeout(10_000) { f.step.first { it == ComputerFetch.Step.Going(24 * MB, 48 * MB) } }
        f.back(); pretend.set(""); run.join()
        assertEquals(48 * MB, f.here.file.length()); assertEquals(listOf(0L, 24 * MB), from); assertEquals(listOf(FILM), opened)
    }

    /** The computer let the parcel go in the meantime. The part counts when the file there is still the same. */
    @Test fun aPartOfTheSameFileCountsUnderANewParcel() = runBlocking {
        connect(); var gone = false
        val f = fetch(FILM, desk { real -> object : Watched(real) { override suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? { if (gone) { gone = false; return false }; return super.parcel(contract, parcel, from, take) } } })
        pretend.set("cut"); f.go(); gone = true; pretend.set(""); f.go()
        assertEquals(48 * MB, f.here.file.length()); assertEquals(listOf(0L, 24 * MB), from); assertEquals(2, opened.size)
    }

    /** The computer may still read it when the app is left, and then not one byte is here. */
    @Test fun itGoesOnByItselfAlsoBeforeTheFirstByte() = runBlocking {
        connect(); pretend.set("off"); val f = fetch("Notes.txt")
        f.go(); assertEquals(ComputerFetch.Why.There(ComputerDesk.Said.NotReached), f.why)
        pretend.set(""); f.back(); assertEquals(PretendComputers.NOTES, f.here.file.readText())
        pretend.set("later"); val told = fetch("Notes.txt", dir = File(dir.newFolder(), "x")); told.go(); pretend.set(""); told.back()
        assertEquals("what the computer said stays", ComputerFetch.Why.There(ComputerDesk.Said.Later(240)), told.why)
    }

    @Test fun aFileThatWasReplacedThereIsNeverJoined() = runBlocking {
        connect(); pretend.set("cut"); val f = fetch("Notes.txt"); f.go(); assertTrue(f.why is ComputerFetch.Why.BrokeOff)
        pretend.set("changed"); f.go()
        assertEquals("The newer one.\n" + PretendComputers.NOTES, f.here.file.readText()); assertEquals(0L, from.last())
    }

    @Test fun aSecondTapIsTheSameFetch() = runBlocking {
        connect(); pretend.set("slow"); val f = fetch(FILM)
        val run = launch(Dispatchers.Default) { f.go() }
        withTimeout(10_000) { f.step.first { it == ComputerFetch.Step.Going(24 * MB, 48 * MB) } }
        f.go(); assertEquals(1, opened.size); assertTrue(f.step.value is ComputerFetch.Step.Going)
        pretend.set(""); run.join(); assertTrue(f.why is ComputerFetch.Why.BrokeOff)
    }

    @Test fun leavingInTheMiddleLeavesNothing() = runBlocking {
        connect(); pretend.set("slow"); val f = fetch(FILM)
        val run = CoroutineScope(Dispatchers.Default).launch { f.go() }
        withTimeout(10_000) { f.step.first { it is ComputerFetch.Step.Going && it.done == 24 * MB } }
        assertTrue(here.exists()); run.cancel(); f.close(); assertFalse(here.exists())
    }

    @Test fun eachReasonIsSaidAndAFileThatDidNotComeIsNeverEmpty() = runBlocking {
        connect()
        for ((word, said) in mapOf("gone" to ComputerDesk.Said.NotThere, "notallowed" to ComputerDesk.Said.NotAllowed, "later" to ComputerDesk.Said.Later(240), "nospace" to ComputerDesk.Said.NoSpaceThere, "off" to ComputerDesk.Said.NotReached,
            "garbled" to ComputerDesk.Said.Failed, "clock" to ComputerDesk.Said.NotChecked, "stranger" to ComputerDesk.Said.NotChecked, "revoked" to ComputerDesk.Said.Removed)) {
            pretend.set(word); val f = fetch("Notes.txt"); f.go()
            assertEquals(word, ComputerFetch.Why.There(said), f.why); assertEquals(word, said != ComputerDesk.Said.NotThere && said != ComputerDesk.Said.NotAllowed && said != ComputerDesk.Said.Removed, f.why.again)
        }
        pretend.set("paused"); fetch("Notes.txt").let { it.go(); assertTrue((it.why as ComputerFetch.Why.There).said is ComputerDesk.Said.Paused) }
        pretend.set("folderaway"); fetch("Notes.txt", folder = "f-2").let { it.go(); assertTrue((it.why as ComputerFetch.Why.There).said is ComputerDesk.Said.FolderAway) }
        assertFalse(here.exists())
    }

    @Test fun aPhoneThatIsTakenOutInTheMiddleHearsIt() = runBlocking {
        connect(); pretend.set("slow"); val f = fetch(FILM)
        val run = launch(Dispatchers.Default) { f.go() }
        withTimeout(10_000) { f.step.first { it is ComputerFetch.Step.Going && it.done == 24 * MB } }
        pretend.set("revoked"); run.join(); assertEquals(ComputerFetch.Why.There(ComputerDesk.Said.Removed), f.why)
    }

    @Test fun aLargeFileOnMobileDataIsAskedAboutOnce() = runBlocking {
        connect(); mobile = true
        fetch("Notes.txt", dir = File(dir.newFolder(), "x")).let { it.go(); assertTrue(it.step.value is ComputerFetch.Step.Here) }
        from.clear(); val f = fetch(FILM); f.go(); assertEquals(ComputerFetch.Step.Mobile(48 * MB), f.step.value); assertEquals(emptyList<Long>(), from)
        pretend.set("cut"); f.go(mobileToo = true); assertTrue(f.why is ComputerFetch.Why.BrokeOff)
        pretend.set(""); f.go(); assertTrue(f.step.value is ComputerFetch.Step.Here)
    }

    @Test fun aFullPhoneIsSaidBeforeAByteComes() = runBlocking {
        connect(); free = 48 * MB; val f = fetch(FILM); f.go()
        assertEquals(ComputerFetch.Why.NoSpaceHere(48 * MB), f.why); assertEquals(emptyList<Long>(), from)
        // Nobody is asked about mobile data for a file that has no room.
        mobile = true; f.go(); assertEquals(ComputerFetch.Why.NoSpaceHere(48 * MB), f.why); mobile = false
        free = 100 * MB; f.go(); assertTrue(f.step.value is ComputerFetch.Step.Here)
        // The place of the part is taken, so nothing can be written.
        val taken = dir.newFile(); fetch("Notes.txt", dir = taken).let { it.go(); assertEquals(ComputerFetch.Why.NotWritten, it.why) }
    }

    /**
     * 5,000,000,000 bytes, more than a number of 32 bits counts. All are 0, and what lies on the disk is a hole, so nothing of that size is
     * written: the line breaks off early, and the test makes the part as long as if all but the end had come.
     */
    @Test fun aFileOfFiveGigabytesComes() = runBlocking {
        val all = 5_000_000_000L; val from = mutableListOf<Long>(); var opened = 0
        val parcel = ComputerDesk.Said.Ready(ComputerParcel("p-1", "Film.mov", all, "750f9080de24a9e562c6b1fecc288c732a758003ab16e5cad014eba45c17466b", NOW))
        val f = ComputerFetch(ComputerItem("Film.mov", "Film.mov", null, all, NOW), { opened++; parcel }, { _, at, take ->
            from += at; take(ByteArray(minOf(1000L, all - at).toInt())); if (at == 0L) ComputerDesk.Said.NotReached else ComputerDesk.Said.Done
        }, {}, here, { free }, { false })
        free = all; f.go(); assertEquals(ComputerFetch.Why.NoSpaceHere(all), f.why); assertEquals("a byte came", emptyList<Long>(), from); assertEquals("the computer read it for nothing", 0, opened)
        free = Long.MAX_VALUE / 2; f.go(); assertEquals(ComputerFetch.Why.BrokeOff(1000, all), f.why)
        java.io.RandomAccessFile(File(here, "part"), "rw").use { it.setLength(all - 1000) }
        f.go(); assertEquals(listOf(0L, all - 1000), from); assertEquals(1, opened)
        assertEquals(all, f.here.bytes); assertEquals(all, f.here.file.length()); f.close(); assertFalse(here.exists())
    }

    /** The computer takes its time, because it reads all of the file first. */
    @Test fun aComputerThatReadsForLongIsNotAway() = runBlocking {
        connect()
        val f = fetch("Notes.txt", desk(200.milliseconds) { real -> object : Watched(real) { override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? { kotlinx.coroutines.delay(600); return super.call(contract, call, id) } } })
        f.go(); assertEquals(PretendComputers.NOTES, f.here.file.readText())
    }

    /** What the person chose at the computer comes, whatever it is called and whatever is in it. */
    @Test fun aKeyOrAPasswordFileComesLikeAnyOther() = runBlocking {
        val files = mapOf("id_ed25519" to "an invented key\n", ".env" to "TOKEN=example\n", "passwords.kdbx" to "\u0003\u0004\u0000", "setup.exe" to "MZ\u0000")
        for ((name, words) in files) {
            val bytes = words.toByteArray(); val sum = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val f = ComputerFetch(item(name), { ComputerDesk.Said.Ready(ComputerParcel("p-1", name, bytes.size.toLong(), sum, NOW)) }, { _, _, take -> take(bytes); ComputerDesk.Said.Done }, {}, File(dir.newFolder(), "x"), { free }, { mobile })
            f.go(); assertEquals(name, words, f.here.file.readText())
        }
    }

    @Test fun aDamagedFileIsNeverShown() = runBlocking {
        var beyond = 0
        connect(); pretend.set("damaged"); val f = fetch("Notes.txt"); f.go(); assertEquals(ComputerFetch.Why.Damaged, f.why); assertEquals(0, here.walk().count { it.isFile })
        pretend.set(""); f.go(); assertEquals(PretendComputers.NOTES, f.here.file.readText())
        // More than it said is not the file either.
        val more = fetch("Notes.txt", desk { real -> object : ComputerLine by real { override suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? { real.parcel(contract, parcel, from, take); take(ByteArray(5000)); beyond++; take(ByteArray(5000)); return true } } }, dir = File(dir.newFolder(), "x"))
        more.go(); assertEquals(ComputerFetch.Why.Damaged, more.why); assertEquals("it went on", 0, beyond)
    }

    @Test fun anEmptyFileIsAFile() = runBlocking {
        connect(); val f = fetch("Empty list.txt"); f.go(); assertEquals(0L, f.here.bytes); assertTrue(f.here.file.isFile); assertEquals(emptyList<Long>(), from)
    }

    /** Only the wait for the next piece ends it. */
    @Test fun aLineThatFallsSilentBreaksOff() = runBlocking {
        connect()
        val f = fetch(FILM, desk(200.milliseconds) { real -> object : ComputerLine by real { override suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? { take(ByteArray(1000)); CompletableDeferred<Unit>().await(); return true } } })
        withTimeout(10_000) { f.go() }; assertEquals(ComputerFetch.Why.BrokeOff(1000, 48 * MB), f.why)
    }

    /** Trying again shows at once that it goes on, also when the computer has to be asked for the file anew. */
    @Test fun tryingAgainShowsHowFarItIsBeforeTheComputerAnswers() = runBlocking {
        connect(); var gone = false; var asks: CompletableDeferred<Unit>? = null
        val f = fetch(FILM, desk { real -> object : Watched(real) {
            override suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? = if (gone) false else super.parcel(contract, parcel, from, take)
            override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? { if (gone) throw java.io.IOException("cut"); asks?.await(); return super.call(contract, call, id) }
        } })
        pretend.set("cut"); f.go(); gone = true; f.go(); assertEquals(ComputerFetch.Why.BrokeOff(24 * MB, 48 * MB), f.why)
        gone = false; pretend.set(""); val go = CompletableDeferred<Unit>().also { asks = it }
        val run = launch(Dispatchers.Default) { f.go() }
        withTimeout(10_000) { f.step.first { it == ComputerFetch.Step.Going(24 * MB, 48 * MB) } }; assertEquals(1, opened.size)
        go.complete(Unit); run.join(); assertEquals(48 * MB, f.here.file.length())
    }

    /** The rules make a name that leads nowhere. If one ever came through, it would still write and delete nothing outside of its own folder. */
    @Test fun aNameThatLeadsElsewhereHasNoPlace() {
        val own = File(dir.root, "own"); assertEquals(File(own, "x.txt"), ComputerFileRules.place("x.txt", own))
        for (name in listOf("../x.txt", "../own/a/x.txt", "a/x.txt", "..", ".", "")) assertThrows(name, java.io.IOException::class.java) { ComputerFileRules.place(name, own) }
    }

    /** The reader of attached files goes by the ending, and the ending is a stranger's word. */
    @Test fun aFileIsAskedAboutUnderANameThatFitsWhatIsInside() {
        val all = Json.parseToJsonElement(javaClass.getResource("/computer/files.json")!!.readText()).jsonObject.getValue("asked").jsonArray.map { it.jsonObject }; assertTrue(all.isNotEmpty())
        for (c in all) { val kind = ComputerFileRules.Kind.valueOf(c.getValue("kind").jsonPrimitive.content); assertEquals("$c", c.getValue("asked").jsonPrimitive.contentOrNull, asked(c.getValue("name").jsonPrimitive.content, kind)) }
        val kinds = mapOf(ComputerFileRules.Kind.Text to setOf(FileKind.Text, FileKind.Html), ComputerFileRules.Kind.Pdf to setOf(FileKind.Pdf))
        for ((kind, reads) in kinds) for (name in listOf("a", "a.pdf", "a.docx", "a.txt", "a.html")) asked(name, kind)!!.let { assertTrue("$name $kind", classify(ComputerKept.mime(it, kind), it) in reads) }
    }

    /** Its beginning is a picture or a text, and it cannot be read. */
    @Test fun whatCannotBeShownIsSaid() {
        val none = File(dir.root, "none"); var kind by mutableStateOf(ComputerFileRules.Kind.Picture)
        page.setContent { CabooseTheme("light") { FileHere("a", ComputerFetch.Step.Here(none, kind, 5), "Studio", mutableListOf()) {} } }
        page.waitUntil(10_000) { page.onAllNodesWithText(ComputerPageWords.NO_VIEW).fetchSemanticsNodes().isNotEmpty() }
        kind = ComputerFileRules.Kind.Text
        page.waitUntil(10_000) { page.onAllNodesWithText(ComputerPageWords.FAILED).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aKeptFileStandsInFilesWithItsNameAndWhereItCameFrom() = runBlocking {
        connect(); val ctx = ApplicationProvider.getApplicationContext<Context>(); val db = TempChat.memoryDb(ctx); val media = File(dir.root, "media")
        val f = fetch("../Notes.txt"); f.go()
        repeat(2) { ComputerKept.keep(f.here.file, f.name, ComputerKept.mime(f.name, f.here.kind), ComputerPageWords.from("Home computer"), media, { db.dao().filesOnce().map { it.name } }) { db.dao().insert(it) } }
        f.close()
        val env = fetch(".env"); env.go(); ComputerKept.keep(env.here.file, env.name, ComputerKept.mime(env.name, env.here.kind), ComputerPageWords.from("Home computer"), media, { emptyList() }) { db.dao().insert(it) }
        env.close(); store.disconnect(PretendComputers.FIRST)
        val kept = db.dao().filesOnce(); assertEquals(listOf(".env", "Notes (2).txt", "Notes.txt"), kept.map { it.name }.sorted()); assertEquals(3, kept.map { it.path }.toSet().size)
        kept.forEach { assertEquals(PretendComputers.NOTES, File(it.path).readText()); assertEquals(media, File(it.path).parentFile) }
        mediaItems(emptyList(), kept).map { LibraryEntry(null, it, "") }.forEach { assertTrue(it.from, it.from.startsWith("From Home computer, ")) }
        // What cannot be written into the list leaves no file behind.
        val none = runCatching { ComputerKept.keep(kept[0].let { File(it.path) }, "x.txt", "text/plain", "", media, { emptyList() }) { error("full") } }
        assertTrue(none.isFailure); assertEquals(3, media.listFiles()!!.size)
        db.close()
    }

    private companion object { const val NOW = 1_798_100_000L; const val MB = 1L shl 20; const val FILM = "Film of the wedding.mov" }
}
