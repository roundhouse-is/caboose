package app.caboose.bills

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.TempChat
import app.caboose.agent.TempResidue
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.share.forgetProviderPaths
import app.caboose.ui.BillDesk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** What each answer after the bank app teaches, from the stored card to the way that the next bill starts with. The table is in docs/architecture/bills.md. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalCoroutinesApi::class)
class BillAnswerTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val db = TempChat.memoryDb(ctx)
    private val dir = File(ctx.cacheDir, "bill-answer-${System.nanoTime()}").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val told = mutableListOf<String>()
    private lateinit var before: BankPick
    private val de = "DE71110220330123456789"
    private val bill = Bill(payee = "Musterstrom", account = de, amount = "84.30", currency = "EUR", reference = "RF18539007547034", due = "2026-12-28",
        marks = Marks(Mark.code, Mark.code, Mark.code, Mark.code, Mark.printed), raw = BillCode.make("Musterstrom", de, "84.30", "EUR", "RF18539007547034"))
    private val all = Way.entries.toSet(); private val noLink = setOf(Way.picture, Way.pdf, Way.saved)

    // The test itself holds the main thread, so what hops there runs in place.
    @Before fun up() { before = prefs.value.bank; Dispatchers.setMain(Dispatchers.Unconfined); forgetProviderPaths(); TempResidue.onTerminate(ctx.cacheDir) }
    @After fun down() { TempResidue.onTerminate(ctx.cacheDir); Dispatchers.resetMain(); scope.cancel(); prefs.update { it.copy(bank = before) }; db.close(); dir.deleteRecursively() }

    /** A bank app on this phone that takes [ways]. */
    private fun bank(id: String, ways: Set<Way>): BankPick {
        val pm = Shadows.shadowOf(ctx.packageManager); val main = ComponentName(id, "$id.Main")
        val app = ApplicationInfo().apply { packageName = id; name = "Nordbank" }
        pm.installPackage(PackageInfo().apply { packageName = id; applicationInfo = app })
        pm.addOrUpdateActivity(ActivityInfo().apply { packageName = id; name = main.className; exported = true; applicationInfo = app })
        fun takes(action: String, category: String, f: IntentFilter.() -> Unit = {}) = pm.addIntentFilterForActivity(main, IntentFilter(action).apply { addCategory(category); if (category != Intent.CATEGORY_DEFAULT) addCategory(Intent.CATEGORY_DEFAULT); f() })
        takes(Intent.ACTION_MAIN, Intent.CATEGORY_LAUNCHER)
        if (Way.link in ways) takes(Intent.ACTION_VIEW, Intent.CATEGORY_BROWSABLE) { addDataScheme("bank") }
        if (Way.picture in ways) takes(Intent.ACTION_SEND, Intent.CATEGORY_DEFAULT) { addDataType("image/png") }
        if (Way.pdf in ways) takes(Intent.ACTION_SEND, Intent.CATEGORY_DEFAULT) { addDataType("application/pdf") }
        return BankPick(id, "Nordbank")
    }

    private fun desk(on: Context = ctx, out: File? = null) = BillDesk(on, scope, prefs, { told += it }, { _, _ -> }) { BillDesk.Place(db, dir, true, out, { null }) { it } }
    private val desk = desk()
    private suspend fun done() = withTimeout(60_000) { scope.coroutineContext[Job]!!.children.forEach { it.join() } }
    private suspend fun put(n: BillNote): Message = db.dao().message(db.dao().insert(n.row("chat", 1_000, null)))!!
    private suspend fun now(m: Message) = BillNote.of(db.dao().message(m.id)!!)!!
    private fun ways(s: Set<String>) = s.map { it.substringAfter(' ') }.toSet()

    private enum class Tap { paid, notYet, failed }
    /** [then] is the way on the card after It did not work, [first] what the next bill starts with, [line] whether the card says so. */
    private class Row(val way: Way, val can: Set<Way>, val taps: List<Tap>, val worked: Set<Way>, val failed: Set<Way>, val first: Way, val then: Way = way, val line: Boolean = false)

    private val table = listOf(
        Row(Way.link, all, listOf(Tap.paid), setOf(Way.link), emptySet(), Way.link),
        Row(Way.link, all, listOf(Tap.notYet), emptySet(), emptySet(), Way.link),
        Row(Way.link, all, listOf(Tap.failed, Tap.paid), setOf(Way.saved), setOf(Way.link), Way.saved, Way.saved, true),
        Row(Way.link, all, listOf(Tap.failed, Tap.notYet), emptySet(), setOf(Way.link), Way.picture, Way.saved, true),
        Row(Way.picture, noLink, listOf(Tap.paid), setOf(Way.picture), emptySet(), Way.picture),
        Row(Way.picture, noLink, listOf(Tap.notYet), emptySet(), emptySet(), Way.picture),
        Row(Way.picture, noLink, listOf(Tap.failed, Tap.paid), emptySet(), setOf(Way.picture), Way.pdf, line = true),
        Row(Way.picture, noLink, listOf(Tap.failed, Tap.notYet), emptySet(), setOf(Way.picture), Way.pdf, line = true),
        Row(Way.pdf, setOf(Way.pdf, Way.saved), listOf(Tap.paid), setOf(Way.pdf), emptySet(), Way.pdf),
        Row(Way.pdf, setOf(Way.pdf, Way.saved), listOf(Tap.notYet), emptySet(), emptySet(), Way.pdf),
        Row(Way.pdf, setOf(Way.pdf, Way.saved), listOf(Tap.failed, Tap.paid), emptySet(), setOf(Way.pdf), Way.saved, line = true),
        Row(Way.saved, setOf(Way.saved), listOf(Tap.paid), setOf(Way.saved), emptySet(), Way.saved),
        Row(Way.saved, setOf(Way.saved), listOf(Tap.notYet), emptySet(), emptySet(), Way.saved),
        Row(Way.saved, setOf(Way.saved), listOf(Tap.failed, Tap.paid), emptySet(), setOf(Way.saved), Way.saved),
        Row(Way.saved, noLink, listOf(Tap.failed, Tap.notYet), emptySet(), setOf(Way.saved), Way.picture, line = true),
    )

    @Test fun eachAnswerTeachesWhatTheTableSays(): Unit = runBlocking {
        table.forEachIndexed { i, r ->
            val at = "${r.way} of ${r.can}, ${r.taps}"; val b = bank("com.example.bank$i", r.can)
            prefs.update { it.copy(bank = b) }; told.clear()
            val m = put(BillNote(bill)); assertEquals(at, r.can, desk.ways(now(m)).toSet())
            // Robolectric cannot write a PDF, so that card starts as it is after the hand-over.
            if (r.way == Way.pdf) desk.change(m) { n, _ -> n.copy(way = Way.pdf, app = b.name) } else desk.hand(m, r.way); done()
            assertEquals("$at $told", r.way, now(m).way); assertEquals("$at: nothing is known before an answer", b, prefs.value.bank)
            for (t in r.taps) {
                when (t) { Tap.paid -> desk.paid(m); Tap.notYet -> desk.notYet(m); Tap.failed -> desk.failed(m, now(m).way!!) }; done()
                if (t == Tap.failed) { assertEquals("$at: the card goes on with", r.then, now(m).way); assertEquals("$at: the line", r.line, now(m).other); assertEquals(at, if (r.then == r.way) false else null, now(m).took) }
            }
            assertEquals("$at: worked", r.worked.map { it.name }.toSet(), ways(prefs.value.bank.worked))
            assertEquals("$at: failed", r.failed.map { it.name }.toSet(), ways(prefs.value.bank.failed))
            assertEquals("$at: the next bill", r.first, desk.ways(BillNote(bill)).first())
            assertEquals(at, Tap.paid in r.taps, now(m).paidOn != null)
        }
    }

    @Test fun aSecondTapDoesNotCountForTheWayThatCameNext(): Unit = runBlocking {
        prefs.update { it.copy(bank = bank("com.example.twice", all)) }
        val m = put(BillNote(bill)); desk.hand(m, Way.link); done()
        desk.failed(m, Way.link); desk.failed(m, Way.link); done()
        assertEquals(setOf("link"), ways(prefs.value.bank.failed)); assertEquals(Way.saved, now(m).way)
        val opened = generateSequence { Shadows.shadowOf(ctx).nextStartedActivity }.map { it.action }.toList()
        assertEquals("the bank app opens once more, not twice", listOf(Intent.ACTION_MAIN, Intent.ACTION_VIEW), opened.sortedBy { it })
    }

    @Test fun aCardOfTheLastReleaseAsksTheNewQuestion(): Unit = runBlocking {
        for ((i, took) in listOf("null", "true").withIndex()) {
            prefs.update { it.copy(bank = bank("com.example.old$i", noLink)) }
            val n = BillNote(bill); val m = put(n)
            // The words as 0.15.2 wrote them: without the new field.
            val old = n.copy(way = Way.picture, app = "Nordbank").on(m).content.replace(",\"other\":false", "").replace("\"took\":null", "\"took\":$took")
            db.dao().update(m.copy(content = old)); assertNotNull(BillNote.of(db.dao().message(m.id)!!))
            desk.failed(m, Way.picture); done()
            assertEquals(false, now(m).took); assertEquals(setOf("picture"), ways(prefs.value.bank.failed))
        }
    }

    @Test fun anotherBankAppLearnsNothingFromThisCard(): Unit = runBlocking {
        val other = bank("com.example.other", noLink).copy(name = "Südbank")
        prefs.update { it.copy(bank = other) }
        val paid = put(BillNote(bill, way = Way.picture, app = "Nordbank")); desk.paid(paid); done()
        val not = put(BillNote(bill, way = Way.link, app = "")); desk.failed(not, Way.link); done()
        assertEquals("the link on a bill and a bank app of before teach this one nothing", other, prefs.value.bank)
        assertEquals("the link of the next bill is tried again", false, now(not).other); assertEquals(false, now(not).took); assertEquals(Way.link, now(not).way)
    }

    /** The card and what is known of the bank app are as before the tap, so no question comes up, and the person reads [why]. */
    private suspend fun nothingWent(desk: BillDesk, way: Way, n: BillNote, why: String) {
        val b = prefs.value.bank; val m = put(n); told.clear()
        desk.hand(m, way); done()
        assertEquals("$way", listOf(why), told.toList())
        assertEquals("$way: the card", n, now(m).copy(saved = "")); assertEquals("$way: the bank app", b, prefs.value.bank)
    }

    @Test fun aBankAppThatRefusesIsNamedAndTeachesNothing(): Unit = runBlocking {
        prefs.update { it.copy(bank = bank("com.example.refuses", all)) }
        val refuses = desk(object : ContextWrapper(ctx) { override fun startActivity(intent: Intent) = throw ActivityNotFoundException("no app") })
        // Robolectric cannot write a PDF, which goes the way of the picture.
        for (way in listOf(Way.link, Way.picture, Way.saved)) {
            nothingWent(refuses, way, BillNote(bill), "Nordbank did not open.")
            nothingWent(refuses, way, BillNote(bill, way = Way.pdf, app = "Nordbank", took = false, other = true), "Nordbank did not open.")
        }
    }

    @Test fun tempHandOverRecordsShareHandoffAndSaveExport(): Unit = runBlocking {
        prefs.update { it.copy(bank = bank("com.example.tempbank", all)) }
        val tempOut = File(ctx.cacheDir, "temp/c_bill_${System.nanoTime()}/out").apply { mkdirs() }
        val tempDesk = desk(out = tempOut)
        try {
            val m = put(BillNote(bill))
            tempDesk.hand(m, Way.picture); done()
            assertTrue(TempResidue.state.value.shareHandoffActive)
            assertEquals(TempResidue.ExportKind.SHARE, TempResidue.state.value.copyShareWarning?.kind)

            TempResidue.onResume()
            tempDesk.hand(m, Way.saved); done()
            assertEquals(TempResidue.ExportKind.SAVE, TempResidue.state.value.copyShareWarning?.kind)
        } finally {
            tempOut.parentFile?.deleteRecursively()
        }
    }

    @Test fun aBillWhosePaperIsGoneDoesNotBlameTheBankApp(): Unit = runBlocking {
        prefs.update { it.copy(bank = bank("com.example.original", all)) }
        val gone = put(BillNote(bill)).copy(mediaPath = File(dir, "gone.jpg").path); db.dao().update(gone)
        desk.original(gone); done()
        assertEquals(listOf("The paper is no longer on this phone."), told.toList())
    }

    @Test fun aPictureThatCannotBeMadeTeachesNothing(): Unit = runBlocking {
        prefs.update { it.copy(bank = bank("com.example.nofile", all)) }
        nothingWent(desk(out = File(dir, "gone/temp")), Way.picture, BillNote(bill), "Could not make the file to share.")
        nothingWent(desk, Way.picture, BillNote(bill.copy(account = null, raw = null)), "The payment picture could not be made.")
    }
}
