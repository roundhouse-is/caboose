package app.caboose.folders

import app.caboose.mail.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Trip receipts and expenses: the decision model gates receipts, Not these sticks, and only trip dates count. */
class TripReceiptsTest {
    private val zone = ZoneId.of("Europe/Lisbon")
    private val own = "mara@example.test"

    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()

    private fun full(uid: Long, from: String, name: String, subject: String, date: String, messageId: String, text: String) = Full(
        Header(uid, from, name, subject, ms(date), messageId), own,
        Parsed(emptyMap(), text, emptyList(), emptyList()),
    )

    private class Backend(private val owner: String, val items: List<Full>, private val gate: CountDownLatch? = null, private val entered: CountDownLatch? = null) : MailBackend {
        val queries = ArrayList<String>()
        override val own = owner
        override fun list(folder: String, criteria: String, limit: Int): List<Full> {
            queries += criteria
            val w = Regex("\"([^\"]*)\"").find(criteria)?.groupValues?.get(1).orEmpty()
            if (criteria.contains("receipt", ignoreCase = true)) { entered?.countDown(); gate?.await(5, TimeUnit.SECONDS) }
            return items.filter { f ->
                w.isEmpty() || (f.header.subject + "\n" + f.parsed.text + "\n" + f.header.from).contains(w, ignoreCase = true)
            }.take(limit)
        }
        override fun get(folder: String, uid: Long): Full? = items.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
        override fun replies(messageId: String): List<Header> = emptyList()
    }

    private fun work(dao: FakeFolders, backend: MailBackend, now: () -> Long = { ms("2027-03-19T12:00:00+00:00") }, decision: suspend (String, JsonObject) -> Boolean? = { _, _ -> null }) =
        FolderWork(
            dao = dao,
            accounts = { listOf(Linked("1", own, MailStore(MapKv()), null) { backend }) },
            model = { FolderModel(8_000) { _, _ -> "{}" } },
            clock = now,
            zone = zone,
            language = "English",
            receipt = decision,
        )

    /** A folder with a Lisbon train trip from 18 to 21 March 2027 and the two bookings that make it a trip. */
    private suspend fun tripFolder(dao: FakeFolders): Long {
        val id = dao.insert(Folder(name = "Lisbon trip", state = Folder.KEPT, createdAt = ms("2027-03-01T09:00:00+00:00"), checkedAt = ms("2027-03-19T08:00:00+00:00"), seenAt = ms("2027-03-19T08:00:00+00:00"), said = Folder.NONE))
        dao.insertEntries(listOf(
            FolderEntry(id = 1L, folderId = id, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Train to Lisbon", value = "2027-03-18T09:00",
                quote = "Train to Lisbon", at = ms("2027-03-01T09:00:00+00:00"),
                plan = Leg(type = Leg.TRAIN, number = "IC 12", from = Spot("London", "LON"), to = Spot("Lisbon", "LIS"), end = "2027-03-18T17:00").text),
            FolderEntry(id = 2L, folderId = id, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Train home", value = "2027-03-21T18:00",
                quote = "Train home", at = ms("2027-03-01T09:00:00+00:00"),
                plan = Leg(type = Leg.TRAIN, number = "IC 19", from = Spot("Lisbon", "LIS"), to = Spot("London", "LON"), end = "2027-03-21T23:00").text),
        ))
        return id
    }

    @Test fun doubtfulBookingsStartNoReceiptSearch() = runBlocking {
        val dao = FakeFolders()
        val id = tripFolder(dao)
        dao.updateEntries(dao.entriesOnce(id).map { it.copy(doubt = FolderEntry.COMPARE) })
        val backend = Backend(own, emptyList())
        work(dao, backend).look(id)
        assertTrue("doubtful bookings make no receipt search: ${backend.queries}", backend.queries.none { it.contains("receipt", ignoreCase = true) })
    }

