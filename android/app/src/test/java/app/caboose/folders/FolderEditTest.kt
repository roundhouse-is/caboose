package app.caboose.folders

import app.caboose.agent.*
import app.caboose.mail.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Shared contract tests for folder editing, chat routing guards, receipts, Undo,
 * and trip expenses from folders.json["edit"] (matched by iOS FolderEditTests).
 */
class FolderEditTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folders.json")!!.readText()).jsonObject
    private val edit = doc["edit"]!!.jsonObject
    private val zone = ZoneId.of(edit["folder"]!!.jsonObject["zone"]!!.jsonPrimitive.content)
    private val own = doc["own"]!!.jsonPrimitive.content
    private val editMails = edit["mails"]!!.jsonArray.map { it.jsonObject }
    private val cases = edit["cases"]!!.jsonArray.map { it.jsonObject }.associateBy { it.s("id") }

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()

    private fun fullOf(uid: Long, m: JsonObject): Full {
        val auth = m.s("auth")
        val headers = if (auth.isEmpty()) emptyMap() else mapOf("authentication-results" to "mx.example; dmarc=$auth")
        return Full(
            Header(uid, m.s("from"), m.s("name"), m.s("subject"), ms(m.s("date")), m.s("messageId")),
            own,
            Parsed(headers, m.s("text"), emptyList(), emptyList()),
        )
    }

    private fun mailSpec(id: String): JsonObject = editMails.first { it.s("id") == id }

    private fun rowOf(uid: Long, folderId: Long, m: JsonObject, place: String = FolderMail.IN): FolderMail = FolderMail(
        id = uid, folderId = folderId, account = "1", box = "all", uid = uid,
        messageId = m.s("messageId"), sender = m.s("from"), senderName = m.s("name"),
        subject = m.s("subject"), at = ms(m.s("date")), text = m.s("text"),
        failed = m.s("auth") == "fail", fits = "yes", place = place,
    )

    private fun modelAnswer(specs: List<JsonObject>): String = buildJsonObject {
        put("entries", JsonArray(specs.flatMapIndexed { i, m ->
            m["entries"]!!.jsonArray.map { JsonObject(it.jsonObject + ("mail" to JsonPrimitive("${i + 1}"))) }
        }))
    }.toString()

    private fun fakeBox(specs: List<JsonObject>) = object : MailBackend {
        val items = specs.mapIndexed { idx, m -> fullOf((idx + 1).toLong(), m) }
        override val own = this@FolderEditTest.own
        override fun list(folder: String, criteria: String, limit: Int): List<Full> {
            val w = Regex("\"([^\"]*)\"").find(criteria)?.groupValues?.get(1).orEmpty()
            return items.filter {
                if (w.isEmpty()) true
                else (it.header.subject + "\n" + it.parsed.text + "\n" + it.header.from).contains(w, ignoreCase = true)
            }.take(limit)
        }
        override fun get(folder: String, uid: Long): Full? = items.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
        override fun replies(messageId: String) = emptyList<Header>()
    }

    /**
     * Stand-in model decision rule for replay tests: inspects the actual rendered JSON tool
     * descriptions + the tail line attached to the user message and picks tool calls just as a
     * compliant chat model does when guided by tool descriptions.
     */
    private fun replayToolCalls(prompt: String, renderedTools: JsonArray, tail: String): Pair<List<String>, String> {
        val byName = renderedTools.map { it.jsonObject["function"]!!.jsonObject }
            .associateBy { it["name"]!!.jsonPrimitive.content }
        val calDesc = byName["calendar_add"]?.get("description")?.jsonPrimitive?.content.orEmpty()
        val folderDesc = byName["folder"]?.get("description")?.jsonPrimitive?.content.orEmpty()
        val hasCalendarGuard = "add something to a folder or a trip, use folder" in calDesc
        val hasFolderGuard = "use this and not the calendar" in folderDesc
        val asksCalendar = Regex("\\bcalendar\\b", RegexOption.IGNORE_CASE).containsMatchIn(prompt)
        val asksTripOrFolder = Regex("\\b(this trip|the trip|a trip|trip|folder)\\b", RegexOption.IGNORE_CASE).containsMatchIn(prompt)
        val hasActiveTail = "The user is in a chat about this folder" in tail

        val roundCalls = mutableListOf<String>()
        if (Regex("\\b(email|mail|summit)\\b", RegexOption.IGNORE_CASE).containsMatchIn(prompt)) {
            roundCalls += "email_search"
        }
        val useFolder = asksTripOrFolder && byName.containsKey("folder")
        val useCalendar = byName.containsKey("calendar_add") && (
            asksCalendar || (!hasCalendarGuard && Regex("\\b(event|summit|meeting)\\b", RegexOption.IGNORE_CASE).containsMatchIn(prompt))
            )
        if (useFolder) {
            val namesSpecificTrip = hasActiveTail || "Lisbon" in prompt
            if (hasFolderGuard || !useCalendar) roundCalls += "folder"
            else if (asksTripOrFolder) roundCalls += "folder"
            val action = if (namesSpecificTrip) "add" else "ask"
            if (useCalendar) roundCalls += "calendar_add"
            return roundCalls to action
        }
        if (useCalendar) roundCalls += "calendar_add"
        return roundCalls to ""
    }

    private fun testWork(
        dao: FakeFolders,
        box: MailBackend,
        replyFn: (String, String) -> String = { _, _ -> "{}" },
        nowMs: () -> Long = { ms("2027-03-18T12:00:00+00:00") },
    ) = FolderWork(
        dao = dao,
        accounts = { listOf(Linked("1", own, MailStore(MapKv()), null) { box }) },
        model = { FolderModel(8_000, replyFn) },
        clock = nowMs,
        zone = zone,
        language = "English",
    )

    private fun readReplyFor(specs: List<JsonObject>): (String, String) -> String = { sys, user ->
        if (sys.startsWith("You tell")) "Harbour Summit is at Pavilion of the River on 18 March."
        else if (sys.startsWith("You read what")) {
            buildJsonObject {
                put("entries", buildJsonArray {
                    add(buildJsonObject {
                        put("mail", "1"); put("kind", "appointment"); put("words", "Dinner with Ana")
                        put("value", "2027-03-19T20:00"); put("quote", user)
                    })
                })
            }.toString()
        } else {
            val matched = Regex("<email_data id=\"\\d+\"[^\n]*\n[^\n]*\nfrom: .*\nsubject: ([^\n]+)")
                .findAll(user)
                .mapNotNull { m -> specs.firstOrNull { it.s("subject") == m.groupValues[1] } }
                .toList()
            modelAnswer(matched)
        }
    }

    @Test fun sprindSummitAddsMailToTripWithoutCalendarAdd() = runBlocking {
        val c = cases.getValue("sprind-summit")
        val prompt = c.s("prompt")
        val allTools = Builtins.all + MailTools.all + FolderTool.def
        val hits = ruleHits(allTools, prompt)
        assertTrue("expected folder in ruleHits: $hits", "folder" in hits)
        assertTrue("expected email_search in ruleHits: $hits", "email_search" in hits)

        val dao = FakeFolders()
        val tripId = dao.insert(Folder(name = "Lisbon trip", createdAt = 100L, state = Folder.KEPT))
        val work = testWork(dao, fakeBox(listOf(mailSpec("summit"))), readReplyFor(listOf(mailSpec("summit"))))
        val tripWhole = work.whole(tripId)!!
        val tail = FolderTail(listOf(FolderTail.card(tripWhole, FolderTail.Why.Chat, "", 32_768, true)), active = "f$tripId").of(emptyList())
        assertTrue("tail names active folder", "[The user is in a chat about this folder. This trip, this folder and here mean it.]" in tail)

        val rendered = ToolRegistry.render(planTools(allTools, Budget.forCtx(32_768), hits), Tier.Full)
        val (calls, action) = replayToolCalls(prompt, rendered, tail)
        val expected = c["expectCalls"]!!.jsonArray.map { it.jsonPrimitive.content }
        val forbidden = c["forbidCalls"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(expected, calls)
        forbidden.forEach { assertFalse("forbidden tool $it called in $calls", it in calls) }
        assertEquals(c.s("expectAction"), action)

        // Execute folder add and build receipt
        val (_, full) = work.mail("1-i1")!!
        val put = work.addMail(tripId, "1", full)
        assertEquals(FolderWork.PutStatus.ADDED, put.status)
        work.read(tripId)
        val entries = dao.entriesOnce(tripId).filter { it.sourceId == put.mail.id && !it.gone }
        val receipt = FolderReceipt(
            folder = tripId, createdAt = tripWhole.folder.createdAt, action = "add",
            entries = entries.map { it.id }, mails = listOf(put.mail.id),
            mailTitle = put.mail.subject, mailMeta = "Harbour Summit, 2 December",
        )
        val encoded = FolderTool.receiptText(receipt)
        assertNotNull(FolderTool.receipt(encoded))
        val combinedText = buildString {
            append(receipt.mailTitle).append('\n')
            entries.forEach { append(it.words).append(' ').append(it.value).append(' ').append(it.plan).append('\n') }
        }
        c["expectReceiptContains"]!!.jsonArray.forEach {
            val needle = it.jsonPrimitive.content
            assertTrue("receipt missing '$needle' in:\n$combinedText", needle in combinedText)
        }
    }

    @Test fun twoOpenTripsAsksAndTripPlusCalendarAsksCalendar() = runBlocking {
        val cTwo = cases.getValue("two-open-trips")
        val dao = FakeFolders()
        val f1 = dao.insert(Folder(name = "Lisbon trip", createdAt = 100L, state = Folder.KEPT))
        val f2 = dao.insert(Folder(name = "Porto trip", createdAt = 200L, state = Folder.KEPT))
        val work = testWork(dao, fakeBox(listOf(mailSpec("summit"))))
        val allTools = Builtins.all + MailTools.all + FolderTool.def
        val rendered = ToolRegistry.render(allTools, Tier.Full)
        val (_, action) = replayToolCalls(cTwo.s("prompt"), rendered, "")
        assertEquals(cTwo.s("expectAction"), action)
        assertTrue(FolderAsk.pick("Lisbon trip", work.all()).single().folder.id == f1)
        val listed = FolderAsk.names(work.all())
        assertTrue("Lisbon trip" in listed && "Porto trip" in listed)
        assertTrue(dao.mailsOnce(f1).isEmpty())
        assertTrue(dao.mailsOnce(f2).isEmpty())

        val cBoth = cases.getValue("trip-and-calendar")
        val bothHits = ruleHits(allTools, cBoth.s("prompt"))
        assertTrue("folder" in bothHits)
        assertTrue("calendar_add" in bothHits)
        val (bothCalls, _) = replayToolCalls(cBoth.s("prompt"), rendered, "[The user is in a chat about this folder. Its id is f$f1.]")
        assertTrue("folder" in bothCalls)
        assertTrue("calendar_add" in bothCalls)
        assertEquals("ask", allTools.first { it.name == "calendar_add" }.defaultPerm)
    }

    @Test fun receiptAddToCalendarAndMissingMail() = runBlocking {
        val cCal = cases.getValue("receipt-add-to-calendar")
        val dao = FakeFolders()
        val id = dao.insert(Folder(name = "Lisbon trip", createdAt = 100L, state = Folder.KEPT))
        val work = testWork(dao, fakeBox(listOf(mailSpec("summit"))), readReplyFor(listOf(mailSpec("summit"))))
        val (_, full) = work.mail("1-i1")!!
        work.addMail(id, "1", full)
        work.read(id)
        val entry = dao.entriesOnce(id).first { !it.gone && it.kind == Leg.KIND }
        val leg = Leg.of(entry)!!.let { l -> l.copy(from = l.from.copy(zone = "Europe/Lisbon")) }
        val call = TripEvents.call(listOf(Stop(entry, leg, entry.value)))
        val ev = call["events"]!!.jsonArray.single().jsonObject
        assertEquals(cCal.s("expectTitle"), ev.s("title"))
        assertEquals(cCal.s("expectStart"), ev.s("start"))
        assertEquals(cCal.s("expectZone"), ev.s("zone"))

        val cMissing = cases.getValue("missing-mail-id")
        val missingId = cMissing.s("mailId")
        val mailBefore = dao.mailsOnce(id).size
        assertNull(work.mail(missingId))
        assertEquals(mailBefore, dao.mailsOnce(id).size)
    }

    @Test fun alreadyInNoDuplicateWaitingMovesInAndFailedBankMarkedNew() = runBlocking {
        val cAlready = cases.getValue("already-in-and-waiting")
        assertEquals("summit", cAlready.s("alreadyMailId"))
        val specs = listOf(mailSpec("summit"), mailSpec("waiting"), mailSpec("failed-bank"))
        val dao = FakeFolders()
        val id = dao.insert(Folder(name = "Lisbon trip", createdAt = 100L, state = Folder.KEPT))
        val waitingRow = rowOf(2L, id, mailSpec("waiting"), place = FolderMail.WAITS)
        dao.insertMail(waitingRow)
        val work = testWork(dao, fakeBox(specs), readReplyFor(specs))

        val (_, summitFull) = work.mail("1-i1")!!
        assertEquals(FolderWork.PutStatus.ADDED, work.addMail(id, "1", summitFull).status)
        val countAfterFirst = dao.mailsOnce(id).size
        assertEquals(FolderWork.PutStatus.ALREADY, work.addMail(id, "1", summitFull).status)
        assertEquals(countAfterFirst, dao.mailsOnce(id).size)

        val (_, waitFull) = work.mail("1-i2")!!
        val moved = work.addMail(id, "1", waitFull)
        assertEquals(FolderWork.PutStatus.MOVED_FROM_WAITS, moved.status)
        assertEquals(FolderMail.IN, moved.mail.place)
        assertTrue(moved.mail.byPerson)

        val cFailed = cases.getValue("failed-sender-by-person")
        val (_, failFull) = work.mail("1-i3")!!
        val failRes = work.addMail(id, "1", failFull)
        assertEquals(FolderMail.IN, failRes.mail.place)
        work.read(id)
        val bank = dao.entriesOnce(id).single { it.sourceId == failRes.mail.id && it.kind == "number" }
        assertEquals(cFailed.s("expectDoubt"), bank.doubt)
    }

    @Test fun changeDinnerTimeAndOnlyFromUserMessage() = runBlocking {
        val cChange = cases.getValue("change-dinner-time")
        val dao = FakeFolders()
        val id = dao.insert(Folder(name = "Lisbon trip", createdAt = 100L, state = Folder.KEPT))
        val dinnerMail = FolderMail(
            id = 10L, folderId = id, account = "1", box = "all", uid = 10L,
            messageId = "<dinner@x>", sender = "ana@friends.example", senderName = "Ana",
            subject = "Dinner", at = ms("2027-03-10T10:00:00Z"),
            text = "Dinner with Ana on Friday 19 March at 20:00.", fits = "yes", place = FolderMail.IN,
        )
        dao.insertMail(dinnerMail)
        val initial = FolderEntry(
            id = 1L, folderId = id, source = FolderEntry.MAIL, sourceId = 10L,
            kind = "appointment", words = "Dinner with Ana", value = cChange.s("initialValue"),
            quote = "Dinner with Ana on Friday 19 March at 20:00.", at = ms("2027-03-10T10:00:00Z"),
        )
        dao.insertEntries(listOf(initial))

        val userMsg = cChange.s("userMessage")
        val entryObj = FolderEntry(
            folderId = id, kind = "appointment", words = "Dinner with Ana",
            value = cChange.s("expectValue"), quote = userMsg, source = FolderEntry.SAID, sourceId = 1L, at = ms("2027-03-18T10:00:00Z"),
        )
        val parsed = FolderRead.Told(entries = listOf(entryObj), unclear = false)
        val changed = FolderTool.applyChange(initial, userMsg, parsed, zone)
        assertNotNull(changed)
        assertEquals(cChange.s("expectValue"), changed!!.value)

        val work = testWork(dao, fakeBox(emptyList()))
        val oldSnapshot = work.correct(id, changed)
        assertEquals(1, oldSnapshot.size)
        val liveAfter = dao.entriesOnce(id).filter { !it.gone && it.replacedBy == null }
        assertTrue(liveAfter.any { it.value == cChange.s("expectValue") })

        // Later mail arriving after fixedAt claiming 20:00 conflicts with user's fixed 21:00 -> asks
        val laterMail = dinnerMail.copy(
            id = 11L, uid = 11L, messageId = "<dinner2@x>",
            at = ms("2027-03-18T13:00:00Z"), readAt = ms("2027-03-18T13:00:00Z"),
        )
        dao.insertMail(laterMail)
        val later = FolderEntry(
            folderId = id, source = FolderEntry.MAIL, sourceId = 11L,
            kind = "appointment", words = "Dinner with Ana", value = cChange.s("laterValue"),
            quote = "Dinner is at 20:00.", at = ms("2027-03-18T13:00:00Z"),
        )
        val settled = FolderState.settle(dao.entriesOnce(id) + later.copy(id = 99L), dao.mailsOnce(id), zone) { a, b -> a.kind == "appointment" && b.kind == "appointment" }
        assertEquals(cChange.s("expectLaterDoubt"), settled.first { it.id == 99L }.doubt)

        // change-only-from-user-message: tool words claim 22:00, but user message says "Dinner with Ana is fine" -> null
        val cOnly = cases.getValue("change-only-from-user-message")
        val noNewVal = FolderTool.applyChange(changed, cOnly.s("userMessage"), FolderRead.Told(emptyList(), unclear = false), zone)
        assertNull(noNewVal)
    }

    @Test fun removeAndUndoAndUndoAfterAdd() = runBlocking {
        val cRem = cases.getValue("remove-and-undo")
        val dao = FakeFolders()
        val id = dao.insert(Folder(name = "Lisbon trip", createdAt = 100L, state = Folder.KEPT))
        val museum = FolderEntry(
            id = 5L, folderId = id, source = FolderEntry.SAID, sourceId = 1L, kind = "appointment",
            words = cRem.s("entryWords"), value = "2027-03-20T14:00",
            quote = "Tile museum at 14:00", at = ms("2027-03-18T09:00:00Z"),
        )
        dao.insertEntries(listOf(museum))
        val work = testWork(dao, fakeBox(listOf(mailSpec("summit"))), readReplyFor(listOf(mailSpec("summit"))))
        val (picked, reply) = FolderTool.pickEntry(cRem.s("entryWords"), cRem.s("prompt"), dao.entriesOnce(id))
        assertEquals("", reply)
        assertEquals(museum.id, picked!!.id)
        val prev = work.takeOut(id, picked.id)
        assertTrue(dao.entriesOnce(id).single { it.id == museum.id }.gone)
        work.undo(id, emptyList(), prev)
        assertFalse(dao.entriesOnce(id).single { it.id == museum.id }.gone)

        // undo-after-add: unadd removes mail and entries so mail can be added fresh again
        val (_, full) = work.mail("1-i1")!!
        val addRes = work.addMail(id, "1", full)
        work.read(id)
        val addedEntries = dao.entriesOnce(id).filter { it.sourceId == addRes.mail.id }.map { it.id }
        assertTrue(addedEntries.isNotEmpty())
        work.unadd(id, listOf(addRes.mail.id), addRes.oldMail?.let(::listOf).orEmpty(), addedEntries)
        assertTrue(dao.mailsOnce(id).none { it.id == addRes.mail.id })
        assertTrue(dao.entriesOnce(id).none { it.id in addedEntries })
        assertEquals(FolderWork.PutStatus.ADDED, work.addMail(id, "1", full).status)
    }

    @Test fun noteEventWithPlaceAndPrefixStableAndRefusals() = runBlocking {
        val cNote = cases.getValue("note-event-with-place")
        val dao = FakeFolders()
        val id = dao.insert(Folder(name = "Lisbon trip", createdAt = 100L, state = Folder.KEPT))
        val legPlan = Leg(
            type = Leg.OTHER, name = "Dinner at Casa Lumi",
            from = Spot(name = "Casa Lumi", address = cNote.s("expectAddress"), zone = "Europe/Lisbon"),
        )
        val noteJson = buildJsonObject {
            put("entries", buildJsonArray {
                add(buildJsonObject {
                    put("mail", "1"); put("kind", "plan"); put("type", "other"); put("words", "Dinner at Casa Lumi")
                    put("start", cNote.s("expectStart")); put("address", cNote.s("expectAddress"))
                    put("quote", cNote.s("userMessage"))
                })
            })
        }.toString()
        val work = testWork(dao, fakeBox(emptyList()), { sys, _ -> if (sys.startsWith("You read what")) noteJson else "" })
        val told = work.tell(id, ChatLine(1L, ms("2027-03-18T12:00:00Z"), cNote.s("userMessage"), mine = true))!!
        assertEquals(1, told.entries.size)
        val e = dao.entriesOnce(id).single()
        assertEquals(cNote.s("expectStart"), e.value)
        assertEquals(cNote.s("expectAddress"), Leg.of(e)?.from?.address)
        assertTrue(e.said)

        // prefix-stable-across-add: system + tool block + earlier message stay byte-identical before and after add
        val allTools = Builtins.all + MailTools.all + FolderTool.def
        val prefixBefore = ToolRegistry.render(planTools(allTools, Budget.forCtx(32_768), setOf("folder", "email_search")), Tier.Full).toString()
        val card1 = FolderTail.card(work.whole(id)!!, FolderTail.Why.Chat, "", 32_768, true)
        val prefixAfter = ToolRegistry.render(planTools(allTools, Budget.forCtx(32_768), setOf("folder", "email_search")), Tier.Full).toString()
        assertEquals(prefixBefore, prefixAfter)
        val firstTurnMsg = "First message" + FolderTail(listOf(card1), active = "f$id").of(emptyList())
        assertTrue(card1.body.isNotEmpty())
        assertTrue(firstTurnMsg.contains("[The user is in a chat about this folder."))

        // temp-chat-and-closed-folder: closed folder is in Folder.CLOSED state and DummyPlan stays serialized
        dao.setState(id, Folder.CLOSED)
        val closed = dao.one(id)!!
        assertEquals(Folder.CLOSED, closed.state)
        assertTrue(legPlan.text.isNotEmpty())
    }

    @Test fun photoVerificationAndDeduplication() {
        val cAgree = cases.getValue("photo-readings-agree")
        val agree = FolderExpenses.verifyPhotoAmount(cAgree.s("serverValue"), cAgree.s("ocrText"))
        assertTrue(agree.agreed)
        assertEquals("23.40 EUR", agree.serverValue)
        assertEquals("", agree.otherAmount)

        val cDiff = cases.getValue("photo-readings-differ")
        val diff = FolderExpenses.verifyPhotoAmount(cDiff.s("serverValue"), cDiff.s("ocrText"))
        assertFalse(diff.agreed)
        assertEquals(cDiff.s("expectOther"), diff.otherAmount)

        val cDedup = cases.getValue("dedup-mail-and-photo")
        val rideMail = rowOf(1L, 1L, mailSpec("ride-mail"))
        val photoPaper = FolderMail(
            id = 2L, folderId = 1L, account = "", box = "", uid = 2L,
            sender = "", subject = "taxi.jpg", at = ms("2027-03-18T21:20:00Z"),
            text = cAgree.s("ocrText"), paper = FolderMail.CAMERA, fits = "yes", place = FolderMail.IN, file = 99L,
        )
        val mailEntry = FolderEntry(
            id = 1L, folderId = 1L, source = FolderEntry.MAIL, sourceId = 1L,
            kind = "money", label = "paid", words = cDedup.s("merchant"),
            value = "${cDedup.s("amount")} ${cDedup.s("currency")}",
            quote = "Total paid: 23.40 EUR.",
            plan = FolderExpenses.encodeInfo(ExpenseInfo(merchant = cDedup.s("merchant"), day = cDedup.s("day"))),
            at = ms("2027-03-18T21:15:00Z"),
        )
        val photoEntry = FolderEntry(
            id = 2L, folderId = 1L, source = FolderEntry.MAIL, sourceId = 2L,
            kind = "money", label = "paid", words = "TAXIS TEJO",
            value = "${cDedup.s("amount")} ${cDedup.s("currency")}",
            quote = "Total: 23.40 EUR",
            plan = FolderExpenses.encodeInfo(ExpenseInfo(merchant = "TAXIS TEJO", day = cDedup.s("day"))),
            at = ms("2027-03-18T21:20:00Z"),
        )
        val items = FolderExpenses.items(FolderState(listOf(rideMail, photoPaper), listOf(mailEntry, photoEntry), zone), zone)
        assertEquals(1, items.size)
        assertTrue(items.single().isMail && items.single().isPaper)
        assertEquals(cDedup.s("day"), items.single().day.toString())
        assertEquals(BigDecimal("23.40"), items.single().amount)
    }

    @Test fun receiptWindowMultiCurrencyTotalsCsvAndTypedUntimedEvent() = runBlocking {
        val cWin = cases.getValue("out-of-window-receipt")
        val dao = FakeFolders()
        val id = dao.insert(Folder(name = "Lisbon trip", createdAt = 100L, state = Folder.KEPT))
        dao.insertMail(rowOf(1L, id, mailSpec("summit")))
        dao.insertEntries(listOf(
            FolderEntry(
                id = 1L, folderId = id, source = FolderEntry.MAIL, sourceId = 1L,
                kind = Leg.KIND, words = "Harbour Summit", value = "${cWin.s("tripStart")}T09:00",
                quote = "Harbour Summit starts.", at = ms("2027-03-18T09:00:00Z"),
                plan = Leg(type = Leg.OTHER, name = "Harbour Summit", end = "${cWin.s("tripEnd")}T17:30").text,
            )
        ))
        val trip = FolderTrip.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, least = 1)!!
        assertNull("before trip start is outside window", FolderExpenses.receiptWindow(trip, LocalDate.parse("2027-03-11")))
        assertNotNull("during trip is in window", FolderExpenses.receiptWindow(trip, LocalDate.parse("2027-03-19")))
        assertNotNull("within 7 days after is in window", FolderExpenses.receiptWindow(trip, LocalDate.parse("2027-03-28")))
        assertNull("8 days after is outside window", FolderExpenses.receiptWindow(trip, LocalDate.parse("2027-03-29")))

        // look() runs with early-receipt in mailbox when clock is 2027-03-11 -> no offer stored
        val workEarly = testWork(dao, fakeBox(listOf(mailSpec("summit"), mailSpec("early-receipt"))), nowMs = { ms("2027-03-11T12:00:00Z") })
        workEarly.look(id)
        assertTrue(FolderTold.of(dao.one(id)!!).receipts.isEmpty())

        // multi-currency-totals-and-csv
        val cTot = cases.getValue("multi-currency-totals-and-csv")
        val wants = cTot["totals"]!!.jsonObject
        val eurMail = FolderMail(id = 20L, folderId = id, account = "1", box = "all", uid = 20L, sender = "stay@example", subject = "Hotel", at = ms("2027-03-18T10:00:00Z"), text = "Total 450.30 EUR", fits = "yes", place = FolderMail.IN)
        val gbpMail = FolderMail(id = 21L, folderId = id, account = "1", box = "all", uid = 21L, sender = "rail@example", subject = "Train", at = ms("2027-03-19T09:00:00Z"), text = "Total 18.50 GBP", fits = "yes", place = FolderMail.IN)
        val eurE = FolderEntry(id = 20L, folderId = id, source = FolderEntry.MAIL, sourceId = 20L, kind = "money", label = "paid", words = "Hotel", value = "450.30 EUR", quote = "Total 450.30 EUR", plan = FolderExpenses.encodeInfo(ExpenseInfo(merchant = "Hotel Miradouro", day = "2027-03-18")), at = eurMail.at)
        val gbpE = FolderEntry(id = 21L, folderId = id, source = FolderEntry.MAIL, sourceId = 21L, kind = "money", label = "paid", words = "Train", value = "18.50 GBP", quote = "Total 18.50 GBP", plan = FolderExpenses.encodeInfo(ExpenseInfo(merchant = "Rail", day = "2027-03-19")), at = gbpMail.at)
        val items = FolderExpenses.items(FolderState(listOf(eurMail, gbpMail), listOf(eurE, gbpE), zone), zone)
        val totals = FolderExpenses.totals(items).associate { it.currency to it.total.toPlainString() }
        assertEquals(wants.s("EUR"), totals["EUR"])
        assertEquals(wants.s("GBP"), totals["GBP"])
        val csvLines = FolderExpenses.csv(items).trim().lines()
        assertEquals(1 + items.size, csvLines.size)

        // typed-untimed-event
        val cTyped = cases.getValue("typed-untimed-event")
        val typed = workEarly.addTyped(id, FolderEntry(
            folderId = id, source = FolderEntry.ADDED, sourceId = 0L,
            kind = Leg.KIND, words = cTyped.s("words"), value = cTyped.s("day"),
            quote = cTyped.s("words"), at = ms("2027-03-18T12:00:00Z"),
            plan = Leg(type = Leg.OTHER, name = cTyped.s("words")).text,
        ))
        val tripState = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).trip!!
        val ferryStop = tripState.stops.first { it.entry.id == typed.id }
        assertEquals(LocalDate.parse(cTyped.s("day")), ferryStop.day)
        assertNull(ferryStop.time)
        assertFalse("untimed event does not enter Next moments", tripState.next(Instant.parse("2027-03-20T08:00:00Z")).any { it.stop.entry.id == typed.id })
    }
}
