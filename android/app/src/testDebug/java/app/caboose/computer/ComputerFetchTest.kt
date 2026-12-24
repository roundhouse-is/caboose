package app.caboose.computer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.caboose.agent.TempChat
import app.caboose.data.mediaItems
import app.caboose.mail.PlainBox
import app.caboose.ui.LibraryEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    private open inner class Watched(val real: ComputerLine) : ComputerLine by real, ComputerFolderNews by (real as ComputerFolderNews) {
        override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? { if (call is ComputerCall.Open) opened += call.content.path; return real.call(contract, call, id) }
        override suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? { this@ComputerFetchTest.from += from; return real.parcel(contract, parcel, from, take) }
    }
    private fun desk(bound: Duration = 30.seconds, line: (ComputerLine) -> ComputerLine = { Watched(it) }) = ComputerDesk(store, PretendComputers.FIRST, { id, _ -> line(pretend.line(id)) }, bound) { NOW }
    private fun item(name: String) = ComputerItem(name, name, null, 100, NOW)
    private fun fetch(name: String, desk: ComputerDesk = desk(), folder: String = "f-1", dir: File = here) = ComputerFetch(item(name), { desk.open(folder, name) }, desk::bytes, desk::have, dir, { free }, { mobile })
    private val ComputerFetch.why get() = (step.value as ComputerFetch.Step.Not).why
    private val ComputerFetch.here get() = step.value as ComputerFetch.Step.Here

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

    /** The computer let the parcel go in the meantime. The part counts when the file there is still the same. */
    @Test fun aPartOfTheSameFileCountsUnderANewParcel() = runBlocking {
        connect(); var gone = false
        val f = fetch(FILM, desk { real -> object : Watched(real) { override suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? { if (gone) { gone = false; return false }; return super.parcel(contract, parcel, from, take) } } })
        pretend.set("cut"); f.go(); gone = true; pretend.set(""); f.go()
        assertEquals(48 * MB, f.here.file.length()); assertEquals(listOf(0L, 24 * MB), from); assertEquals(2, opened.size)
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
        free = 100 * MB; f.go(); assertTrue(f.step.value is ComputerFetch.Step.Here)
        // The place of the part is taken, so nothing can be written.
        val taken = dir.newFile(); fetch("Notes.txt", dir = taken).let { it.go(); assertEquals(ComputerFetch.Why.NotWritten, it.why) }
    }

    @Test fun aDamagedFileIsNeverShown() = runBlocking {
        connect(); pretend.set("damaged"); val f = fetch("Notes.txt"); f.go(); assertEquals(ComputerFetch.Why.Damaged, f.why); assertEquals(0, here.walk().count { it.isFile })
        pretend.set(""); f.go(); assertEquals(PretendComputers.NOTES, f.here.file.readText())
        // More than it said is not the file either.
        val more = fetch("Notes.txt", desk { real -> object : ComputerLine by real { override suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? { real.parcel(contract, parcel, from, take); take(ByteArray(5000)); return true } } }, dir = File(dir.newFolder(), "x"))
        more.go(); assertEquals(ComputerFetch.Why.Damaged, more.why)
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

    @Test fun aKeptFileStandsInFilesWithItsNameAndWhereItCameFrom() = runBlocking {
        connect(); val ctx = ApplicationProvider.getApplicationContext<Context>(); val db = TempChat.memoryDb(ctx); val media = File(dir.root, "media")
        val f = fetch("../Notes.txt"); f.go()
        repeat(2) { ComputerKept.keep(f.here.file, f.name, ComputerKept.mime(f.name, f.here.kind), ComputerPageWords.from("Home computer"), media, { db.dao().filesOnce().map { it.name } }) { db.dao().insert(it) } }
        f.close(); store.disconnect(PretendComputers.FIRST)
        val kept = db.dao().filesOnce(); assertEquals(listOf("Notes.txt", "Notes (2).txt"), kept.map { it.name }); assertEquals(2, kept.map { it.path }.toSet().size)
        kept.forEach { assertEquals(PretendComputers.NOTES, File(it.path).readText()); assertEquals(media, File(it.path).parentFile) }
        mediaItems(emptyList(), kept).map { LibraryEntry(null, it, "") }.forEach { assertTrue(it.from, it.from.startsWith("From Home computer, ")) }
        // What cannot be written into the list leaves no file behind.
        val none = runCatching { ComputerKept.keep(kept[0].let { File(it.path) }, "x.txt", "text/plain", "", media, { emptyList() }) { error("full") } }
        assertTrue(none.isFailure); assertEquals(2, media.listFiles()!!.size)
        db.close()
    }

    private companion object { const val NOW = 1_798_100_000L; const val MB = 1L shl 20; const val FILM = "Film of the wedding.mov" }
}