    @Test fun tripExpensesOnlyCountTripDatesAndRefundsAreMoneyBackOutsideTotals() = runBlocking {
        val dao = FakeFolders()
        val id = tripFolder(dao)
        fun exp(entryId: Long, label: String, amount: String, day: String, merchant: String) = FolderEntry(
            id = entryId, folderId = id, source = FolderEntry.ADDED, kind = "money", label = label,
            words = merchant, value = amount, quote = "", at = ms("${day}T12:00:00+00:00"),
            plan = FolderExpenses.encodeInfo(ExpenseInfo(day = day, merchant = merchant)),
        )
        val state = FolderState(emptyList(), dao.entriesOnce(id) + listOf(
            exp(10, "paid", "450.30 EUR", "2027-03-18", "Hotel Miradouro"),
            exp(11, "paid", "18.50 GBP", "2027-03-19", "Gatwick Express"),
            exp(12, "paid", "49.00 EUR", "2026-11-18", "Software subscription"),
            exp(13, "refund", "72.00 EUR", "2026-11-18", "Rail refund"),
            exp(14, "refund", "15.00 EUR", "2027-03-20", "Rail refund"),
            exp(15, "paid", "12.00 EUR", "2027-03-22", "Late dinner"),
            exp(16, "paid", "5.00 EUR", "2027-03-23", "After the trip"),
        ), zone)
        val items = FolderExpenses.items(state, zone)
        assertEquals(listOf("Software subscription", "Hotel Miradouro", "Gatwick Express", "Rail refund", "Late dinner", "After the trip"), items.map { it.merchant })
        val refund = items.single { it.merchant == "Rail refund" }
        assertTrue(refund.refund)
        assertFalse("a refund is never counted", refund.counted)
        val totals = FolderExpenses.totals(items).associate { it.currency to it.total }
        assertEquals(BigDecimal("516.30"), totals["EUR"])
        assertEquals(BigDecimal("18.50"), totals["GBP"])
        val refundDay = FolderExpenses.byDay(items).single { it.day.toString() == "2027-03-20" }
        assertEquals(listOf("Rail refund"), refundDay.items.map { it.merchant })
        assertTrue("a refund is outside the day total", refundDay.totals.isEmpty())
        assertTrue(FolderExpenses.csv(items).contains("Money back (not counted)"))
    }

    /** The person types a flight paid before the trip. A mail of the same day keeps the rule of the trip days. */
    @Test fun aTypedExpenseCountsWhateverItsDayAndOneFromAMailDoesNot() = runBlocking {
        val dao = FakeFolders(); val id = tripFolder(dao)
        val mail = FolderMail(id = 900, folderId = id, account = "1", box = "all", uid = 900, sender = "billing@software.example", senderName = "Softly", subject = "Your receipt", at = ms("2026-11-18T09:00:00+00:00"), text = "Total paid: 49.00 EUR.", place = FolderMail.IN)
        val typed = work(dao, Backend(own, emptyList())) { _, _ -> false }.addTyped(id, handAdded(id, 0, "212.40 EUR", "2026-11-18", "Flight"))
        val read = handAdded(id, 901, "49.00 EUR", "2026-11-18", "Softly").copy(source = FolderEntry.MAIL, sourceId = mail.id)
        val said = handAdded(id, 902, "30.00 EUR", "2027-04-02", "Taxi Rank").copy(source = FolderEntry.SAID)
        val state = FolderState(listOf(mail), dao.entriesOnce(id) + read + said, zone)
        val items = FolderExpenses.items(state, zone)
        assertTrue("what was typed is kept", dao.entriesOnce(id).any { it.id == typed.id })
        assertEquals(listOf("Flight", "Taxi Rank"), items.map { it.merchant })
        assertEquals(BigDecimal("242.40"), FolderExpenses.totals(items).single { it.currency == "EUR" }.total)
    }

