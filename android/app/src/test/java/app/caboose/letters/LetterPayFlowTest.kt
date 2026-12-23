package app.caboose.letters

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.agent.AgentEvent
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.agent.TempChat
import app.caboose.agent.ToolEnv
import app.caboose.bills.BankApps
import app.caboose.bills.Bill
import app.caboose.bills.BillCode
import app.caboose.bills.BillNote
import app.caboose.bills.BillTool
import app.caboose.bills.Mark
import app.caboose.bills.PaymentPicture
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.docs.DocText
import app.caboose.net.parseModels
import app.caboose.scan.PaperFind
import app.caboose.scan.PaperSource
import app.caboose.ui.BillDesk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.ArrayDeque

/** A payment reminder from the scan answer to its card, and the chat tool finding the card page of this chat. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LetterPayFlowTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val db = TempChat.memoryDb(ctx)
    private val server = MockWebServer()
    private val answers = ArrayDeque<String>()
    private val dir = File(ctx.cacheDir, "letter-pay-${System.nanoTime()}")
    private lateinit var saved: Settings
    private val today = java.time.LocalDate.parse("2026-12-14")

    private val pages = listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt",
        "Bitte zahlen Sie die Rechnung bis 09.01.2027.", "Gesamtbetrag 84,30 EUR", "Termin am 15.01.2027.", "IBAN DE89 3704 0044 0532 0130 00")
    private val said = """{"sender":"Amt Beispielstadt","about":"It asks for 84.30 EUR and gives an appointment.","items":[
        {"kind":"do","words":"Pay the invoice","label":"pay","last_day":"2027-01-09","quote":"Bitte zahlen Sie die Rechnung bis 09.01.2027."},
        {"kind":"appointment","words":"Talk at the office","value":"2027-01-15","quote":"Termin am 15.01.2027."}]}"""

    @Before fun up() {
        app.caboose.TestKeyStore.install()
        saved = prefs.value
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path?.substringBefore('?')) {
                "/v1/chat/completions" -> words(answers.removeFirst())
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val url = server.url("/").toString().trimEnd('/')
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "deepseek")), onboarded = true, restored = false, autoMode = false, memOn = false, instructions = "", toolPerm = emptyMap(), toolOn = emptyMap()) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[$DEEPSEEK]}"""), url = url, at = System.currentTimeMillis()), keep = false)
    }

    @After fun down() {
        prefs.update { saved }
        Catalog.forget(ModelServer.FIRST)
        server.shutdown()
        db.close()
        dir.deleteRecursively()
    }

    private fun words(text: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        """data: {"model":"stand-in","choices":[{"index":0,"delta":{"content":${kotlinx.serialization.json.JsonPrimitive(text)}},"finish_reason":"stop"}]}

data: [DONE]

""")

    private fun env(chat: String, events: MutableList<AgentEvent>) = ToolEnv(ctx, db, prefs, show = { events += it }, temporary = true, tempDir = dir, chat = chat)

    private suspend fun scanned(chat: String, now: Long) : LetterNote {
        answers.add(said)
        val made = LetterRun.paper(ctx, PaperSource(emptyList(), pages.joinToString("\n")), prefs.value, LetterRun.Place(db, dir, true)) { _, _ -> } as LetterRun.Letter
        assertTrue("the pay step makes it a letter, not a bill", made.note.letter.owes)
        db.dao().insert(made.note.row(chat, now, made.path))
        db.dao().insert(Message(conversationId = chat, role = "user", content = "Show me the payment link", createdAt = now + 1))
        return made.note
    }

    @Test fun aPaymentReminderHasItsAmountPayButtonAndBillInTheChat() = runBlocking {
        val chat = "letter-pay-${System.nanoTime()}"
        val n = scanned(chat, 1_000)
        assertTrue("open pay step owes", n.letter.owes)
        assertTrue("account found, so Pay it opens", n.pays)
        val asked = n.letter.asked.single()
        assertEquals("", asked.value)
        assertEquals(LetterItem.COMPARE, asked.doubt)
        assertEquals(listOf("84.30 EUR"), LetterSteps.options(asked))
        assertEquals("Bitte zahlen Sie die Rechnung bis 09.01.2027.", n.letter.main(today)!!.quote)
        assertEquals("Pay the invoice", LetterSay.title(n.letter, today))

        // The tool finds the letter card in this chat and reads the same paper again.
        answers.add(said)
        val letterEvents = mutableListOf<AgentEvent>()
        assertEquals(LetterTool.SHOWN, LetterTool.def.run(kotlinx.serialization.json.JsonObject(emptyMap()), env(chat, letterEvents)))
        val again = letterEvents.filterIsInstance<AgentEvent.Letter>().single().note
        assertEquals("", again.letter.asked.single().value)
        assertEquals(listOf("84.30 EUR"), LetterSteps.options(again.letter.asked.single()))

        // The bill tool finds the same letter card and shows the card of the bill.
        answers.add("""{"payee":"Amt Beispielstadt","amount":"84.30","reference":"12345","due":"2026-12-28"}""")
        val billEvents = mutableListOf<AgentEvent>()
        assertEquals(BillTool.SHOWN, BillTool.def.run(kotlinx.serialization.json.JsonObject(emptyMap()), env(chat, billEvents)))
        val bill = billEvents.filterIsInstance<AgentEvent.Bill>().single().note.bill
        assertEquals("84.30", bill.amount)
        assertEquals("DE89370400440532013000", bill.account)
        assertTrue(PaperFind.of(env(chat, mutableListOf())) { it.length >= 300 }.isNotEmpty())
    }

    @Test fun aCardOfAnotherChatIsNeverFound() = runBlocking {
        val chat = "letter-pay-one-${System.nanoTime()}"
        val other = "letter-pay-two-${System.nanoTime()}"
        val n = scanned(chat, 1_000)
        assertEquals(PaperFind.of(env(chat, mutableListOf())) { it.length >= 300 }.size, 1)
        assertEquals(emptyList<PaperSource>(), PaperFind.of(env(other, mutableListOf())) { it.length >= 300 })
        assertEquals(LetterNote.KIND, db.dao().messagesOnce(chat).first { it.kind == LetterNote.KIND }.kind)
    }

    @Test fun aLockedHealthFolderStaysLocked() = runBlocking {
        val chat = "letter-pay-health-${System.nanoTime()}"
        scanned(chat, 1_000)
        val fdao = app.caboose.folders.FolderDesk.dao(ctx)
        val id = fdao.insert(app.caboose.folders.Folder(name = "Your health", kind = app.caboose.folders.Folder.HEALTH, state = app.caboose.folders.Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = app.caboose.folders.Folder.NONE))
        app.caboose.folders.FolderChats.mark(ctx, chat, "$id 0")
        val keyguard = ctx.getSystemService(android.app.KeyguardManager::class.java)
        org.robolectric.Shadows.shadowOf(keyguard).setIsDeviceSecure(true)
        prefs.update { it.copy(lockOn = true) }
        app.caboose.data.AppLock.forgetOpen()
        try {
            assertEquals(emptyList<PaperSource>(), PaperFind.of(env(chat, mutableListOf())) { it.length >= 300 })
        } finally {
            fdao.drop(id)
            app.caboose.data.AppLock.forgetOpen()
        }
    }

    @Test fun aCardSourceWritesAnAnswerWithTheLetter() = runBlocking {
        val chat = "letter-pay-card-${System.nanoTime()}"
        scanned(chat, 1_000)
        answers.add(said)
        val events = mutableListOf<AgentEvent>()
        assertEquals(LetterTool.SHOWN, LetterTool.def.run(kotlinx.serialization.json.JsonObject(emptyMap()), env(chat, events)))
        val again = events.filterIsInstance<AgentEvent.Letter>().single().note
        assertFalse("a card's words are not in the chat", again.here)
    }

    @Test fun aMissingPaySentenceKeepsTheLetterInsteadOfBillTakeover() = runBlocking {
        val pages = listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie die Rechnung.", "IBAN DE89 3704 0044 0532 0130 00")
        answers.add("""{"about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"2027-01-09","quote":"Bitte zahlen Sie 99,00 EUR bis 09.01.2027."}]}""")
        answers.add("""{"payee":"Amt Beispielstadt"}""")
        val made = LetterRun.paper(ctx, PaperSource(emptyList(), pages.joinToString("\n")), prefs.value, LetterRun.Place(db, dir, true)) { _, _ -> }
        assertTrue("a missing pay sentence keeps the letter", made is LetterRun.Letter)
        val n = (made as LetterRun.Letter).note
        assertEquals(LetterItem.MISSING, n.letter.todo.single().doubt)
        assertTrue("the bill rules find the account", n.pays)
    }

    @Test fun aConfirmedSumIsTheBillAmountAndAsksToCompareWithAnotherPrintedSum() = runBlocking {
        val chat = "letter-pay-confirmed-${System.nanoTime()}"
        val pages = listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt",
            "Bitte zahlen Sie 78,50 EUR bis 09.01.2027, danach 84,30 EUR.",
            "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00")
        val said = """{"sender":"Amt Beispielstadt","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"2027-01-09","quote":"Bitte zahlen Sie 78,50 EUR bis 09.01.2027, danach 84,30 EUR."}]}"""
        answers.add(said)
        val made = LetterRun.paper(ctx, PaperSource(emptyList(), pages.joinToString("\n")), prefs.value, LetterRun.Place(db, dir, true)) { _, _ -> } as LetterRun.Letter
        val asked = made.note.letter.asked.single()
        assertEquals(listOf("78.50 EUR", "84.30 EUR"), LetterSteps.options(asked))
        val cardId = db.dao().insert(made.note.row(chat, 1_000, made.path))
        val card = db.dao().message(cardId)!!
        val confirmed = made.note.right(asked, "78.50 EUR")
        db.dao().update(confirmed.on(card))
        val saved = confirmed.on(card)
        val saidOut = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val desk = BillDesk(ctx, scope, prefs, { saidOut += it }, { _, _ -> }) { BillDesk.Place(db, dir, true, null, { null }) { chat } }
        try {
            answers.add("""{"payee":"Amt Beispielstadt"}""")
            desk.pay(saved, confirmed)
            withTimeout(10_000) { while (db.dao().messagesOnce(chat).none { it.kind == BillNote.KIND }) delay(10) }
            val bill = BillNote.of(db.dao().messagesOnce(chat).first { it.kind == BillNote.KIND })!!.bill
            assertEquals("the tapped sum is the bill amount", "78.50", bill.amount)
            assertEquals(Mark.compare, bill.marks.amount)
            assertTrue("the bill asks to compare the amount", "amount" in bill.look)
        } finally { scope.cancel() }
    }

    @Test fun billReadOfALetterCardMarksTheUnconfirmedSumToCompare() = runBlocking {
        val chat = "letter-pay-card-bill-${System.nanoTime()}"
        val pages = listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt",
            "Bitte zahlen Sie die Rechnung bis 09.01.2027.",
            "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00")
        val said = """{"sender":"Amt Beispielstadt","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"2027-01-09","quote":"Bitte zahlen Sie die Rechnung bis 09.01.2027."}]}"""
        answers.add(said)
        val made = LetterRun.paper(ctx, PaperSource(emptyList(), pages.joinToString("\n")), prefs.value, LetterRun.Place(db, dir, true)) { _, _ -> } as LetterRun.Letter
        assertEquals(listOf("84.30 EUR"), LetterSteps.options(made.note.letter.asked.single()))
        db.dao().insert(made.note.row(chat, 1_000, made.path))
        answers.add("""{"payee":"Amt Beispielstadt"}""")
        val events = mutableListOf<AgentEvent>()
        assertEquals(BillTool.SHOWN, BillTool.def.run(kotlinx.serialization.json.JsonObject(emptyMap()), env(chat, events)))
        val bill = events.filterIsInstance<AgentEvent.Bill>().single().note.bill
        assertEquals("84.30", bill.amount)
        assertEquals("an unconfirmed letter sum is not sure on a bill", Mark.compare, bill.marks.amount)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun aSecondBillReadFromAnUnconfirmedBillCardKeepsTheCompareMark() = runBlocking {
        val chat = "letter-pay-card-again-${System.nanoTime()}"
        val pages = listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt",
            "Bitte zahlen Sie die Rechnung bis 09.01.2027.",
            "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00")
        val said = """{"sender":"Amt Beispielstadt","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"2027-01-09","quote":"Bitte zahlen Sie die Rechnung bis 09.01.2027."}]}"""
        answers.add(said)
        val made = LetterRun.paper(ctx, PaperSource(emptyList(), pages.joinToString("\n")), prefs.value, LetterRun.Place(db, dir, true)) { _, _ -> } as LetterRun.Letter
        db.dao().insert(made.note.row(chat, 1_000, made.path))
        answers.add("""{"payee":"Amt Beispielstadt"}""")
        val events = mutableListOf<AgentEvent>()
        assertEquals(BillTool.SHOWN, BillTool.def.run(kotlinx.serialization.json.JsonObject(emptyMap()), env(chat, events)))
        val first = events.filterIsInstance<AgentEvent.Bill>().single().note.bill
        assertEquals(Mark.compare, first.marks.amount)
        db.dao().insert(BillNote(first, matched = false).row(chat, 2_000, photo("bill_card.jpg").path))
        val source = PaperFind.of(env(chat, mutableListOf())) { false }.first()
        assertTrue("an unmatched bill card is passed on as compare", source.compare)
        assertEquals("84.30 EUR", source.confirmed)
        // The server reads the picture of the card, and then says who gets the money.
        answers.add(pages.joinToString("\n"))
        answers.add("""{"payee":"Amt Beispielstadt"}""")
        val again = readAgain(chat).bill
        assertTrue("the picture of the bill card was read", answers.isEmpty())
        assertEquals("84.30", again.amount)
        assertEquals("the unmatched compare mark stays on a new read", Mark.compare, again.marks.amount)
    }

    /** A page as a photo, with the payment code [code] on it. The chat model sees pictures from here on, and its next answer is the words of the page. */
    private fun photo(name: String, code: String? = null): File {
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[$SEEING]}"""), url = prefs.value.servers.single().url, at = System.currentTimeMillis()), keep = false)
        val page = Bitmap.createBitmap(900, 900, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        code?.let { val c = PaymentPicture.code(it, 600); Canvas(page).drawBitmap(c, 150f, 150f, null) }
        return File(dir.apply { mkdirs() }, name).apply { outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
    }

    /** What `bill_read` shows of the newest paper of the chat. */
    private suspend fun readAgain(chat: String): BillNote {
        val events = mutableListOf<AgentEvent>()
        assertEquals(BillTool.SHOWN, BillTool.def.run(kotlinx.serialization.json.JsonObject(emptyMap()), env(chat, events)))
        return events.filterIsInstance<AgentEvent.Bill>().single().note
    }

    /** The paper prints 78.50 and its code says 84.30. The person scans it, asks what else it says, confirms 78.50 there, taps Pay it and picks one of the two. */
    private fun picked(print: Boolean, then: suspend (String, BillNote) -> Unit) = runBlocking {
        val chat = "letter-pay-pick-$print-${System.nanoTime()}"
        val page = "Musterstrom GmbH\nBitte zahlen Sie 78,50 EUR.\nGesamtbetrag 78,50 EUR\nIBAN DE71 1102 2033 0123 4567 89"
        val code = BillCode.make("Musterstrom GmbH", "DE71110220330123456789", "84.30", "EUR", "RF18539007547034")!!
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO); val saidOut = mutableListOf<String>()
        val desk = BillDesk(ctx, scope, prefs, { saidOut += it }, { _, _ -> }) { BillDesk.Place(db, dir, true, null, { null }) { chat } }
        suspend fun done() = withTimeout(60_000) { scope.coroutineContext[Job]!!.children.forEach { it.join() } }
        suspend fun card(kind: String) = db.dao().messagesOnce(chat).lastOrNull { it.kind == kind } ?: throw AssertionError("no $kind card: $saidOut")
        try {
            answers.add(page)
            desk.scan(listOf(Uri.fromFile(photo("scan.jpg", code)))); done()
            assertEquals("$saidOut", "84.30", BillNote.of(card(BillNote.KIND))!!.bill.amount)

            answers.add(page)
            answers.add("""{"sender":"Musterstrom GmbH","about":"A payment is due.","items":[{"kind":"do","words":"Pay the bill","label":"pay","quote":"Bitte zahlen Sie 78,50 EUR."}]}""")
            desk.letter(card(BillNote.KIND)); done()
            val m = card(LetterNote.KIND); val n = LetterNote.of(m)!!
            val confirmed = n.right(n.letter.asked.single(), "78.50 EUR")
            db.dao().update(confirmed.on(m))

            answers.add(page)
            desk.pay(confirmed.on(m), confirmed); done()
            val open = BillNote.of(card(BillNote.KIND))!!
            assertEquals("the confirmed sum is on the card", "78.50", open.bill.amount)
            val asks = open.bill.differs.single()
            assertEquals(listOf("amount", "84.30", "78.50"), listOf(asks.field, asks.code, asks.print))

            desk.edit(card(BillNote.KIND)) { it.pick(asks, print) }; done()
            answers.add(page)
            then(chat, BillNote.of(card(BillNote.KIND))!!)
        } finally { scope.cancel() }
    }

    /** The bill, the code and the link that a bank app gets all say [sum]. */
    private fun pays(sum: String, b: Bill) {
        assertEquals("the bill", sum, b.amount)
        assertEquals("the code that is handed over", sum, BillCode.read(PaymentPicture.code(b)!!)!!.amount)
        assertEquals("the link that is handed over", sum, BillCode.read(BankApps.link(b)!!)!!.amount)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theSumOfTheCodeIsPaidWhenThePersonPicksTheCode() = picked(print = false) { chat, n ->
        pays("84.30", n.bill)
        assertEquals(Mark.code, n.bill.marks.amount)
        assertTrue("nothing is asked any more", n.ready)
        assertEquals("a second bill_read keeps it", "84.30", readAgain(chat).bill.amount)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theSumOfThePrintIsPaidWhenThePersonPicksThePrint() = picked(print = true) { chat, n ->
        pays("78.50", n.bill)
        assertTrue("nothing is asked any more", n.ready)
        val again = readAgain(chat)
        assertEquals("a second bill_read keeps it", "78.50", again.bill.amount)
        pays("84.30", again.pick(again.bill.differs.single(), print = false).bill)
    }

    @Test fun aCodeWithoutASumStaysWithTheConfirmedSum() = runBlocking {
        val upi = "upi://pay?pa=shop%40examplebank&pn=Example%20Shop&tn=Invoice%204711&cu=INR"
        val swiss = "SPC\n0200\n1\nCH5800791123000889012\nS\nMuster Krankenkasse\nMusterstrasse\n12\n3000\nBern\nCH\n\n\n\n\n\n\n\n\nCHF\n\n\n\n\n\n\n\nSCOR\nRF18539007547034\n\nEPD"
        for ((code, coin) in listOf(upi to "INR", swiss to "CHF")) {
            val chat = "letter-pay-no-sum-$coin-${System.nanoTime()}"
            val words = File(dir.apply { mkdirs() }, "letter_$coin.txt").apply { writeText(DocText.ofPages(listOf("Example Shop\nPlease pay 78.50 $coin.\nTotal 84.30 $coin")).encode()) }
            val asked = LetterItem(LetterItem.MONEY, value = "78.50 $coin", quote = "Please pay 78.50 $coin.", label = "asked", confirmed = true)
            val n = LetterNote(Letter("Example Shop", items = listOf(asked)), words = words.name, codes = listOf(code), pays = true)
            val m = db.dao().message(db.dao().insert(n.row(chat, 1_000, words.path)))!!
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                BillDesk(ctx, scope, prefs, {}, { _, _ -> }) { BillDesk.Place(db, dir, true, null, { null }) { chat } }.pay(m, n)
                withTimeout(60_000) { scope.coroutineContext[Job]!!.children.forEach { it.join() } }
            } finally { scope.cancel() }
            val b = BillNote.of(db.dao().messagesOnce(chat).last { it.kind == BillNote.KIND })!!.bill
            assertEquals("78.50", b.amount); assertEquals(coin, b.currency); assertEquals(Mark.compare, b.marks.amount)
            assertEquals("the $coin code is handed over as it is", code, PaymentPicture.code(b))
            if (coin == "INR") assertEquals(code, b.link)
        }
    }

    /** One bill pays one sum. The same sum named twice is one, and with two of them the person looks at the one that the card has. */
    @Test fun twoConfirmedSumsAskForALook() = runBlocking {
        for ((second, mark) in listOf("84.30 EUR" to Mark.adds, "25.00 EUR" to Mark.compare)) {
            val chat = "letter-pay-two-sums-$second-${System.nanoTime()}"
            val words = File(dir.apply { mkdirs() }, "letter_two.txt").apply { writeText(DocText.ofPages(listOf("Empfänger: Amt Beispielstadt\nGebühr 50,00 EUR\nBetrag 34,30 EUR\nGesamtbetrag 84,30 EUR\nIBAN DE89 3704 0044 0532 0130 00\nVerwendungszweck: K-471199")).encode()) }
            fun asked(v: String) = LetterItem(LetterItem.MONEY, value = v, quote = v, label = "asked", confirmed = true)
            val n = LetterNote(Letter("Amt Beispielstadt", items = listOf(asked("84.30 EUR"), asked(second))), words = words.name, pays = true)
            val m = db.dao().message(db.dao().insert(n.row(chat, 1_000, words.path)))!!
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                BillDesk(ctx, scope, prefs, {}, { _, _ -> }) { BillDesk.Place(db, dir, true, null, { null }) { chat } }.pay(m, n)
                withTimeout(60_000) { scope.coroutineContext[Job]!!.children.forEach { it.join() } }
            } finally { scope.cancel() }
            val b = BillNote.of(db.dao().messagesOnce(chat).last { it.kind == BillNote.KIND })!!.bill
            assertEquals(second, listOf("84.30", mark), listOf(b.amount, b.marks.amount))
        }
    }

    @Test fun aConfirmedAmountDropsTheOldPaymeLink() = runBlocking {
        val chat = "letter-pay-code-amount-${System.nanoTime()}"
        val pages = listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt",
            "Bitte zahlen Sie 78,50 EUR bis 09.01.2027, danach 84,30 EUR.",
            "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00")
        val said = """{"sender":"Amt Beispielstadt","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"2027-01-09","quote":"Bitte zahlen Sie 78,50 EUR bis 09.01.2027, danach 84,30 EUR."}]}"""
        answers.add(said)
        val made = LetterRun.paper(ctx, PaperSource(emptyList(), pages.joinToString("\n")), prefs.value, LetterRun.Place(db, dir, true)) { _, _ -> } as LetterRun.Letter
        val payme = "https://payme.sk/2/p/PME?IBAN=SK6807200002891987426353&AM=84.30&CC=EUR&DT=20280430&MSG=Invoice&CN=Alice Payee"
        val withCode = made.note.copy(codes = listOf(payme))
        val asked = withCode.letter.asked.single()
        val confirmed = withCode.right(asked, "78.50 EUR")
        val cardId = db.dao().insert(confirmed.row(chat, 1_000, made.path))
        val card = db.dao().message(cardId)!!
        val saidOut = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val desk = BillDesk(ctx, scope, prefs, { saidOut += it }, { _, _ -> }) { BillDesk.Place(db, dir, true, null, { null }) { chat } }
        try {
            desk.pay(card, confirmed)
            withTimeout(10_000) { while (db.dao().messagesOnce(chat).none { it.kind == BillNote.KIND }) delay(10) }
            val bill = BillNote.of(db.dao().messagesOnce(chat).first { it.kind == BillNote.KIND })!!.bill
            assertEquals("78.50", bill.amount)
            assertNull("the old payme link carries the other sum and goes", bill.link)
            assertNull("the code of the other sum is not kept", bill.raw)
        } finally { scope.cancel() }
    }

    @Test fun billReadOfALetterCardWithAConfirmedSumMatchingThePaperKeepsItsMark() = runBlocking {
        val chat = "letter-pay-card-confirmed-${System.nanoTime()}"
        val pages = listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt",
            "Bitte zahlen Sie die Rechnung bis 09.01.2027.",
            "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00")
        val said = """{"sender":"Amt Beispielstadt","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"2027-01-09","quote":"Bitte zahlen Sie die Rechnung bis 09.01.2027."}]}"""
        answers.add(said)
        val made = LetterRun.paper(ctx, PaperSource(emptyList(), pages.joinToString("\n")), prefs.value, LetterRun.Place(db, dir, true)) { _, _ -> } as LetterRun.Letter
        val confirmed = made.note.right(made.note.letter.asked.single(), "84.30 EUR")
        val id = db.dao().insert(confirmed.row(chat, 1_000, made.path))
        db.dao().update(confirmed.on(db.dao().message(id)!!))
        answers.add("""{"payee":"Amt Beispielstadt"}""")
        val events = mutableListOf<AgentEvent>()
        assertEquals(BillTool.SHOWN, BillTool.def.run(kotlinx.serialization.json.JsonObject(emptyMap()), env(chat, events)))
        val bill = events.filterIsInstance<AgentEvent.Bill>().single().note.bill
        assertEquals("84.30", bill.amount)
        assertEquals("a confirmed letter sum equal to the paper keeps the paper mark", Mark.adds, bill.marks.amount)
    }

    @Test fun aPayStepWithoutASumStaysALetter() = runBlocking {
        val pages = listOf("Strom Beispiel GmbH", "Bitte zahlen Sie die Rechnung.", "Gesamtbetrag 84,30", "IBAN DE89 3704 0044 0532 0130 00")
        answers.add("""{"sender":"Strom Beispiel GmbH","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","quote":"Bitte zahlen Sie die Rechnung."}]}""")
        val made = LetterRun.paper(ctx, PaperSource(emptyList(), pages.joinToString("\n")), prefs.value, LetterRun.Place(db, dir, true)) { _, _ -> }
        assertTrue("a letter with no asked sum stays a letter", made is LetterRun.Letter)
        val l = (made as LetterRun.Letter).note.letter
        assertTrue(l.asked.isEmpty() && l.todo.any { it.label == "pay" && it.open })
    }

    @Test fun aCompareLetterWithAnAccountStaysALetter() = runBlocking {
        val text = listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie 25,00 EUR Gebühr und 78,50 EUR Gesamtbetrag.", "IBAN DE89 3704 0044 0532 0130 00").joinToString("\n")
        answers.add("""{"sender":"Amt Beispielstadt","about":"A fee and a total are due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","quote":"Bitte zahlen Sie 25,00 EUR Gebühr und 78,50 EUR Gesamtbetrag."}]}""")
        answers.add("""{"payee":"Amt Beispielstadt","amount":"78.50","reference":"12345"}""")
        val made = LetterRun.paper(ctx, PaperSource(emptyList(), text), prefs.value, LetterRun.Place(db, dir, true)) { _, _ -> }
        assertTrue("a compare amount keeps the letter card", made is LetterRun.Letter)
        val l = (made as LetterRun.Letter).note.letter
        assertEquals("", l.asked.single().value)
        assertEquals(LetterItem.COMPARE, l.asked.single().doubt)
    }

    @Test fun aLockedHealthFolderKeepsItsLetterFromItsOwnChat() = runBlocking {
        val chat = "letter-pay-kept-health-${System.nanoTime()}"
        val n = scanned(chat, 1_000)
        val fdao = app.caboose.folders.FolderDesk.dao(ctx)
        val id = fdao.insert(app.caboose.folders.Folder(name = "Your health", kind = app.caboose.folders.Folder.HEALTH, state = app.caboose.folders.Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = app.caboose.folders.Folder.NONE))
        val m = db.dao().messagesOnce(chat).first { it.kind == LetterNote.KIND }
        db.dao().update(m.copy(content = kotlinx.serialization.json.Json.encodeToString(LetterNote.serializer(), n.copy(folder = id, kept = true))))
        val keyguard = ctx.getSystemService(android.app.KeyguardManager::class.java)
        org.robolectric.Shadows.shadowOf(keyguard).setIsDeviceSecure(true)
        prefs.update { it.copy(lockOn = true) }
        app.caboose.data.AppLock.forgetOpen()
        try {
            assertEquals(emptyList<PaperSource>(), PaperFind.of(env(chat, mutableListOf())) { it.length >= 300 })
        } finally {
            fdao.drop(id)
            app.caboose.data.AppLock.forgetOpen()
        }
    }

    @Test fun payItWaitsForTheUnconfirmedSumAndThenReadsTheBill() = runBlocking {
        val chat = "letter-pay-confirm-${System.nanoTime()}"
        val n = scanned(chat, 1_000)
        val card = db.dao().messagesOnce(chat).first { it.kind == LetterNote.KIND }
        val saidOut = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val desk = BillDesk(ctx, scope, prefs, { saidOut += it }, { _, _ -> }) { BillDesk.Place(db, dir, true, null, { null }) { chat } }
        try {
            desk.pay(card, n)
            assertEquals("Confirm the amount first.", saidOut.lastOrNull())
            assertEquals("no bill card before confirmation", 2, db.dao().messagesOnce(chat).size)

            val confirmed = n.right(n.letter.asked.single(), "84.30 EUR")
            val updated = confirmed.on(card)
            db.dao().update(updated)
            answers.add("""{"payee":"Amt Beispielstadt","amount":"84.30","reference":"12345"}""")
            desk.pay(updated, confirmed)
            withTimeout(10_000) {
                while (db.dao().messagesOnce(chat).none { it.kind == BillNote.KIND }) delay(10)
            }
            val bill = BillNote.of(db.dao().messagesOnce(chat).first { it.kind == BillNote.KIND })!!.bill
            assertEquals("84.30", bill.amount)
            assertTrue(confirmed.letter.asked.single().sure)
        } finally { scope.cancel() }
    }

    @Test fun twoCardsAndAPhotoShareOneNewestLimit() = runBlocking {
        val chat = "letter-pay-many-${System.nanoTime()}"
        scanned(chat, 1_000)
        val card = db.dao().messagesOnce(chat).first { it.kind == LetterNote.KIND }
        db.dao().clearMessages()
        for (i in 1..12) db.dao().insert(Message(conversationId = chat, role = "user", content = "typed paper $i", createdAt = 1_000L * i))
        db.dao().insert(card.copy(id = 0, createdAt = 13_000))
        val billFile = File(dir, "bill_photo.jpg").apply { parentFile?.mkdirs(); writeText("invented") }
        db.dao().insert(app.caboose.bills.BillNote(app.caboose.bills.Bill(payee = "Amt Beispielstadt", account = "DE89370400440532013000", amount = "84.30")).row(chat, 14_000, billFile.path))
        db.dao().insert(Message(conversationId = chat, role = "user", content = "photo words here", createdAt = 15_000))
        val all = PaperFind.of(env(chat, mutableListOf())) { it.isNotBlank() }
        assertEquals("papers and cards together stop at twelve", 12, all.size)
        assertEquals("newest is the user paper", "photo words here", all[0].words)
        assertTrue("a card's pages come next, newest first", all[1].files.isNotEmpty() || all[1].words.isNotEmpty())
        assertTrue("a card's pages come before the older user papers", all[1].words.contains("Bitte zahlen") || all[2].words.contains("Bitte zahlen"))
    }

    private companion object {
        const val SEEING = """{"id":"deepseek","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}"""
        const val DEEPSEEK = """{"id":"deepseek","owned_by":"roundhouse-alias","modality":"text","context_length":128000,"supported_parameters":["max_tokens","temperature","top_p","stop","seed","reasoning","include_reasoning"],"roundhouse":{"kind":"alias","target":{"kind":"cloud","model":"go/deepseek"},"runs":"cloud","caps":{"vision":true,"reasoning":true}}}"""
    }
}
