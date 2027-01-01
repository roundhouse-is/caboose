package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Wave 2 UI/state, totals, reminders, full-sum reminder, refund lifecycle, lock gating,
 * and legacy compatibility tests for #452 / #487 driven by shared bills-insurer.json vectors.
 */
class BillInsurerUiStateTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val doc = json.parseToJsonElement(javaClass.getResource("/bills-insurer.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(doc.getValue("today").jsonPrimitive.content)
    private val zone = ZoneOffset.UTC

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.bool(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private fun JsonObject.num(k: String) = this[k]?.jsonPrimitive?.longOrNull ?: 0L
    private fun JsonObject.moneyMap(k: String): Map<String, Long> =
        this[k]?.jsonObject?.mapValues { it.value.jsonPrimitive.long }.orEmpty()

    private fun ms(day: LocalDate, hour: Int = 9) = day.atTime(hour, 0).toInstant(zone).toEpochMilli()

    private fun paper(id: Long, at: Long, text: String = "Bill", sender: String = "claims@insurer.example", senderName: String = "Insurer") = FolderMail(
        id = id, folderId = 1, account = "a1", box = "INBOX", uid = id,
        sender = sender, senderName = senderName, subject = "Claim $id", at = at,
        text = text, place = FolderMail.IN, readAt = at, foundAt = at,
    )

    @Test fun `uiCases match shared partial share, insurer pays all, unstated, refund, lock and legacy rules`() {
        val casesArr = doc.getValue("uiCases").jsonArray
        for (el in casesArr) {
            val o = el.jsonObject
            val id = o.str("id")
            val info = json.decodeFromJsonElement(FolderBill.Info.serializer(), o.getValue("info"))
            val want = o.getValue("expect").jsonObject
            val paid = o.str("paid").ifEmpty { null }?.let(LocalDate::parse)
            val srcId = info.shareSourceMail.takeIf { it > 0L } ?: info.refundSourceMail.takeIf { it > 0L } ?: 1L
            val mail = paper(srcId, ms(today.minusDays(2)), info.shareQuote.ifEmpty { info.refundQuote.ifEmpty { "Bill" } })
            val step = FolderEntry(
                id = 10L, folderId = 1L, kind = "step", label = FolderBill.PAY,
                who = "person", words = FolderBill.pay(info), due = info.due,
                quote = "Total", source = FolderEntry.MAIL, sourceId = mail.id,
                at = ms(today.minusDays(2)), plan = FolderBill.write(info),
            )
            val entries = mutableListOf(step)
            if (paid != null && info.paper !in BillPaper.settled) {
                entries += FolderEntry(
                    id = 11L, folderId = 1L, kind = "event", label = FolderEntry.DONE,
                    words = FolderState.did(step.words), quote = "Done",
                    source = FolderEntry.SAID, sourceId = -ms(paid, 12), at = ms(paid, 12),
                    fix = FolderEntry.MINE, fixedAt = ms(paid, 12),
                    plan = BillMail.writePaid(BillMail.PaidProof(day = "$paid", step = step.id)),
                )
            }
            val state = FolderState(listOf(mail), FolderState.settle(entries, listOf(mail), zone), zone, today = today)
            val c = BillCases.of(state, zone, today).single()

            if ("open" in want) assertEquals("$id open", want.bool("open"), c.open)
            if ("amount" in want) assertEquals("$id amount", want.str("amount"), c.amount)
            if ("sum" in want) assertEquals("$id sum", want.str("sum"), BillsPage.sum(c))
            if ("state" in want) assertEquals("$id state", want.str("state"), c.state)
            if ("line" in want) assertEquals("$id line", want.str("line"), BillsPage.line(c))
            if ("note" in want) assertEquals("$id note", want.str("note"), BillsPage.note(c, today, shut = want.bool("locked")))
            if ("need" in want) assertEquals("$id need", want.str("need"), BillsPage.need(c).orEmpty())
            if ("lamp" in want) assertEquals("$id lamp", want.str("lamp"), BillsPage.lamp(c).word)
            if ("payBy" in want) assertEquals("$id payBy", want.str("payBy"), c.payBy)
            if ("splitLine" in want) assertEquals("$id splitLine", want.str("splitLine"), BillCases.splitLine(c.info))
            if ("insurerRest" in want) assertEquals("$id insurerRest", want.str("insurerRest"), c.info.insurerRest)
            if ("inNext" in want) assertEquals("$id inNext", want.bool("inNext"), c.id in BillsPage.next(listOf(c)).map { it.id })
            if ("inNeeds" in want) assertEquals("$id inNeeds", want.bool("inNeeds"), c.id in BillsPage.needs(listOf(c)).map { it.id })
            if ("inOld" in want) assertEquals("$id inOld", want.bool("inOld"), c.id in BillsPage.old(listOf(c)).map { it.id })
            if ("hasWays" in want) assertEquals("$id hasWays", want.bool("hasWays"), BillsPage.ways(c).isNotEmpty())
            if ("asks" in want) assertEquals("$id asks", want.bool("asks"), BillsPage.asks(c))

            if (want.bool("locked")) {
                val locked = BillCases.medical(state, emptyList(), zone, today, cases = listOf(c))
                assertTrue("$id medical paper locked", mail.id in locked)
                val hidden = BillCases.hidden(c, locked.keys)
                assertTrue("$id BillCases.hidden true", hidden)
                assertEquals("$id shareQuote hidden", "", c.info.visibleShareQuote(hidden))
                assertEquals("$id refundQuote hidden", "", c.info.visibleRefundQuote(hidden))
                val spokenShut = BillsPage.spoken(c, today, shut = true)
                assertFalse("$id no diagnosis in spoken", "J06.9" in spokenShut)
                assertFalse("$id no fee code in spoken", "107" in spokenShut)
                val draft = BillMail.insurerDraft(c, "claims@insurer.example", today, locked = true)
                assertFalse("$id no diagnosis in draft", "J06.9" in draft.body)
                assertFalse("$id no fee code in draft", "107" in draft.body)
            }

            if ("remind" in want) {
                val dueDay = info.due.ifEmpty { null }?.let(LocalDate::parse) ?: today
                val remind = FolderRemind(state, FolderTold(), 0L, dueDay.atTime(9, 0).atZone(zone))
                val turnLines = remind.lines(remind.all.filter { it.kind == Nudge.Kind.Turn && it.rings && it.due(dueDay.atTime(9, 0).atZone(zone)) })
                val expectedRemind = want.str("remind")
                if (expectedRemind.isEmpty()) {
                    assertTrue("$id no payment reminder expected, got $turnLines", turnLines.isEmpty())
                } else {
                    assertEquals("$id reminder text", listOf(expectedRemind), turnLines)
                }
            }
        }
    }

    @Test fun `split bill payment card handoff and printed QR rejection use owner share only`() {
        val fullQr = "BCD\n002\n1\nSCT\n\nLantern Law\nDE89370400440532013000\nEUR1840.00\n\n\nLL-204"
        val split = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "2027-01-12",
            account = "DE89370400440532013000", number = "LL-204", reference = "LL-204",
            codes = listOf(fullQr), totalAmount = "1840.00", ownerShare = "150.00",
            ownerShareCurrency = "EUR", shareStated = true, insurerInvolved = true,
            insurerName = "ClearGuard Legal", shareQuote = "Your deductible is 150.00 EUR.",
        )
        val c = BillCases.case(1L, split, null, today)
        assertEquals("150.00", BillsPage.details(c.info).amount)
        assertEquals("EUR", BillsPage.details(c.info).currency)
        val code = BillsPage.code(c.info)!!
        assertEquals("150.00", code.amount)
        assertNull("full-sum QR must not be reused", code.raw)
        val said = BillsPage.said(c)
        assertTrue(said.rest)
        assertEquals("150.00", said.typed?.amount)
        assertNotNull(BillsPage.changed(c, "1840.00", false))
        assertNull(BillsPage.changed(c, "150.00", true))
        assertFalse(BillsPage.part(c, "200.00"))
        assertTrue(BillsPage.part(c, "50.00"))
    }

    @Test fun `totals count owner share and full cash paid while keeping insurer rest and refund waiting separate`() {
        val sc = doc.getValue("totalsScenarios").jsonArray.single().jsonObject
        val scToday = LocalDate.parse(sc.str("today"))
        val splitOpen = BillCases.case(1L, FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "2026-12-30",
            totalAmount = "1840.00", ownerShare = "150.00", ownerShareCurrency = "EUR",
            shareStated = true, insurerInvolved = true, insurerName = "ClearGuard Legal",
        ), null, scToday)
        val insurerAll = BillCases.case(2L, FolderBill.Info(
            payee = "Northgate Glass", amount = "980.00", currency = "EUR", due = "2026-12-30",
            totalAmount = "980.00", ownerShare = "0.00", ownerShareCurrency = "EUR",
            shareStated = true, insurerInvolved = true, insurerName = "Roadway Cover",
        ), null, scToday)
        val insurerAllPrevMonth = BillCases.case(6L, FolderBill.Info(
            payee = "Old Glass Co", amount = "1000.00", currency = "EUR", due = "2026-11-15",
            totalAmount = "1000.00", ownerShare = "0.00", ownerShareCurrency = "EUR",
            shareStated = true, insurerInvolved = true, insurerName = "Roadway Cover",
        ), null, scToday)
        val unstated = BillCases.case(3L, FolderBill.Info(
            payee = "ClearGuard Matter", amount = "1840.00", currency = "EUR", due = "2026-12-30",
            totalAmount = "1840.00", insurerInvolved = true, shareStated = false,
        ), null, scToday)
        val refundExpected = BillCases.case(4L, FolderBill.Info(
            payee = "Cedar Physio", amount = "420.00", currency = "EUR",
            paper = BillPaper.PAID, paid = "2026-12-28", totalAmount = "420.00",
            insurerInvolved = true, paidFull = true, cashPaid = "420.00", cashPaidCurrency = "EUR",
            refundExpected = "336.00", refundCurrency = "EUR", refundInsurer = "MediSafe Health",
            refundState = FolderBill.REFUND_EXPECTED,
        ), LocalDate.parse("2026-12-28"), scToday)
        val refundUnstated = BillCases.case(5L, FolderBill.Info(
            payee = "Cedar Physio 2", amount = "100.00", currency = "EUR",
            paper = BillPaper.PAID, paid = "2026-11-28", totalAmount = "100.00",
            insurerInvolved = true, paidFull = true, cashPaid = "100.00", cashPaidCurrency = "EUR",
            refundInsurer = "MediSafe Health", refundState = FolderBill.REFUND_UNSTATED,
        ), LocalDate.parse("2026-11-28"), scToday)

        val m = BillTotals.month(listOf(splitOpen, insurerAll, insurerAllPrevMonth, unstated, refundExpected, refundUnstated), scToday)
        assertEquals(sc.moneyMap("due"), m.due.associate { it.currency to it.cents })
        assertEquals(sc.moneyMap("settled"), m.settled.associate { it.currency to it.cents })
        assertEquals(sc.moneyMap("insurerRest"), m.insurerRest.associate { it.currency to it.cents })
        assertEquals(sc.moneyMap("refundWaiting"), m.refundWaiting.associate { it.currency to it.cents })
        assertEquals(sc.num("refundUnstated").toInt(), m.refundUnstated)
        assertTrue(unstated.id in m.check.map { it.id })
        assertTrue(BillsPage.notCounted(listOf(unstated)).isNotEmpty())
        assertTrue(RecipeParts.of(Recipes.builtin(Folder.BILLS)!!, listOf(refundExpected), scToday)!!.any { it is RecipeParts.Totals })

        val received = BillCases.case(4L, refundExpected.info.copy(refundState = FolderBill.REFUND_RECEIVED), LocalDate.parse("2026-12-28"), scToday)
        val mAfter = BillTotals.month(listOf(received), scToday)
        assertEquals(mapOf("EUR" to 42000L), mAfter.settled.associate { it.currency to it.cents })
        assertTrue(mAfter.refundWaiting.isEmpty())
    }

    @Test fun `cross currency refund never subtracts and keeps each currency separate in totals`() {
        val refundFx = BillCases.case(1L, FolderBill.Info(
            payee = "Cedar Physio", amount = "420.00", currency = "EUR",
            paper = BillPaper.PAID, paid = "2026-12-28", totalAmount = "420.00",
            insurerInvolved = true, paidFull = true, cashPaid = "420.00", cashPaidCurrency = "EUR",
            refundExpected = "336.00", refundCurrency = "CHF", refundInsurer = "MediSafe Health",
            refundState = FolderBill.REFUND_EXPECTED,
        ), LocalDate.parse("2026-12-28"), today)
        assertTrue(refundFx.info.refundCurrencyMismatch)
        val m = BillTotals.month(listOf(refundFx), today)
        assertEquals(mapOf("EUR" to 42000L), m.settled.associate { it.currency to it.cents })
        assertEquals(mapOf("CHF" to 33600L), m.refundWaiting.associate { it.currency to it.cents })
    }

    @Test fun `later full-sum reminder keeps owner debt closed and flags unexpected fees`() {
        for (el in doc.getValue("fullSumReminders").jsonArray) {
            val o = el.jsonObject
            val id = o.str("id")
            val cur = o.str("currency")
            val paidDay = LocalDate.parse(o.str("paidDay"))
            val invInfo = FolderBill.Info(
                payee = "Lantern Law", amount = o.str("wholeBill"), currency = cur,
                due = "2027-01-12", account = "DE89370400440532013000", number = "LL-204",
                totalAmount = o.str("wholeBill"), ownerShare = o.str("ownerShare"),
                ownerShareCurrency = cur, shareQuote = "Your deductible is ${o.str("ownerShare")} $cur.",
                shareSourceMail = 1L, insurerInvolved = true, shareStated = true,
                insurerName = o.str("insurerName"),
            )
            val feeLine = o.str("feeLine")
            val remInfo = FolderBill.Info(
                payee = "Lantern Law", amount = o.str("reminderAmount"), currency = cur,
                due = "2027-01-28", account = "DE89370400440532013000", number = "LL-204",
                kind = BillJoin.REMINDER, word = "Reminder 1", join = BillJoin.SAME, into = 1L, rule = 1,
                lines = if (feeLine.isEmpty()) emptyList() else listOf(BillJoin.Line("claim", "${o.str("wholeBill")} $cur"), BillJoin.Line("fee", feeLine)),
            )
            val m1 = paper(1L, ms(LocalDate.of(2026, 12, 21)), "Invoice LL-204")
            val m2 = paper(2L, ms(LocalDate.of(2027, 1, 28)), "Reminder 1 LL-204")
            val s1 = FolderEntry(id = 1L, folderId = 1L, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(invInfo), due = invInfo.due, quote = "Inv", source = FolderEntry.MAIL, sourceId = m1.id, at = m1.at, plan = FolderBill.write(invInfo))
            val byReceipt = o.bool("paidByReceipt")
            val paidEntry = if (byReceipt) {
                val recInfo = FolderBill.Info(
                    payee = "Lantern Law", amount = o.str("ownerShare"), currency = o.str("receiptCurrency").ifEmpty { cur },
                    paper = BillPaper.RECEIPT, paid = "$paidDay", number = "LL-204",
                    join = BillJoin.NEW, part = s1.id, rule = 1,
                )
                FolderEntry(id = 2L, folderId = 1L, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(recInfo), quote = "Receipt", source = FolderEntry.MAIL, sourceId = 3L, at = ms(paidDay, 12), plan = FolderBill.write(recInfo))
            } else {
                FolderEntry(id = 2L, folderId = 1L, kind = "event", label = FolderEntry.DONE, words = FolderState.did(s1.words), quote = "Done", source = FolderEntry.SAID, sourceId = -ms(paidDay, 12), at = ms(paidDay, 12), fix = FolderEntry.MINE, fixedAt = ms(paidDay, 12), plan = BillMail.writePaid(BillMail.PaidProof(day = "$paidDay", step = s1.id)))
            }
            val s2 = FolderEntry(id = 3L, folderId = 1L, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(remInfo), due = remInfo.due, quote = "Rem", source = FolderEntry.MAIL, sourceId = m2.id, at = m2.at, plan = FolderBill.write(remInfo))
            val mails = if (byReceipt) listOf(m1, paper(3L, ms(paidDay, 12), "Receipt LL-204"), m2) else listOf(m1, m2)

            val remDay = LocalDate.of(2027, 1, 29)
            val state = FolderState(mails, FolderState.settle(listOf(s1, paidEntry, s2), mails, zone), zone, today = remDay)
            val c = BillCases.of(state, zone, remDay).single()
            assertEquals("$id open", o.bool("expectOpen"), c.open)
            assertEquals("$id state", o.str("expectState"), c.state)
            assertEquals("$id lamp", o.str("expectLamp"), c.lamp.word)
            assertNotEquals("$id never red", Lamp.red, c.lamp)
            assertEquals("$id again empty", "", c.again)
            assertNotNull("$id insurerReminder present", c.insurerReminder)
            assertEquals("$id feeCents", o.num("expectFeeCents"), c.insurerReminder!!.feeCents)
            assertEquals("$id inNeeds", o.bool("expectInNeeds"), c.id in BillsPage.needs(listOf(c)).map { it.id })
            assertEquals("$id inNext", o.bool("expectInNext"), c.id in BillsPage.next(listOf(c)).map { it.id })
            assertTrue("$id no ways to pay", BillsPage.ways(c).isEmpty())

            val remind = FolderRemind(state, FolderTold(), 0L, remDay.atTime(9, 0).atZone(zone))
            val turnLines = remind.lines(remind.all.filter { it.kind == Nudge.Kind.Turn && it.rings && it.due(remDay.atTime(9, 0).atZone(zone)) })
            assertTrue("$id no payment reminder", turnLines.isEmpty())

            val draft = BillMail.insurerDraft(c, "claims@clearguard.example", remDay)
            assertTrue("$id draft mentions rest", c.insurerReminder!!.restAsked in draft.body)
            if (o.num("expectFeeCents") > 0L) assertTrue("$id draft mentions fee", c.insurerReminder!!.feeText in draft.body)
        }
    }

    @Test fun `answerShare and refundReceived persist with lossless Undo`() = runBlocking {
        val dao = FakeFolders()
        val work = FolderWork(dao, { emptyList() }, { error("no model") }, clock = { ms(today, 12) }, zone = zone)
        val fid = work.bills()
        val mailId = dao.insertMail(paper(0L, ms(today.minusDays(1)), "ClearGuard Legal reviewing claim.").copy(folderId = fid))
        val unstated = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "2027-01-12",
            totalAmount = "1840.00", insurerInvolved = true, shareStated = false,
            insurerName = "ClearGuard Legal", shareQuote = "ClearGuard Legal reviewing claim.",
        )
        val stepId = dao.insertEntries(listOf(FolderEntry(
            folderId = fid, kind = "step", label = FolderBill.PAY, who = "person",
            words = FolderBill.pay(unstated), due = unstated.due, quote = "Total",
            source = FolderEntry.MAIL, sourceId = mailId, at = ms(today.minusDays(1)),
            plan = FolderBill.write(unstated),
        ))).single()

        suspend fun cur() = FolderBill.of(dao.entriesOnce(fid).first { it.id == stepId })!!
        assertTrue(cur().unstatedShare)

        val oldPart = work.answerShare(fid, stepId, FolderBill.SHARE_PART, "150,00")!!
        assertTrue(cur().isSplitShare)
        assertEquals("150.00", cur().ownerShare)
        assertEquals(FolderBill.SHARE_PERSON, cur().shareSource)
        assertEquals("1690.00", cur().insurerRest)

        val oldNone = work.answerShare(fid, stepId, FolderBill.SHARE_NONE)!!
        assertTrue(cur().isInsurerPaysAll)
        assertEquals("0.00", cur().ownerShare)

        val oldAll = work.answerShare(fid, stepId, FolderBill.SHARE_ALL)!!
        assertTrue(cur().isAllByOwner)
        assertEquals("1840.00", cur().ownerShare)

        assertNull("over whole bill rejected", work.answerShare(fid, stepId, FolderBill.SHARE_PART, "2000.00"))

        work.undo(fid, entries = listOf(oldAll))
        assertTrue(cur().isInsurerPaysAll)
        work.undo(fid, entries = listOf(oldNone))
        assertTrue(cur().isSplitShare)
        work.undo(fid, entries = listOf(oldPart))
        assertTrue(cur().unstatedShare)

        val refund = FolderBill.Info(
            payee = "Cedar Physio", amount = "420.00", currency = "EUR",
            paper = BillPaper.PAID, paid = "2026-12-28", totalAmount = "420.00",
            insurerInvolved = true, paidFull = true, cashPaid = "420.00", cashPaidCurrency = "EUR",
            refundExpected = "336.00", refundCurrency = "EUR", refundInsurer = "MediSafe Health",
            refundState = FolderBill.REFUND_EXPECTED,
        )
        val rStep = dao.insertEntries(listOf(FolderEntry(
            folderId = fid, kind = "step", label = FolderBill.PAY, who = "person",
            words = FolderBill.pay(refund), quote = "Paid",
            source = FolderEntry.MAIL, sourceId = mailId, at = ms(today),
            plan = FolderBill.write(refund),
        ))).single()
        val oldRef = work.refundReceived(fid, rStep, received = true)!!
        val after = FolderBill.of(dao.entriesOnce(fid).first { it.id == rStep })!!
        assertEquals(FolderBill.REFUND_RECEIVED, after.refundState)
        assertEquals("$today", after.refundReceivedDay)
        work.undo(fid, entries = listOf(oldRef))
        val reverted = FolderBill.of(dao.entriesOnce(fid).first { it.id == rStep })!!
        assertEquals(FolderBill.REFUND_EXPECTED, reverted.refundState)
        assertEquals("", reverted.refundReceivedDay)
    }

    @Test fun `BillInsurer legacy keys remain omitted on re-encoding with new wave 2 fields`() {
        val legacy = json.decodeFromString(FolderBill.Info.serializer(), """{"payee":"Stromwerk","amount":"84.00","currency":"EUR"}""")
        val encoded = json.parseToJsonElement(FolderBill.write(legacy)).jsonObject
        assertFalse("shareSource" in encoded)
        assertFalse("refundReceivedDay" in encoded)
    }

    @Test fun `mismatched currency receipt and blank share do not satisfy ownerPaid`() {
        val paidDay = LocalDate.of(2026, 12, 29)
        val remDay = LocalDate.of(2027, 1, 29)
        val invInfo = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "2027-01-12",
            account = "DE89370400440532013000", number = "LL-204", totalAmount = "1840.00",
            ownerShare = "150.00", ownerShareCurrency = "EUR", shareStated = true, insurerInvolved = true,
        )
        val badCurReceipt = FolderBill.Info(
            payee = "Lantern Law", amount = "150.00", currency = "USD",
            paper = BillPaper.RECEIPT, paid = "$paidDay", number = "LL-204",
            join = BillJoin.NEW, part = 1L, rule = 1,
        )
        val remInfo = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "2027-01-28",
            account = "DE89370400440532013000", number = "LL-204",
            kind = BillJoin.REMINDER, word = "Reminder 1", join = BillJoin.SAME, into = 1L, rule = 1,
        )
        val mails = listOf(
            paper(1L, ms(LocalDate.of(2026, 12, 21)), "Inv"),
            paper(2L, ms(paidDay, 12), "USD receipt"),
            paper(3L, ms(LocalDate.of(2027, 1, 28)), "Rem"),
        )
        val s1 = FolderEntry(id = 1L, folderId = 1L, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(invInfo), due = invInfo.due, quote = "Inv", source = FolderEntry.MAIL, sourceId = 1L, at = mails[0].at, plan = FolderBill.write(invInfo))
        val rec = FolderEntry(id = 2L, folderId = 1L, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(badCurReceipt), quote = "Rec", source = FolderEntry.MAIL, sourceId = 2L, at = mails[1].at, plan = FolderBill.write(badCurReceipt))
        val s2 = FolderEntry(id = 3L, folderId = 1L, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(remInfo), due = remInfo.due, quote = "Rem", source = FolderEntry.MAIL, sourceId = 3L, at = mails[2].at, plan = FolderBill.write(remInfo))
        val state = FolderState(mails, FolderState.settle(listOf(s1, rec, s2), mails, zone), zone, today = remDay)
        val c = BillCases.of(state, zone, remDay).single()
        assertNull(c.insurerReminder)
        assertTrue(c.open)
    }

    @Test fun `unpaid split reminder preserves ownerShare and non-settled refund stays out of openSteps`() {
        val invInfo = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "2027-01-12",
            account = "DE89370400440532013000", number = "LL-204", totalAmount = "1840.00",
            ownerShare = "150.00", ownerShareCurrency = "EUR", shareQuote = "Your part is 150.00 EUR.",
            shareSourceMail = 1L, insurerInvolved = true, shareStated = true, insurerName = "ClearGuard Legal",
        )
        val remInfo = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "2027-01-20",
            account = "DE89370400440532013000", number = "LL-204",
            kind = BillJoin.REMINDER, word = "Reminder 1", join = BillJoin.SAME, into = 1L, rule = 1,
        )
        val m1 = paper(1L, ms(LocalDate.of(2026, 12, 21)), "Inv")
        val m2 = paper(2L, ms(LocalDate.of(2027, 1, 15)), "Rem")
        val s1 = FolderEntry(id = 1L, folderId = 1L, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(invInfo), due = invInfo.due, quote = "Inv", source = FolderEntry.MAIL, sourceId = 1L, at = m1.at, plan = FolderBill.write(invInfo))
        val s2 = FolderEntry(id = 2L, folderId = 1L, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(remInfo), due = remInfo.due, quote = "Rem", source = FolderEntry.MAIL, sourceId = 2L, at = m2.at, plan = FolderBill.write(remInfo))
        val remDay = LocalDate.of(2027, 1, 20)
        val state = FolderState(listOf(m1, m2), FolderState.settle(listOf(s1, s2), listOf(m1, m2), zone), zone, today = remDay)
        val open = state.openSteps.single()
        assertEquals("Pay Lantern Law, 150.00 EUR", open.words)
        assertEquals("150.00", FolderBill.of(open)!!.ownerShare)
        val remind = FolderRemind(state, FolderTold(), 0L, remDay.atTime(9, 0).atZone(zone))
        val turnLines = remind.lines(remind.all.filter { it.kind == Nudge.Kind.Turn && it.rings && it.due(remDay.atTime(9, 0).atZone(zone)) })
        assertEquals(listOf("Lantern Law, 150.00 EUR, due today"), turnLines)
        val changeLines = remind.lines(remind.all.filter { it.kind == Nudge.Kind.Change && it.rings && it.due(remDay.atTime(9, 0).atZone(zone)) })
        assertTrue(changeLines.isNotEmpty() && changeLines.all { "150.00 EUR" in it && "1,840.00" !in it })

        val refundInvoice = FolderBill.Info(
            payee = "Cedar Physio", amount = "420.00", currency = "EUR", due = "2026-12-30",
            paper = BillPaper.PAY, totalAmount = "420.00", insurerInvolved = true,
            paidFull = true, cashPaid = "420.00", cashPaidCurrency = "EUR",
            refundExpected = "336.00", refundCurrency = "EUR", refundInsurer = "MediSafe Health",
            refundState = FolderBill.REFUND_EXPECTED,
        )
        val rm = paper(1L, ms(today), "Refund bill")
        val rs = FolderEntry(id = 10L, folderId = 1L, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(refundInvoice), due = refundInvoice.due, quote = "Paid", source = FolderEntry.MAIL, sourceId = 1L, at = rm.at, plan = FolderBill.write(refundInvoice))
        val rState = FolderState(listOf(rm), listOf(rs), zone, today = today)
        assertTrue(rState.openSteps.isEmpty())
        val rRemind = FolderRemind(rState, FolderTold(), 0L, today.atTime(9, 0).atZone(zone))
        assertTrue(rRemind.all.none { it.kind == Nudge.Kind.Turn })
    }

    @Test fun `multi-paper refundReceived updates refund paper and answerShare keeps earlier evidence`() = runBlocking {
        val dao = FakeFolders()
        val work = FolderWork(dao, { emptyList() }, { error("no model") }, clock = { ms(today, 12) }, zone = zone)
        val fid = work.bills()
        val m1 = dao.insertMail(paper(0L, ms(today.minusDays(2)), "ClearGuard Legal: Your deductible is 150.00 EUR.").copy(folderId = fid))
        val m2 = dao.insertMail(paper(0L, ms(today.minusDays(1)), "Reminder LL-204").copy(folderId = fid))
        val ref1 = FolderBill.Info(
            payee = "Cedar Physio", amount = "420.00", currency = "EUR",
            paper = BillPaper.PAID, paid = "2026-12-28", number = "CP-1", totalAmount = "420.00",
            insurerInvolved = true, paidFull = true, cashPaid = "420.00", cashPaidCurrency = "EUR",
            refundExpected = "336.00", refundCurrency = "EUR", refundInsurer = "MediSafe Health",
            refundState = FolderBill.REFUND_EXPECTED,
        )
        val r1 = dao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(ref1), quote = "Paid", source = FolderEntry.MAIL, sourceId = m1, at = ms(today.minusDays(2)), plan = FolderBill.write(ref1)))).single()
        val ref2 = FolderBill.Info(payee = "Cedar Physio", amount = "420.00", currency = "EUR", number = "CP-1", kind = BillJoin.REMINDER, join = BillJoin.SAME, into = r1, rule = 1)
        val r2 = dao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(ref2), quote = "Rem", source = FolderEntry.MAIL, sourceId = m2, at = ms(today.minusDays(1)), plan = FolderBill.write(ref2)))).single()
        val oldRef = work.refundReceived(fid, r2, received = true)!!
        assertEquals(r1, oldRef.id)
        val refState = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone, today = today)
        assertEquals(FolderBill.REFUND_RECEIVED, BillCases.of(refState, zone, today).single().info.refundState)
        work.undo(fid, entries = listOf(oldRef))
        val refReverted = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone, today = today)
        assertEquals(FolderBill.REFUND_EXPECTED, BillCases.of(refReverted, zone, today).single().info.refundState)

        val split1 = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "2027-01-12", number = "LL-204",
            totalAmount = "1840.00", ownerShare = "150.00", ownerShareCurrency = "EUR",
            shareQuote = "Your deductible is 150.00 EUR.", shareSourceMail = m1,
            insurerInvolved = true, shareStated = true, insurerName = "ClearGuard Legal",
        )
        val s1 = dao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(split1), due = split1.due, quote = "Inv", source = FolderEntry.MAIL, sourceId = m1, at = ms(today.minusDays(2)), plan = FolderBill.write(split1)))).single()
        val split2 = FolderBill.Info(payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "2027-01-20", number = "LL-204", kind = BillJoin.REMINDER, join = BillJoin.SAME, into = s1, rule = 1)
        val s2 = dao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(split2), due = split2.due, quote = "Rem", source = FolderEntry.MAIL, sourceId = m2, at = ms(today.minusDays(1)), plan = FolderBill.write(split2)))).single()
        work.answerShare(fid, s2, FolderBill.SHARE_PART, "200.00")!!
        val sState = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone, today = today)
        val sc = BillCases.of(sState, zone, today).first { it.id == s2 }
        assertEquals("200.00", sc.info.ownerShare)
        assertEquals(FolderBill.SHARE_PERSON, sc.info.shareSource)
        assertEquals("Your deductible is 150.00 EUR.", sc.info.shareQuote)
        assertEquals(m1, sc.info.shareSourceMail)
        assertEquals("ClearGuard Legal", sc.info.insurerName)
    }
}