    @Test fun theExpenseFormStartsOnADayOfTheTrip() = runBlocking {
        val dao = FakeFolders(); val id = tripFolder(dao)
        val state = FolderState(emptyList(), dao.entriesOnce(id), zone); val folder = dao.one(id)!!
        val days = state.trip!!.let(FolderExpenses::tripWindow)!!; val last = days.endInclusive.minusDays(1)
        fun start(today: java.time.LocalDate) = FolderExpenses.formDay(folder, state, today)
        assertEquals("before the trip", days.start, start(days.start.minusDays(84)))
        assertEquals("on the trip", days.start.plusDays(1), start(days.start.plusDays(1)))
        assertEquals("after the trip", last, start(last.plusDays(30)))
        val none = dao.insert(Folder(name = "Laptop repair", createdAt = 1))
        assertEquals("no trip", days.start.minusDays(84), FolderExpenses.formDay(dao.one(none)!!, FolderState(emptyList(), emptyList(), zone), days.start.minusDays(84)))
    }

    /** Red while a last day before the first, as an older save or a backup may have it, made an empty range of the two and ended the app. */
    @Test fun theExpenseFormOfATripWhoseLastDayIsBeforeTheFirstStartsOnTheFirst() = runBlocking {
        val dao = FakeFolders(); val id = tripFolder(dao)
        val state = FolderState(emptyList(), dao.entriesOnce(id), zone); val first = java.time.LocalDate.parse("2027-03-18")
        val folder = dao.one(id)!!.copy(kind = Folder.TRIP, trip = TripData(from = "2027-03-18", to = "2027-03-10").text)
        assertEquals(first, FolderExpenses.formDay(folder, state, first.minusDays(30)))
        assertEquals(first, FolderExpenses.formDay(folder, state, first.plusDays(30)))
    }

    @Test fun receiptOffersNeedTheDecisionModelAndWordMatchOnlyPicksCandidates() = runBlocking {
        val taxi = full(1L, "receipts@taxis.example", "Taxis Lisboa", "Your ride receipt", "2027-03-18T21:15:00+00:00", "<taxi@rides.example>", "Thank you for riding with Taxis Lisboa on 18 March 2027.\nTotal paid: 14.20 EUR.")
        val software = full(2L, "billing@software.example", "Softly", "Your software subscription receipt", "2027-03-19T09:00:00+00:00", "<soft@software.example>", "Your monthly software plan.\nTotal paid: 49.00 EUR.")
        val all = listOf(taxi, software)

        // Without a decision model nothing is offered.
        val daoNone = FakeFolders(); val idNone = tripFolder(daoNone)
        work(daoNone, Backend(own, all)).look(idNone)
        assertTrue(FolderTold.of(daoNone.one(idNone)!!).receipts.isEmpty())

        // The word match only picks candidates; the model says no to both, so nothing is offered.
        val questions = ArrayList<String>(); val states = ArrayList<JsonObject>()
        val daoNo = FakeFolders(); val idNo = tripFolder(daoNo)
        work(daoNo, Backend(own, all)) { q, st -> questions += q; states += st; false }.look(idNo)
        assertTrue(FolderTold.of(daoNo.one(idNo)!!).receipts.isEmpty())
        assertTrue(questions.isNotEmpty() && questions.all { it == FolderRead.RECEIPT })
        assertEquals(setOf("Your ride receipt", "Your software subscription receipt"), states.map { it["mail"]!!.jsonObject["subject"]!!.jsonPrimitive.content }.toSet())
        val tripState = states.first()
        assertTrue(tripState["trip_days"]!!.toString().contains("2027-03-18"))
        assertTrue(tripState["places"]!!.toString().contains("Lisbon"))

        // The model takes the travel receipt on a trip day and leaves the software subscription out.
        val dao = FakeFolders(); val id = tripFolder(dao)
        work(dao, Backend(own, all)) { _, st -> st["mail"]!!.jsonObject["subject"]!!.jsonPrimitive.content == "Your ride receipt" }.look(id)
        val offers = FolderTold.of(dao.one(id)!!).receipts
        assertEquals(1, offers.size)
        assertEquals("Your ride receipt", offers.single().subject)
        assertEquals("14.20 EUR", offers.single().amount)
    }

    @Test fun receiptCurrencyOnLineBeforeAmountIsKept() = runBlocking {
        val chf = full(1L, "receipts@taxis.example", "Taxis Lisboa", "Your ride receipt", "2027-03-18T21:15:00+00:00", "<taxi@rides.example>",
            "Thank you for riding with Taxis Lisboa on 18 March 2027.\nCHF\n84,30")
        val dao = FakeFolders(); val id = tripFolder(dao)
        work(dao, Backend(own, listOf(chf))) { _, _ -> true }.look(id)
        val offers = FolderTold.of(dao.one(id)!!).receipts
        assertEquals(1, offers.size)
        assertEquals("84.30 CHF", offers.single().amount)
    }

    @Test fun dismissedReceiptsNeverComeBackIncludingBlankMessageIdAndDuringALook() = runBlocking {
        val noId = full(1L, "receipts@rides.example", "Rides", "Taxi receipt without id", "2027-03-18T21:15:00+00:00", "", "Taxi ride receipt.\nTotal paid: 14.20 EUR.")
        val withId = full(2L, "receipts@cafe.example", "Cafe", "Restaurant receipt", "2027-03-19T13:00:00+00:00", "<cafe@meal.example>", "Restaurant lunch receipt.\nTotal paid: 22.00 EUR.")
        val all = listOf(noId, withId)
        val dao = FakeFolders(); val id = tripFolder(dao)
        val w = work(dao, Backend(own, all)) { _, _ -> true }
        w.look(id)
        val first = FolderTold.of(dao.one(id)!!)
        assertEquals(2, first.receipts.size)
        w.dismissReceipts(id, first.receipts)
        val after = FolderTold.of(dao.one(id)!!)
        assertTrue("the card's offers are gone at once", after.receipts.isEmpty())
        assertTrue(after.notReceipts.contains("1:1"))
        w.look(id)
        assertTrue("a later look does not add them back", FolderTold.of(dao.one(id)!!).receipts.isEmpty())

        // A look that read the old offers before its search must not write them back over Not these.
        val race = full(3L, "receipts@rail.example", "Rail", "Rail receipt while looking", "2027-03-19T11:00:00+00:00", "<race@rail.example>", "Rail ticket receipt.\nTotal paid: 31.00 EUR.")
        val gate = CountDownLatch(1); val entered = CountDownLatch(1)
        val daoRace = FakeFolders(); val idRace = tripFolder(daoRace)
        val wr = work(daoRace, Backend(own, listOf(race), gate = gate, entered = entered)) { _, _ -> true }
        val job = launch(Dispatchers.Default) { wr.look(idRace) }
        assertTrue("the receipt search started", entered.await(5, TimeUnit.SECONDS))
        val pending = ReceiptOffer("1", "all", 3L, "<race@rail.example>", race.header.subject, race.header.from, race.header.fromName, race.header.dateMs)
        wr.dismissReceipts(idRace, listOf(pending))
        gate.countDown()
        job.join()
        val raceTold = FolderTold.of(daoRace.one(idRace)!!)
        assertTrue("the in-flight look does not bring it back", raceTold.receipts.isEmpty())
        assertTrue(raceTold.notReceipts.contains("<race@rail.example>"))
    }

    private fun handAdded(id: Long, entryId: Long, amount: String, day: String, merchant: String) = FolderEntry(
        id = entryId, folderId = id, source = FolderEntry.ADDED, kind = "money", label = "paid",
        words = merchant, value = amount, quote = "", at = ms("${day}T12:00:00+00:00"),
        plan = FolderExpenses.encodeInfo(ExpenseInfo(day = day, merchant = merchant, paidWith = "card ending 4417")),
    )

    private fun offer(name: String, amount: String, at: String, uid: Long = 7L) =
        ReceiptOffer("1", "all", uid, "<r$uid@rides.example>", "$name receipt", "billing@rides.example", name, ms(at), amount)

    @Test fun aReceiptThatMatchesAnExpenseInTheFolderIsNotOffered() = runBlocking {
        val dao = FakeFolders(); val id = tripFolder(dao)
        val state = FolderState(emptyList(), dao.entriesOnce(id) + listOf(
            handAdded(id, 10, "450.30 EUR", "2027-03-18", "Hotel Miradouro"),
            handAdded(id, 11, "14.20 EUR", "2027-03-18", "Cafe Aurora"),
        ), zone)
        val items = FolderExpenses.items(state, zone)
        val trip = state.trip!!
        fun covered(o: ReceiptOffer) = FolderExpenses.covered(o, items, trip, zone)
        assertTrue("same amount, currency, merchant and a trip day", covered(offer("Hotel Miradouro", "450.30 EUR", "2027-03-18T15:05:00+00:00")))
        assertTrue("case and spacing do not matter", covered(offer("HOTEL  miradouro", "450.30 EUR", "2027-03-18T15:05:00+00:00")))
        assertFalse("another amount", covered(offer("Hotel Miradouro", "450.00 EUR", "2027-03-18T15:05:00+00:00")))
        assertFalse("another currency", covered(offer("Hotel Miradouro", "450.30 GBP", "2027-03-18T15:05:00+00:00")))
        assertFalse("another merchant with the same amount", covered(offer("Taxis Lisboa", "450.30 EUR", "2027-03-18T21:15:00+00:00")))
        assertFalse("a day outside the trip", covered(offer("Hotel Miradouro", "450.30 EUR", "2027-04-18T15:05:00+00:00")))
        assertTrue("a receipt with no merchant matches on amount and currency", covered(offer("", "14.20 EUR", "2027-03-19T10:00:00+00:00")))
    }

    /** A mail with a payment of [amount], and the entry read from it. */
    private fun fromMail(id: Long, entryId: Long, amount: String, day: String, merchant: String) =
        FolderMail(id = 900 + entryId, folderId = id, account = "1", box = "all", uid = 900 + entryId, sender = "billing@rides.example", senderName = merchant, subject = "Your receipt", at = ms("${day}T19:00:00+00:00"), text = "Total paid: $amount.", place = FolderMail.IN) to
            handAdded(id, entryId, amount, day, merchant).copy(source = FolderEntry.MAIL, sourceId = 900 + entryId)

    @Test fun aTypedPaymentAndTheSameOneFromAMailCountOnceAfterThePersonSaidSo() = runBlocking {
        val dao = FakeFolders(); val id = tripFolder(dao)
        val (mail, read) = fromMail(id, 21, "24.80 EUR", "2027-03-20", "Taxi Rank Lisboa")
        val state = FolderState(listOf(mail), dao.entriesOnce(id) + handAdded(id, 20, "24.80 EUR", "2027-03-19", "Taxi Rank") + read, zone)
        fun total(items: List<FolderExpenses.ExpenseItem>) = FolderExpenses.totals(items).single().total
        val open = FolderExpenses.items(state, zone)
        assertEquals("both count until it is answered", BigDecimal("49.60"), total(open))
        val twin = FolderExpenses.twins(open, emptyMap()).single()
        assertEquals(20L to 21L, twin.typed.id to twin.read.id)

        val care = FolderCare(work(dao, Backend(own, emptyList())))
        suspend fun said() = FolderTold.of(dao.one(id)!!).movedSame
        care.samePayment(id, twin.key, true)
        val once = FolderExpenses.items(state, zone, said())
        assertEquals(BigDecimal("24.80"), total(once))
        assertEquals("the one with the mail stays", listOf(21L), once.map { it.id })
        assertEquals("Added by hand too", once.single().duplicateNote)
        assertTrue(FolderExpenses.twins(once, said()).isEmpty())

        care.samePayment(id, twin.key, false)
        val two = FolderExpenses.items(state, zone, said())
        assertEquals(BigDecimal("49.60"), total(two))
        assertTrue("it is asked once", FolderExpenses.twins(two, said()).isEmpty())

        care.samePayment(id, twin.key, null)
        assertEquals("Undo asks again", 1, FolderExpenses.twins(FolderExpenses.items(state, zone, said()), said()).size)
    }

    @Test fun twoRealPaymentsOfOneSumStayTwo() = runBlocking {
        val dao = FakeFolders(); val id = tripFolder(dao)
        val (mail, read) = fromMail(id, 22, "24.80 EUR", "2027-03-19", "Taxi Rank")
        val state = FolderState(listOf(mail), dao.entriesOnce(id) + handAdded(id, 20, "24.80 EUR", "2027-03-19", "Taxi Rank") + handAdded(id, 21, "24.80 EUR", "2027-03-19", "Taxi Rank") + read, zone)
        val same = mapOf(FolderState.pairKey(20, 22) to true, FolderState.pairKey(21, 22) to true)
        val items = FolderExpenses.items(state, zone, same)
        assertEquals("one mail stands for one typed payment", setOf(21L, 22L), items.map { it.id }.toSet())
        assertEquals(BigDecimal("49.60"), FolderExpenses.totals(items).single().total)
        assertTrue(FolderExpenses.twins(items, same).isEmpty())
    }

    @Test fun onlyALikePaymentIsAskedAbout() = runBlocking {
        val dao = FakeFolders(); val id = tripFolder(dao)
        fun asked(amount: String, day: String, merchant: String): Int {
            val (mail, read) = fromMail(id, 21, amount, day, merchant)
            val state = FolderState(listOf(mail), runBlocking { dao.entriesOnce(id) } + handAdded(id, 20, "24.80 EUR", "2027-03-18", "Taxi Rank") + read, zone)
            return FolderExpenses.twins(FolderExpenses.items(state, zone), emptyMap()).size
        }
        assertEquals(1, asked("24.80 EUR", "2027-03-21", "Taxi Rank"))
        assertEquals("another sum", 0, asked("24.90 EUR", "2027-03-18", "Taxi Rank"))
        assertEquals("another currency", 0, asked("24.80 GBP", "2027-03-18", "Taxi Rank"))
        assertEquals("another seller", 0, asked("24.80 EUR", "2027-03-18", "Cafe Aurora"))
        assertEquals("four days later", 0, asked("24.80 EUR", "2027-03-22", "Taxi Rank"))
    }

    @Test fun aLookDoesNotOfferAReceiptTheFolderAlreadyHasAsAnExpense() = runBlocking {
        val hotel = full(1L, "billing@stays.example", "Hotel Miradouro", "Hotel Miradouro receipt", "2027-03-18T15:05:00+00:00", "<stay@stays.example>", "Hotel Miradouro receipt.\nTotal paid: 450.30 EUR.")
        val taxi = full(2L, "receipts@taxis.example", "Taxis Lisboa", "Your ride receipt", "2027-03-18T21:15:00+00:00", "<taxi@rides.example>", "Taxi ride receipt.\nTotal paid: 14.20 EUR.")
        val dao = FakeFolders(); val id = tripFolder(dao)
        dao.insertEntries(listOf(handAdded(id, 10, "450.30 EUR", "2027-03-18", "Hotel Miradouro")))
        work(dao, Backend(own, listOf(hotel, taxi))) { _, _ -> true }.look(id)
        assertEquals(listOf("Your ride receipt"), FolderTold.of(dao.one(id)!!).receipts.map { it.subject })
    }
}
