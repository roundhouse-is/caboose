package app.caboose.shop

import app.caboose.actions.ActionKind
import app.caboose.calendar.CalendarAdd
import app.caboose.folders.FolderEntry
import app.caboose.folders.TripEvents
import app.caboose.ui.FolderWords
import java.time.LocalDate
import java.time.ZoneId
import app.caboose.actions.ActionRules
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The shared shopping vectors, read exactly as the iPhone app reads them. */
class ShopTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/shopping.json")!!.readText()).jsonObject
    private val nbsp = "\u00A0"
    private fun plain(s: String) = s.replace(nbsp, " ")

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.obj(k: String) = this[k]?.takeIf { it !is JsonNull }?.jsonObject
    private fun JsonObject.arr(k: String) = this[k]?.jsonArray.orEmpty()
    private fun JsonObject.strs(k: String) = arr(k).map { it.jsonPrimitive.content }
    private fun JsonObject.cases(k: String) = doc.getValue(k).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun JsonObject.text(k: String) = this[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    @Test fun orderReadKeepsOnlyWhatStandsInTheMail() {
        for (c in doc.cases("orderReads")) {
            val name = c.s("name")
            val got = OrderRead.accept(c.s("text"), c.s("sender"), c.s("sentAt"), c.getValue("answer").jsonObject)
            val expect = c.getValue("expect").jsonObject
            assertEquals("$name dropped", expect.strs("dropped").toSet(), got.dropped.toSet())
            assertEquals("$name doubt", expect.s("doubt"), got.doubt)
            val want = expect.arr("kept").map { it.jsonObject }
            assertEquals("$name kept size", want.size, got.entries.size)
            for (w in want) {
                val hit = got.entries.firstOrNull { e ->
                    e.kind == w.s("kind") && e.label == w.s("label") && e.value == w.s("value") &&
                        (!w.containsKey("due") || e.due == w.s("due")) &&
                        (!w.containsKey("who") || e.who == w.s("who")) &&
                        (!w.containsKey("quote") || e.quote == w.s("quote")) &&
                        (!w.containsKey("words") || e.words == w.s("words"))
                }
                val shown = got.entries.map { listOf(it.kind, it.label, it.value, it.words, it.quote, it.due, it.who) }
                assertNotNull("$name missing $w in $shown", hit)
            }
        }
    }

    @Test fun theOrderGateRejectsBookingsReadsForwardsByTheirOriginalAndNeverSellsAsAPerson() {
        for (c in doc.cases("orderGate")) {
            val name = c.s("name")
            val expect = c.getValue("expect").jsonObject
            val v = ShopGate.view(c.s("subject"), c.s("sender"), c.s("senderName"), c.s("text"))
            assertEquals("$name forwarded", expect.b("forwarded"), v.forwarded)
            assertEquals("$name sender", expect.s("sender"), v.sender)
            assertEquals("$name seller", expect.s("seller"), v.seller)
            if (expect.containsKey("shop")) {
                val shop = ShopGate.seller(c.getValue("answer").jsonObject.s("shop"), v, c.s("text"))
                assertEquals("$name shop", expect.s("shop"), shop)
                assertEquals("$name shopDomain", expect.s("shopDomain"), ShopGate.shopDomain(v, shop))
            }
            val got = OrderRead.accept(c.s("text"), v.sender, "2026-12-18T10:00", c.getValue("answer").jsonObject)
            if (expect.containsKey("paidWith")) assertEquals("$name paidWith", expect.s("paidWith"), got.entries.firstOrNull { it.kind == "money" && it.label == "paid" }?.words)
            assertEquals("$name rejected", expect.b("rejected"), got.rejected)
            assertEquals("$name delivery", expect.b("delivery"), got.delivery)
            if (got.rejected) assertTrue("$name keeps nothing", got.entries.isEmpty())
        }
    }

    @Test fun rowLineNeverShowsPayment() {
        for (c in doc.cases("orderRow")) {
            assertEquals(c.s("name"), c.getValue("expect").jsonObject.s("line"), ShopOrders.rowLine(c.s("shop"), c.s("step"), c.s("title")))
        }
    }

    @Test fun titleIsNeverTheOrderNumber() {
        for (c in doc.cases("orderTitle")) {
            val got = ShopOrders.title(c.s("item"), c.s("number"), c.s("shop"), c.s("day"))
            assertEquals(c.s("name"), c.getValue("expect").jsonObject.s("title"), got)
            assertFalse(c.s("name"), c.s("number").isNotEmpty() && got.contains(c.s("number")))
        }
    }

    @Test fun theSearchOfAllOrdersFindsEveryNameOfAnOrder() {
        for (c in doc.cases("orderSearch")) {
            val f = app.caboose.folders.Folder(name = c.s("folder"), given = c.s("given"), createdAt = 1)
            val page = ShopPage(folderId = 1, role = ShopPage.ORDER, number = c.s("number"), shop = c.s("shop"))
            assertEquals(c.s("name"), c.getValue("expect").jsonPrimitive.boolean, ShopOrders.matches(f, page, c.s("words")))
        }
    }

    @Test fun theShopOfAnOrderIsNeverThePersonsNameForIt() {
        for (c in doc.cases("orderName")) {
            val name = c.s("name"); val e = c.getValue("expect").jsonObject; val at = 1_781_000_000_000L
            val f = app.caboose.folders.Folder(name = c.s("folder"), given = c.s("given"), createdAt = at)
            val entries = listOf(
                FolderEntry(id = 1, kind = "stage", value = "ordered", quote = "", at = at),
                FolderEntry(id = 2, kind = "item", words = c.s("item"), quote = "", at = at),
                FolderEntry(id = 3, kind = "returns", label = "none", value = "0", quote = "", at = at),
            )
            val page = ShopPage(folderId = 1, role = ShopPage.ORDER)
            val row = ShopOrders.row(f, page, emptyList(), entries, waiting = false, region = "DE", today = "2026-12-24")
            assertEquals("$name title", e.s("title"), row.title)
            assertEquals("$name line", e.s("line"), row.line)
            assertEquals("$name returns", e.s("returns"), row.next)
            assertEquals("$name mail", e.s("shop").ifEmpty { "The seller" }, ShopOrderActions.facts(f.name, page, at, emptyList(), entries) { ShopText.dateMs(it) }.shop)
        }
    }

    @Test fun eachMailMarksItsPurchase() {
        for (c in doc.cases("spendMarks")) {
            assertEquals(c.s("name"), c.getValue("expect").jsonObject.s("mark"), OrderRead.mark(c.getValue("answer").jsonObject))
        }
    }

    @Test fun spendKindsFollowTheModelAndTheStructure() {
        for (c in doc.cases("spendKinds")) {
            val got = Spend.of(c.strs("marks"), c.strs("times"), c.s("expected"), c.getValue("returnDays").jsonPrimitive.int, c.s("word"))
            val e = c.getValue("expect").jsonObject
            assertEquals(c.s("name"), e.s("kind"), got.kind)
            assertEquals(c.s("name") + " why", e.s("why"), got.why)
        }
    }

    @Test fun foodNeverGetsReturnOrSteps() {
        // A purchase the model calls food stays food only without a return time; one with a return time is an order with its steps.
        assertEquals(ShopPage.FOOD, Spend.of(listOf("food"), listOf("2026-12-21T17:32"), "", 0, "").kind)
        assertEquals(ShopPage.ORDER, Spend.of(listOf("food"), listOf("2026-12-21T17:32"), "", 14, "").kind)
        // An order page's timeline never shows the marks or the route as lines of their own.
        val marks = listOf(FolderEntry(kind = Spend.KIND, value = "food", quote = "food"), FolderEntry(kind = "route", label = "to", value = "Westpark Station", quote = "Westpark Station"))
        assertTrue(OrderLines.newLines(marks).isEmpty())
    }

    @Test fun parcelNumberMakesItAnOrder() {
        val before = Spend.of(listOf("food"), listOf("2026-12-15T09:00"), "", 0, "")
        assertEquals(ShopPage.FOOD, before.kind)
        val after = Spend.of(listOf("food", OrderRead.mark(buildJsonObject { put("kind", "carrier"); put("booking", "parcel"); put("parcel", "PW 0148 2271 9935") })), listOf("2026-12-15T09:00", "2026-12-15T15:00"), "", 0, "")
        assertEquals(ShopPage.ORDER, after.kind)
        assertEquals(Spend.PARCEL, after.why)
    }

    @Test fun personsWordFollowsSender() {
        for (c in doc.cases("spendWord")) {
            val pages = c.arr("pages").map { it.jsonObject }.map { Spend.Word(it.s("sender"), it.s("kind"), it.s("by"), it.getValue("at").jsonPrimitive.long) }
            assertEquals(c.s("name"), c.getValue("expect").jsonObject.s("word"), Spend.word(pages, c.s("sender")))
        }
        // The word wins over what the model and the structure say.
        assertEquals(ShopPage.ORDER, Spend.of(listOf("food"), listOf("2026-12-21T17:32"), "", 0, "order").kind)
    }

    @Test fun foodAndRideTitles() {
        for (c in doc.cases("spendTitle")) {
            val items = c.arr("items").map { it.jsonObject }.map { FoodRides.Line(it.s("name"), it.getValue("qty").jsonPrimitive.int) }
            assertEquals(c.s("name"), c.getValue("expect").jsonObject.s("title"), FoodRides.title(c.s("kind"), items, c.s("to"), c.s("shop")))
        }
    }

    private fun spendItems(c: JsonObject) = c.arr("items").map { it.jsonObject }.map { FoodRides.Item(it.s("kind"), it.s("day"), it.getValue("cents").jsonPrimitive.long, it.s("currency")) }

    @Test fun foodAndRidesFoldIntoMonths() {
        for (c in doc.cases("spendMonths")) {
            val name = c.s("name"); val e = c.getValue("expect").jsonObject
            val got = FoodRides.months(spendItems(c), c.s("today"))
            val want = e.arr("months").map { it.jsonObject }
            assertEquals(name, want.size, got.size)
            want.zip(got).forEach { (w, g) ->
                assertEquals("$name label", w.s("label"), g.label)
                assertEquals("$name counts", w.s("counts"), g.counts)
                assertEquals("$name total", w.s("total"), plain(g.total))
            }
            val row = FoodRides.row(spendItems(c), c.s("today"))
            val wr = e.obj("row")
            if (wr == null) assertNull(name, row) else {
                assertEquals("$name row title", wr.s("title"), row?.title)
                assertEquals("$name row line", wr.s("line"), row?.line?.let(::plain))
            }
        }
    }

    @Test fun aTripLinksItsFoodAndRides() {
        for (c in doc.cases("spendTrip")) {
            assertEquals(c.s("name"), c.getValue("expect").jsonObject.text("line"), FoodRides.trip(spendItems(c), c.s("from"), c.s("to"))?.let(::plain))
        }
        for (c in doc.cases("spendMoved")) {
            assertEquals(c.s("name"), c.getValue("expect").jsonObject.s("line"), FoodRides.moved(c.getValue("n").jsonPrimitive.int))
        }
    }

    @Test fun mailsAboutOneOrderAreOneOrderAndAParcelOnlyJoins() {
        for (c in doc.cases("orderGroups")) {
            val name = c.s("name")
            val pieces = c.arr("pieces").map { it.jsonObject }.map { p ->
                OrderGroup.Piece(p.s("id"), p.s("shop"), p.s("number"), p.s("item"), p.s("day"), p.s("parcel"), p.b("delivery"), p.b("doubt"), p.s("received"))
            }
            val got = OrderGroup.group(pieces)
            val expect = c.getValue("expect").jsonObject
            val want = expect.arr("groups").map { it.jsonObject }.map { Triple(it.strs("ids"), it.s("number"), it.b("doubt")) }
            assertEquals("$name groups", want, got.groups.map { Triple(it.ids, it.number, it.doubt) })
            assertEquals("$name left", expect.strs("left"), got.left)
        }
    }

    @Test fun theFindQuestionNamesTheOnlyMailboxAndNeedsOneOn() {
        val find = doc.getValue("findAsk").jsonObject
        for (c in find.getValue("titles").jsonArray.map { it.jsonObject }) assertEquals(c.toString(), c.s("title"), FindAsk.title(c.text("one"), c.b("orders")))
        for (c in find.getValue("ready").jsonArray.map { it.jsonObject }) assertEquals(c.toString(), c.b("ready"), FindAsk.ready(c.b("one"), c.strs("working"), c.strs("chosen").toSet()))
    }

    @Test fun theFoundOrdersCardCountsItsRowsAndTicksOnlyTheSureOnes() {
        for (c in doc.cases("findCard")) {
            val rows = c.arr("rows").map { it.jsonObject }.map { FindCard.Row(it.s("id"), it.b("doubt")) }
            val expect = c.getValue("expect").jsonObject
            assertEquals(c.s("name"), expect.s("heading"), FindCard.heading(rows))
            assertEquals(c.s("name"), expect.strs("ticked").toSet(), FindCard.ticked(rows))
            assertEquals(c.s("name"), expect.s("keep"), FindCard.keepLabel(FindCard.ticked(rows).size))
        }
    }

    @Test fun orderReadKeepsInvoiceAndActOnlyWhenChecked() {
        for (c in doc.cases("orderReads2")) {
            val name = c.s("name")
            val got = OrderRead.accept(c.s("text"), c.s("sender"), c.s("sentAt"), c.getValue("answer").jsonObject, carrierChecked = c.b("carrierChecked"))
            val expect = c.getValue("expect").jsonObject
            assertEquals("$name dropped", expect.strs("dropped").toSet(), got.dropped.toSet())
            assertEquals("$name doubt", expect.s("doubt"), got.doubt)
            val want = expect.arr("kept").map { it.jsonObject }
            assertEquals("$name kept size", want.size, got.entries.size)
            for (w in want) {
                val hit = got.entries.firstOrNull { e ->
                    e.kind == w.s("kind") && e.label == w.s("label") && e.value == w.s("value") &&
                        (!w.containsKey("due") || e.due == w.s("due")) &&
                        (!w.containsKey("who") || e.who == w.s("who")) &&
                        (!w.containsKey("quote") || e.quote == w.s("quote")) &&
                        (!w.containsKey("words") || e.words == w.s("words")) &&
                        e.doubt == expect.s("doubt")
                }
                val shown = got.entries.map { listOf(it.kind, it.label, it.value, it.words, it.quote, it.due, it.who, it.doubt) }
                assertNotNull("$name missing $w in $shown", hit)
            }
        }
    }

    @Test fun stepNeverGoesBackAndTerminalStepsEndTheList() {
        for (c in doc.cases("steps")) {
            val name = c.s("name")
            val stages = c.arr("stages").map { it.jsonObject }.map { o ->
                OrderStep.Stage(o.s("step"), o.s("at"), o.s("from"), o.s("words"), o.s("amount"))
            }
            val got = OrderStep.of(stages, c.text("receivedAt"), c.s("shop"), c.s("carrier"))
            val e = c.getValue("expect").jsonObject
            assertEquals("$name step", e.s("step"), got.step)
            assertEquals("$name label", e.s("label"), plain(got.label))
            assertEquals("$name reached", e.strs("reached"), got.reached)
            if (e.containsKey("words")) assertEquals("$name words", e.s("words"), got.words)
            if (e.containsKey("line")) assertEquals("$name line", e.s("line"), got.line)
            if (e.containsKey("furthest")) assertEquals("$name furthest", e.s("furthest"), got.furthest)
        }
    }

    @Test fun anOrderThatIsOverHasNoNextSteps() {
        val states = OrderStep.stepStates(listOf("ordered"))
        assertTrue(OrderStep.nextLine(states, "ordered").startsWith("Next: paid"))
        for (now in listOf("received", "cancelled", "return_sent", "refunded")) assertEquals(now, "", OrderStep.nextLine(states, now))
    }

    @Test fun stepStatesDistinguishReachedNoMailAndNotYet() {
        val delivered = OrderStep.stepStates(listOf("ordered", "delivered"))
        assertEquals(OrderStep.six, delivered.map { it.first })
        assertEquals(listOf(OrderStep.StepState.REACHED, OrderStep.StepState.NO_MAIL, OrderStep.StepState.NO_MAIL, OrderStep.StepState.NO_MAIL, OrderStep.StepState.NO_MAIL, OrderStep.StepState.REACHED), delivered.map { it.second })

        val packed = OrderStep.stepStates(listOf("ordered", "packed"))
        assertEquals(listOf(OrderStep.StepState.REACHED, OrderStep.StepState.NO_MAIL, OrderStep.StepState.REACHED, OrderStep.StepState.NOT_YET, OrderStep.StepState.NOT_YET, OrderStep.StepState.NOT_YET), packed.map { it.second })

        val ordered = OrderStep.stepStates(listOf("ordered"))
        assertEquals(listOf(OrderStep.StepState.REACHED, OrderStep.StepState.NOT_YET, OrderStep.StepState.NOT_YET, OrderStep.StepState.NOT_YET, OrderStep.StepState.NOT_YET, OrderStep.StepState.NOT_YET), ordered.map { it.second })

        val empty = OrderStep.stepStates(emptyList())
        assertEquals(List(6) { OrderStep.StepState.NOT_YET }, empty.map { it.second })

        val onlyDelivered = OrderStep.stepStates(listOf("delivered"))
        assertEquals(List(5) { OrderStep.StepState.NO_MAIL } + OrderStep.StepState.REACHED, onlyDelivered.map { it.second })
    }

    @Test fun moneyKeepsAmountAndCurrencyTogether() {
        assertEquals("90${nbsp}€", ShopText.money(9000))
        assertEquals("84.90${nbsp}€", ShopText.money(8490))
        assertEquals("554.90${nbsp}€", ShopText.money("554.90 EUR"))
        assertEquals("59.90${nbsp}\$", ShopText.money("59.90 USD"))
        val refund = OrderStep.of(listOf(OrderStep.Stage("refunded", "2027-01-07T09:00", "shop", "Refunded", "554.90 EUR")), null, "Voltwerk", "")
        assertTrue(refund.label.contains("554.90${nbsp}€"))
    }

    @Test fun aParcelThatWaitsNamesNoMissingCarrierOrDay() {
        for (c in doc.cases("missing")) {
            val here = c["here"]?.jsonPrimitive?.booleanOrNull == true
            assertEquals(c.s("name"), c.s("carrier") to c.s("day"), OrderWords.noCarrier(c.s("shop"), here) to OrderWords.noDay(here))
        }
    }

    @Test fun orderWordsSayWhereItStandsInTwoSentences() {
        for (c in doc.cases("words")) {
            val name = c.s("name")
            val exp = c.obj("expected")?.let { OrderWords.Expected(it.s("from"), it.s("to"), it.s("by")) }
            val got = OrderWords.of(c.s("shop"), c.s("carrier"), c.s("step"), c.text("stageAt"), exp, c.text("arrived"), c.text("lastReturnDay"), c["here"] != null)
            assertEquals(name, c.s("expect"), got)
        }
    }

    @Test fun anOrderNumberIsAnIdNeverAProductTitle() {
        for (c in doc.cases("orderIds")) assertEquals(c.s("value"), c.b("expect"), OrderRead.isId(c.s("value")))
    }

    @Test fun aTypedParcelNumberGuessesItsCarrierOnlyWhenOneFormatFits() {
        for (c in doc.cases("carrierGuess")) assertEquals(c.s("number"), c.s("expect"), app.caboose.mail.Tracking.guess(c.s("number")))
    }

    @Test fun pricesReadTheEuropeanThousandsMark() {
        for (c in doc.cases("prices")) assertEquals(c.s("amount"), c.getValue("expect").jsonPrimitive.long, ShopText.cents(c.s("amount")))
    }

    @Test fun anItemPriceIsWrittenTheWayThePhoneWritesMoney() {
        assertEquals("1.350 €", plain(ShopText.localMoney("1.350,00 €", java.util.Locale.GERMANY)))
        assertEquals("1.344,50 €", plain(ShopText.localMoney("1.344,50 €", java.util.Locale.GERMANY)))
        assertEquals("€1,350", ShopText.localMoney("1.350 €", java.util.Locale.US))
        assertEquals("$6.19", ShopText.localMoney("6.19 USD", java.util.Locale.US))
        assertEquals("on request", ShopText.localMoney("on request", java.util.Locale.US))
    }

    @Test fun trackLinkUsesOwnMailLinkOrTheCarrierTableOnly() {
        for (c in doc.cases("track")) {
            val name = c.s("name")
            val got = TrackLink.of(c.strs("links"), c.strs("senderDomains"), c.s("carrier"), c.s("parcel"), c.s("order"))
            val e = c.getValue("expect").jsonObject
            assertEquals("$name url", e.s("url"), got.url)
            assertEquals("$name source", e.s("source"), got.source)
        }
    }

    @Test fun returnDayCountsFromDeliveryOrTheLawWhenNothingIsStated() {
        for (c in doc.cases("returns")) {
            val name = c.s("name")
            val r = c.obj("returns")?.let { ReturnDay.Returns((it["days"] as? JsonPrimitive)?.intOrNull ?: 0, it.s("from"), it.b("none")) }
            val got = ReturnDay.of(r, c.text("ordered"), c.text("arrived"), c.s("region"), c.s("today"), c.b("keeping"), c.s("shop"))
            val e = c.getValue("expect").jsonObject
            assertEquals("$name lastDay", e.s("lastDay"), got.lastDay)
            assertEquals("$name source", e.s("source"), got.source)
            assertEquals("$name line", e.s("line"), got.line)
            assertEquals("$name row", e.b("row"), got.row)
        }
    }

    @Test fun deliveredOrderNeverOffersTrack() {
        assertTrue(OrderTrack.offered("packed", false))
        assertTrue(OrderTrack.offered("out", false))
        assertFalse(OrderTrack.offered("delivered", false))
        assertFalse(OrderTrack.offered("received", false))
        assertFalse(OrderTrack.offered("packed", true))
        for (end in listOf("failed", "cancelled", "return_sent", "refunded")) assertFalse(end, OrderTrack.offered(end, false))
    }

    @Test fun iHaveItStaysOnADeliveredOrderUntilItIsMarked() {
        assertTrue("delivered, not marked", OrderTrack.haveIt(0L, receipt = false))
        assertFalse("marked received", OrderTrack.haveIt(1_700_000_000_000L, receipt = false))
        assertFalse("a receipt", OrderTrack.haveIt(0L, receipt = true))
    }

    @Test fun orderTimelineKeepsOnlyNewLinesWithPlainLabels() {
        val at = 10L
        val stage = FolderEntry(kind = "stage", value = "packed", quote = "Packed and ready for dispatch", at = at)
        val expect = FolderEntry(kind = "expect", value = "2026-12-21", due = "2026-12-23", quote = "Expected", at = at)
        val returns = FolderEntry(kind = "returns", label = "delivery", value = "30", quote = "30 days", at = at)
        val item = FolderEntry(kind = "item", label = "1", words = "Halden Arc 7700 16 GB", value = "549.00 EUR", quote = "", at = at)
        val money = FolderEntry(kind = "money", label = "paid", words = "card ending 4417", value = "554.90 EUR", quote = "", at = at)
        val invoice = FolderEntry(kind = "invoice", label = "link", value = "https://voltwerk.example/invoice/VW-418833", quote = "", at = at)
        val act = FolderEntry(kind = "act", value = "customs", due = "2026-12-24", words = "Please pay customs by Thu 24 Dec.", quote = "", at = at)
        val event = FolderEntry(kind = "event", words = "You said it did not come, Thu 24 Dec", quote = "", at = at)
        val number = FolderEntry(kind = "number", label = "order", value = "VW-418833", quote = "", at = at)
        val all = listOf(stage, expect, returns, item, money, invoice, act, event, number)
        assertEquals(listOf(act, event), OrderLines.newLines(all))
        assertEquals("Step", FolderWords.label(stage))
        assertEquals("Expected", FolderWords.label(expect))
        assertEquals("Return", FolderWords.label(returns))
        assertEquals("Item", FolderWords.label(item.copy(words = "")))
        assertEquals("Paid", FolderWords.label(money.copy(words = "")))
        assertEquals("Invoice", FolderWords.label(invoice))
        assertEquals("The carrier asks", FolderWords.label(act.copy(words = "")))
        assertEquals("Packed", FolderWords.value(stage))
        assertTrue(FolderWords.value(expect).contains("Mon 21"))
        assertFalse(FolderWords.value(expect).contains("2026-12-21"))
        assertEquals("30 days after delivery", FolderWords.value(returns))
        assertEquals("None", FolderWords.value(returns.copy(label = "none", value = "0")))
        assertEquals("By Mon 21 Dec", FolderWords.value(act.copy(due = "2026-12-21")))
    }

    @Test fun orderCalendarMakesOneAllDayEventAcrossEveryExpectedDay() {
        val expected = FolderEntry(kind = "expect", value = "2026-12-21", due = "2026-12-23", quote = "")
        val stops = OrderCalendar.stops("Voltwerk", expected)
        assertEquals(1, stops.size)
        val call = TripEvents.call(stops)
        val event = call["events"]!!.jsonArray.single().jsonObject
        assertEquals("Parcel from Voltwerk", event.getValue("title").jsonPrimitive.content)
        assertEquals("2026-12-21", event.getValue("start").jsonPrimitive.content)
        assertEquals("2026-12-23", event.getValue("end").jsonPrimitive.content)
        val berlin = ZoneId.of("Europe/Berlin")
        val planned = CalendarAdd.events(call, berlin).single()
        assertTrue(planned.allDay)
        assertEquals(LocalDate.parse("2026-12-21"), planned.first)
        assertEquals(LocalDate.parse("2026-12-23"), planned.last)
        assertTrue(CalendarAdd.time(planned, berlin).contains("all day"))
        val one = TripEvents.call(OrderCalendar.stops("Voltwerk", expected.copy(due = "2026-12-21")))["events"]!!.jsonArray.single().jsonObject
        assertFalse(one.containsKey("end"))
        assertTrue(OrderCalendar.stops("Voltwerk", null).isEmpty())
    }

    @Test fun receivedOrderClearsDidNotCome() {
        val notCome = FolderEntry(kind = "event", words = "You said it did not come, Thu 24 Dec", quote = "", source = FolderEntry.SAID, sourceId = -1L, at = 10L)
        val fromMail = FolderEntry(kind = "event", words = "You said it did not come", quote = "", source = FolderEntry.MAIL, sourceId = 2L, at = 10L)
        val other = FolderEntry(kind = "event", words = "Left with neighbour", quote = "", source = FolderEntry.SAID, sourceId = -2L, at = 11L)
        assertTrue(OrderReceived.didNotCome(notCome))
        assertFalse(OrderReceived.didNotCome(fromMail))
        assertFalse(OrderReceived.didNotCome(other))
        assertEquals(listOf(fromMail, other), OrderReceived.without(listOf(notCome, fromMail, other)))
    }

    @Test fun orderMailDraftWritesTheMailByCode() {
        for (c in doc.cases("mailDrafts")) {
            val name = c.s("name")
            val f = c.getValue("facts").jsonObject
            val facts = OrderMailDraft.Facts(
                shop = f.s("shop"), orderNumber = f.s("orderNumber"), orderedDay = f.s("orderedDay"),
                expectedFrom = f.s("expectedFrom"), expectedTo = f.s("expectedTo"),
                carrier = f.s("carrier"), parcel = f.s("parcel"), deliveredDay = f.s("deliveredDay"),
                replyTo = f.s("replyTo"), sender = f.s("sender"),
            )
            val got = OrderMailDraft.of(facts, c.s("kind"))
            val e = c.getValue("expect").jsonObject
            assertEquals("$name to", e.s("to"), got.to)
            assertEquals("$name subject", e.s("subject"), got.subject)
            assertEquals("$name body", e.s("body"), got.body)
            assertEquals("$name note", e.s("note"), got.note)
        }
    }

    @Test fun orderLateShowsTheDayAfterTheExpectedDayWithoutAMail() {
        for (c in doc.cases("lates")) {
            val name = c.s("name")
            val stages = c.arr("stages").map { it.jsonObject }.map { o ->
                OrderStep.Stage(o.s("step"), o.s("at"), o.s("from"), o.s("words"), o.s("amount"))
            }
            val got = OrderLate.of(c.s("shop"), c.text("expectedFrom"), c.text("expectedTo"), stages, c.text("receivedAt"), c.text("lateAt"), c.s("today"))
            val e = c.getValue("expect").jsonObject
            assertEquals("$name row", e.b("row"), got.row)
            assertEquals("$name dueDay", e.s("dueDay"), got.dueDay)
            assertEquals("$name line", e.s("line"), got.line)
        }
    }

    @Test fun aReceiptWithoutThePapersWordIsNotMarkedReceived() {
        val text = "Kornhaus GmbH\nInvoice\n18 December 2026\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n"
        val answer = buildJsonObject {
            put("shop", "Kornhaus"); put("day", "2026-12-18")
            putJsonArray("items") { add(buildJsonObject { put("name", "Desk lamp"); put("qty", 1); put("amount", "24.90 EUR") }) }
            put("total", "24.90 EUR"); put("method", "")
        }
        val got = ReceiptRead.accept(text, answer, folderId = 1, sourceId = 2, at = 0)
        assertTrue("an invoice is no receipt yet", got.entries.none { it.kind == "stage" && it.value == "received" })
    }

    @Test fun aReceiptWithAnOrderNumberKeepsThatNumber() {
        val text = "Voltwerk GmbH\nInvoice VW-418833\n18 December 2026\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n"
        val answer = buildJsonObject {
            put("shop", "Voltwerk"); put("day", "2026-12-18"); put("order", "VW-418833")
            putJsonArray("items") { add(buildJsonObject { put("name", "Desk lamp"); put("qty", 1); put("amount", "24.90 EUR") }) }
            put("total", "24.90 EUR"); put("method", ""); put("received", false)
        }
        val got = ReceiptRead.accept(text, answer, folderId = 1, sourceId = 2, at = 0)
        assertTrue("the invoice's order number joins its order", got.entries.any { it.kind == "number" && it.label == "order" && it.value == "VW-418833" })
    }

    @Test fun aReceiptYesMustStandInThePapersWords() {
        val text = "Voltwerk GmbH\nInvoice\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n"
        val bad = buildJsonObject {
            put("shop", "Voltwerk"); put("received", true); put("receivedWords", "Goods handed over")
            putJsonArray("items") { add(buildJsonObject { put("name", "Desk lamp"); put("qty", 1); put("amount", "24.90 EUR") }) }
            put("total", "24.90 EUR")
        }
        val dropped = ReceiptRead.accept(text, bad)
        assertTrue("a yes without its own words in the paper is dropped", dropped.entries.none { it.kind == "stage" && it.value == "received" })
        val goodText = text + "Goods handed over.\n"
        val good = buildJsonObject {
            put("shop", "Voltwerk"); put("received", true); put("receivedWords", "Goods handed over")
            putJsonArray("items") { add(buildJsonObject { put("name", "Desk lamp"); put("qty", 1); put("amount", "24.90 EUR") }) }
            put("total", "24.90 EUR")
        }
        assertTrue(ReceiptRead.accept(goodText, good).entries.any { it.kind == "stage" && it.value == "received" })
    }

    @Test fun lookTermsAndWindowAreOneListForBothPhones() {
        assertEquals(doc.getValue("lookTerms").jsonObject.strs("terms"), ShopLook.TERMS)
        for (c in doc.cases("lookWindow")) {
            val zone = java.time.ZoneId.of(c.s("zone"))
            val last = java.time.OffsetDateTime.parse(c.s("last")).toInstant().toEpochMilli()
            assertEquals(c.s("name"), c.s("expect"), ShopLook.since(last, zone))
        }
    }

    @Test fun waitingRetriesHourDayThenStopsAndOrdersGivenFirst() {
        val w = doc.getValue("waiting").jsonObject
        val now = java.time.OffsetDateTime.parse(w.s("now")).toInstant().toEpochMilli()
        for (c in w.arr("afterNoUse").map { it.jsonObject }) {
            val got = WaitingDesk.afterNoUse(WaitingItem(kind = "receipt", ref = 1, key = "k", since = now, failures = c.getValue("failures").jsonPrimitive.int, nextAt = now), now)
            val e = c.getValue("expect").jsonObject
            assertEquals(c.s("name"), e.getValue("failures").jsonPrimitive.int, got.failures)
            val after = e["afterSeconds"]
            if (after == null || after is JsonNull) assertEquals(c.s("name"), 0L, got.nextAt)
            else assertEquals(c.s("name"), (after.jsonPrimitive.long * 1000), got.nextAt - now)
        }
        for (c in w.arr("due").map { it.jsonObject }) {
            val next = c.text("next")?.let { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }
            val got = WaitingDesk.due(WaitingItem(kind = "receipt", ref = 1, key = "k", since = now, failures = c.getValue("failures").jsonPrimitive.int, nextAt = next ?: 0), now)
            assertEquals(c.s("name"), c.b("expect"), got)
        }
        for (c in w.arr("order").map { it.jsonObject }) {
            val items = c.arr("items").mapIndexed { i, el ->
                val o = el.jsonObject
                WaitingItem(id = i + 1L, kind = o.s("kind"), ref = 1, key = "k${i}", since = java.time.OffsetDateTime.parse(o.s("since")).toInstant().toEpochMilli(), nextAt = now)
            }
            val got = WaitingDesk.ordered(items)
            // ids in JSON are labels a/b; map by since/kind to our numeric ids
            val labels = c.arr("items").map { it.jsonObject }
            val gotLabels = got.map { g -> labels[items.indexOfFirst { it.id == g.id }].s("id") }
            assertEquals(c.s("name"), c.arr("expect").map { it.jsonPrimitive.content }, gotLabels)
        }
    }

    @Test fun receiptReadKeepsOnlyWhatStandsInThePaper() {
        for (c in doc.cases("receipts")) {
            val name = c.s("name")
            val got = ReceiptRead.accept(c.s("text"), c.getValue("answer").jsonObject)
            val e = c.getValue("expect").jsonObject
            assertEquals("$name shop", e.s("shop"), got.shop)
            assertEquals("$name dropped", e.strs("dropped").toSet(), got.dropped.toSet())
            val want = e.arr("kept").map { it.jsonObject }
            assertEquals("$name kept size", want.size, got.entries.size)
            for (w in want) {
                val hit = got.entries.firstOrNull { x ->
                    x.kind == w.s("kind") && x.label == w.s("label") && x.value == w.s("value") &&
                        (!w.containsKey("words") || x.words == w.s("words")) &&
                        (!w.containsKey("quote") || x.quote == w.s("quote"))
                }
                val shown = got.entries.map { listOf(it.kind, it.label, it.value, it.words, it.quote) }
                assertNotNull("$name missing $w in $shown", hit)
            }
        }
    }

    @Test fun robotsFollowsRfc9309ForCaboose() {
        for (c in doc.cases("robots")) {
            val name = c.s("name")
            val status = c.getValue("status").jsonPrimitive.int
            assertEquals(name, c.s("expect"), app.caboose.net.Robots.allows(c.s("body"), status, c.s("path")))
        }
    }

    @Test fun priceReadReadsStructuredDataOrNothing() {
        for (c in doc.cases("offers")) {
            val name = c.s("name")
            val got = PriceRead.of(c.s("html"), c.s("pageUrl"))
            val e = c.obj("expect")
            if (e == null) assertNull(name, got) else {
                assertNotNull(name, got)
                assertEquals("$name cents", e.getValue("cents").jsonPrimitive.long, got!!.cents)
                assertEquals("$name currency", e.s("currency"), got.currency)
                assertEquals("$name delivery", e.getValue("deliveryCents").jsonPrimitive.long, got.deliveryCents)
                assertEquals("$name list", e.getValue("listCents").jsonPrimitive.long, got.listCents)
                assertEquals("$name gone", e.b("gone"), got.gone)
                if ("shipsTo" in e) assertEquals("$name ships to", e.strs("shipsTo"), got.shipsTo)
                if ("availability" in e) assertEquals("$name availability", e.s("availability"), got.availability)
                if ("used" in e) assertEquals("$name used", e.b("used"), got.used)
                if ("facts" in e) assertEquals("$name facts", e.strs("facts"), got.facts)
            }
        }
    }

    @Test fun aNameFindsShopsForThePersonsCountry() = kotlinx.coroutines.runBlocking {
        val finds = Json.parseToJsonElement(javaClass.getResource("/shop-finds.json")!!.readText()).jsonObject
        for (q in finds.arr("queries").map { it.jsonObject }) assertEquals(q.s("expect"), ShopNameSearch.shopQuery(q.s("name"), q.s("language")))
        for (c in finds.arr("cases").map { it.jsonObject }) {
            val name = c.s("name")
            val pages = c.getValue("pages").jsonObject
            val scores = c.getValue("scores").jsonObject
            val got = ShopNameSearch.find(c.s("product"), c.s("language"), ShopNameSearch.Home.of(c.s("country")),
                search = { q ->
                    val l = c.getValue("lists").jsonObject.obj(q) ?: throw app.caboose.agent.SearchRefused()
                    l.strs("links").map { app.caboose.agent.Builtins.Hit("", it, "", wikipediaOnly = l.b("wikipedia")) }
                },
                read = { u -> pages.text(u)?.let { ShopWatchDraft.rendered(u, ShopWatchDraft.hostOf(u), it) { null } } ?: ShopWatchDraft.ReadResult.Fail("noanswer") },
                score = { t -> scores[t]?.jsonPrimitive?.double },
                wants = { when (val w = c["wants"]) { null -> Wants(); is JsonObject -> Wants.accept(c.s("product"), w); else -> null } },
                look = { p -> c["looks"]?.jsonObject?.get(p.url)?.jsonObject?.let { l -> PageLook(l["many"]?.jsonPrimitive?.double, l["used"]?.jsonPrimitive?.double, l["private"]?.jsonPrimitive?.double) } })
            val e = c.getValue("expect").jsonObject
            assertEquals(name, e.s("kind"), when (got) { is ShopNameSearch.Outcome.Found -> "found"; is ShopNameSearch.Outcome.Nothing -> "nothing"; ShopNameSearch.Outcome.Refused -> "refused" })
            val draft = (got as? ShopNameSearch.Outcome.Found)?.draft
            assertEquals("$name picks", e.strs("picks"), draft?.picks.orEmpty().map { it.host })
            assertEquals("$name doubts", e.strs("doubts"), draft?.doubts.orEmpty().map { it.host })
            e["currencies"]?.jsonObject?.forEach { (host, c) -> assertEquals("$name currency of $host", c.jsonPrimitive.content, draft?.all.orEmpty().first { it.host == host }.price.currency) }
            e["notes"]?.jsonObject?.forEach { (host, note) -> assertEquals("$name note of $host", note.jsonPrimitive.content, draft?.all.orEmpty().first { it.host == host }.note) }
        }
    }

    @Test fun aRowSaysWhatThePageDidNotState() {
        val fit = Json.parseToJsonElement(javaClass.getResource("/shop-fit.json")!!.readText()).jsonObject
        for (c in fit.arr("notes").map { it.jsonObject })
            assertEquals(c.s("name"), c.s("expect"), Wants.accept(c.s("words"), c.getValue("answer").jsonObject).note(c.s("title"), c.s("url"), c.strs("facts"), c["pieces"]?.jsonPrimitive?.int ?: 0))
    }

    @Test fun aUsedOneCountsOnlyWhereItIsWanted() {
        val fit = Json.parseToJsonElement(javaClass.getResource("/shop-fit.json")!!.readText()).jsonObject
        for (c in fit.arr("used").map { it.jsonObject })
            assertEquals(c.s("name"), if (c.b("expect")) c.getValue("then").jsonPrimitive.int else null, ShopCheck.takes(c.getValue("takes").jsonPrimitive.int, c.b("used")))
    }

    @Test fun aSumKeepsItsCurrency() {
        val fit = Json.parseToJsonElement(javaClass.getResource("/shop-fit.json")!!.readText()).jsonObject
        for (c in fit.arr("sums").map { it.jsonObject })
            assertEquals("${c.s("text")} at home in ${c.s("home")}", c.getValue("cents").jsonPrimitive.long.takeIf { it >= 0 }?.let { ShopText.Sum(it, c.s("currency")) }, ShopText.sum(c.s("text"), c.s("home")))
    }

    @Test fun theVerdictNamesThePiecePriceAndTheRaisedPrice() {
        for (c in doc.cases("verdicts")) {
            val name = c.s("name")
            fun n(k: String) = c[k]?.jsonPrimitive?.long ?: -1
            val record = c.arr("record").map { o -> val j = o.jsonObject; Verdict.Row(j.s("day"), j.getValue("cents").jsonPrimitive.long, j.getValue("deliveryCents").jsonPrimitive.long) }
            val got = Verdict.of(record, n("listCents"), n("stated30Cents"), c["pieces"]?.jsonPrimitive?.int ?: 0, c.text("unit").orEmpty(), n("orderTotalCents"), c["orderPieces"]?.jsonPrimitive?.int ?: 1, c.text("orderDay").orEmpty())
            val e = c.getValue("expect").jsonObject
            assertEquals("$name piece", e.s("piece"), plain(got.piece))
            assertEquals("$name flag", e.s("flag"), plain(got.flag))
            assertEquals("$name void", e.b("void"), got.void)
        }
    }

    @Test fun dealNoticeSendsAtMostOneADayAndNeverAtNight() {
        for (c in doc.cases("notices")) {
            val now = java.time.LocalDateTime.parse(c.s("now")); val got = DealNotice.at(c.text("lastNoticeDay").orEmpty(), now)
            val e = c.getValue("expect").jsonObject
            assertEquals("${c.s("name")} send", e.s("send"), when (got) { null -> "none"; now -> "now"; else -> "at" })
            if (e.containsKey("at")) assertEquals(c.s("name"), java.time.LocalDateTime.parse(e.s("at")), got)
        }
    }

    @Test fun carrierMailJoinsOnlyItsKnownOrderAndParcel() {
        val section = doc.getValue("carrier").jsonObject
        val orders = section.getValue("orders").jsonArray.map { it.jsonObject }.map { CarrierOrder(it.s("id"), it.s("parcel"), it.strs("carrierDomains")) }
        for (c in section.getValue("cases").jsonArray.map { it.jsonObject }) {
            val name = c.s("name")
            assertEquals(name, c.s("expect"), OrderFit.carrier(c.s("sender"), c.s("text"), orders))
        }
    }

    @Test fun pageReadKeepsOnlyWhatStandsInTheText() {
        for (c in doc.cases("pageReads")) {
            val name = c.s("name")
            val got = PageRead.accept(c.s("text"), c.getValue("answer").jsonObject)
            val e = c.getValue("expect").jsonObject
            assertEquals("$name title", e.s("title"), got.title)
            assertEquals("$name price", e.getValue("priceCents").jsonPrimitive.long, got.cents)
            assertEquals("$name currency", e.s("currency"), got.currency)
            assertEquals("$name delivery", e.getValue("deliveryCents").jsonPrimitive.long, got.deliveryCents)
            assertEquals("$name list", e.getValue("listCents").jsonPrimitive.long, got.listCents)
            assertEquals("$name stated30", e.getValue("stated30Cents").jsonPrimitive.long, got.stated30Cents)
            assertEquals("$name stated30Words", e.s("stated30Words"), got.stated30Words)
            assertEquals("$name pieces", e.getValue("pieces").jsonPrimitive.int, got.pieces)
            assertEquals("$name unit", e.s("unit"), got.unit)
            assertEquals("$name dropped", e.strs("dropped").toSet(), got.dropped.toSet())
            assertEquals("$name gone", e.b("gone"), got.gone)
            assertEquals("$name delivers", e.strs("delivers"), got.delivers)
            assertEquals("$name stock", e.s("stock"), got.stock)
            assertEquals("$name many", e.b("many"), got.many)
            assertEquals("$name used", e.b("used"), got.used)
        }
    }

    @Test fun alertsAreCheckedAgainstTheMailAndMatchedByRules() {
        for (c in doc.cases("alerts")) {
            val name = c.s("name")
            val read = AlertRead.accept(c.s("text"), c.getValue("answer").jsonObject)
            val e = c.getValue("expect").jsonObject
            assertEquals("$name product", e.s("product"), read.product)
            assertEquals("$name cents", e.getValue("cents").jsonPrimitive.long, read.cents)
            assertEquals("$name currency", e.s("currency"), read.currency)
            assertEquals("$name shop", e.s("shop"), read.shop)
            assertEquals("$name link", e.s("link"), read.link)
            assertEquals("$name dropped", e.strs("dropped").toSet(), read.dropped.toSet())
            val watches = c.arr("watches").map { it.jsonObject }.map { AlertMatch.Watch(it.s("id"), it.s("title"), it.s("url")) }
            val remembered = c.arr("remembered").map { it.jsonObject }.map { AlertMatch.Remembered(it.s("sender"), it.s("title"), it.s("state"), it.s("watchId")) }
            val got = AlertMatch.of(read, c.s("sender"), c.s("subject"), watches, remembered, c.s("modelWatchId"), c.getValue("modelScore").jsonPrimitive.double)
            assertEquals("$name state", e.s("state"), got.state)
            assertEquals("$name watchId", e.s("watchId"), got.watchId)
            assertEquals("$name reason", e.s("reason"), got.reason)
        }
    }

    @Test fun listingsAreReadFromThePageAndCheckedByRules() {
        for (c in doc.cases("listings")) {
            val name = c.s("name")
            val fields = ListingRead.accept(c.s("text"), c.getValue("answer").jsonObject)
            val e = c.getValue("expect").jsonObject
            assertEquals("$name title", e.s("title"), fields.title)
            assertEquals("$name price", e.getValue("priceCents").jsonPrimitive.long, fields.priceCents)
            assertEquals("$name currency", e.s("currency"), fields.currency)
            assertEquals("$name sellerKind", e.s("sellerKind"), fields.seller.kind)
            assertEquals("$name place", e.s("place"), fields.place)
            assertEquals("$name dropped", e.strs("dropped").toSet(), fields.dropped.toSet())
            val got = ListingCheck.of(fields, c.s("today"), c.getValue("knownCents").jsonPrimitive.long, c.b("marketplace"))
            val want = e.arr("lines").map { it.jsonObject }.map { ListingCheck.Line(it.s("level"), plain(it.s("text"))) }
            assertEquals("$name lines", want, got.lines.map { ListingCheck.Line(it.level, plain(it.text)) })
        }
    }

    @Test fun closedListCoversTheFourSitesAndTheirSubdomains() {
        for (c in doc.cases("closed")) assertEquals(c.s("name"), c.b("expect"), Closed.isClosed(c.s("host")))
    }

    @Test fun stillWantAsksOncePerGroupWhenOldOrQuiet() {
        for (c in doc.cases("still")) {
            val name = c.s("name")
            val watches = c.arr("watches").map { it.jsonObject }.map { WatchStill.Watch(it.s("id"), it.s("groupId"), it.s("title"), it.s("createdAt"), it.s("stillAt"), it.s("state")) }
            val deals = c.arr("deals").map { it.jsonObject }.map { WatchStill.Deal(it.s("watchId"), it.s("at")) }
            val got = WatchStill.of(watches, deals, c.s("today"))
            val e = c.getValue("expect").jsonObject
            assertEquals("$name row", e.b("row"), got.row)
            assertEquals("$name watchId", e.s("watchId"), got.watchId)
            assertEquals("$name title", e.s("title"), got.title)
            assertEquals("$name why", e.s("why"), got.why)
        }
    }

    @Test fun giftDaysShowTheWindowEndOfYearSkipsAndStops() {
        for (c in doc.cases("giftDays")) {
            val name = c.s("name")
            val events = c.arr("events").map { it.jsonObject }.map { o ->
                GiftDays.Event(o.s("calendar"), o.s("id"), o.s("title"), o.s("day"), o.b("yearly"), o.b("allDay"))
            }
            val states = c.arr("states").map { it.jsonObject }.map { o ->
                GiftDays.State(o.s("eventKey"), o.s("occasion"), o.s("title"), o.s("day"), o.s("person"), o.s("state"))
            }
            val people = c["people"]?.jsonArray.orEmpty().map { it.jsonObject }.map { GiftDays.Known(it.s("key"), it.s("name"), it.s("day")) }
            val got = GiftDays.rows(events, c.strs("pickedCalendars").toSet(), states, c.s("today"), people)
            val want = c.arr("expect").map { it.jsonObject }.map { o ->
                GiftDays.Row(o.s("eventKey"), o.s("occasion"), o.s("title"), o.s("label"), o.s("day"), o.s("dueDay"), o.s("person"))
            }
            assertEquals(name, want, got)
        }
    }

    @Test fun giftIdeasKnowWhatThePersonLikes() {
        for (c in doc.cases("giftLikes")) {
            val whom = GiftIdeas.whom(GiftTarget(ShopGift.BIRTHDAY, c.s("title"), person = c.s("person")))
            assertEquals(c.s("whom"), whom); assertEquals(c.s("expect"), GiftIdeas.about(whom, c.strs("likes")))
        }
    }

    @Test fun likesGoAlongOnlyWithThePersonTheGiftIsFor() {
        val all = doc.getValue("giftWhose").jsonObject
        val book = app.caboose.folders.People.Book(all.arr("entries").map { it.jsonObject }.map { e -> val id = e.getValue("id").jsonPrimitive.long
            app.caboose.folders.FolderEntry(id = id, kind = e.s("kind"), label = e["label"]?.jsonPrimitive?.content.orEmpty(), value = e.s("value"), about = e["about"]?.jsonPrimitive?.long ?: 0, quote = "", at = id * 1000)
        }, LocalDate.parse(all.s("today")), java.time.ZoneOffset.UTC)
        for (c in all.arr("cases").map { it.jsonObject }) assertEquals("$c", c.s("expect"), GiftDays.whose(GiftTarget(ShopGift.BIRTHDAY, c.s("title"), c.s("day"), c.s("eventKey")), book)?.name.orEmpty())
        val sam = book.people.first { it.name == "Sam Okafor" }
        assertEquals(sam.id, GiftDays.whose(GiftDays.target(sam, book), book)?.id)
    }

    @Test fun giftStopNamesThePersonOnlyFromAPossessiveBirthday() {
        for (c in doc.cases("giftStop")) {
            val name = c.s("name")
            val e = c.getValue("expect").jsonObject
            assertEquals(name, GiftStop.Words(e.s("person"), e.s("menu"), e.s("said"), e.s("listed")), GiftStop.of(c.s("occasion"), c.s("title")))
        }
    }

    @Test fun aGiftRowMenuHoldsTheStopForItsOccasion() {
        fun row(occasion: String, title: String) = app.caboose.actions.ActionInput(id = "shop:gift:k", kind = ActionKind.GIFT, title = "t", fromKind = "Gift", fromName = "", at = 0,
            dueDay = LocalDate.of(2027, 1, 16), target = app.caboose.actions.ActionTarget.Gift(occasion, title, "2027-01-16", "cal1:e1", ""))
        val board = ActionRules.build(listOf(row(ShopGift.BIRTHDAY, "Mia's birthday"), row(ShopGift.CHRISTMAS, GiftDays.END_TITLE).copy(id = "shop:gift:c")), LocalDate.of(2027, 1, 2))
        assertEquals(mapOf("shop:gift:k" to listOf("No gifts for Mia"), "shop:gift:c" to listOf("Stop end-of-year reminders")), board.rows.associate { it.id to it.menu })
        assertTrue("a gift row names no source under its title", board.rows.all { it.fromText.isEmpty() })
        assertEquals(mapOf("shop:gift:k" to "", "shop:gift:c" to "By Sat 16 Jan"), board.rows.associate { it.id to it.whenText })
        assertFalse("a lone Later group needs no heading under Your turn", ActionRules.groupHeadings(board))
    }

    @Test fun orderReadPassesRealSubjectAndNeutralPrompt() {
        val subject = "Successfully published @lantern-kit/node-linux-x64@1.4.0"
        val input = OrderRead.input("npm@registry.example", "2026-12-29T10:00", "Package published.", subject)
        assertTrue(input.contains("subject: $subject"))
        assertFalse(input.contains("Order mail"))
        assertFalse(OrderRead.ASK.startsWith("You read one order or shipping mail"))
        assertTrue(OrderRead.ASK.contains("may not be an order"))
        assertTrue(OrderRead.ASK.contains("kind none"))
        assertTrue(OrderRead.ASK.contains("marketing, newsletters, promotional offers"))
        assertTrue(OrderRead.ASK.contains("cloud service, hosting, software service"))
        assertTrue(OrderRead.ASK.contains("forwarded order or invoice"))
    }

    @Test fun purchaseGateMatchesSharedVectors() {
        val pg = doc.getValue("purchaseGate").jsonObject
        assertEquals(pg.getValue("hideBelow").jsonPrimitive.double, ShopPurchase.HIDE_BELOW, 0.0001)
        assertEquals(pg.strs("options"), ShopPurchase.options.keys.toList())
        for (raw in pg.arr("judgeCases")) {
            val c = raw.jsonObject
            val odds = c["odds"]?.takeIf { it !is JsonNull }?.jsonObject
                ?.mapValues { (_, v) -> v.jsonPrimitive.double }
            assertEquals(c.s("name"), c.s("expect"), ShopPurchase.judge(odds).name.lowercase())
        }
        for (raw in pg.arr("allowsUnsureCases")) {
            val c = raw.jsonObject
            val mail = app.caboose.folders.FolderMail(
                account = "1",
                box = "all",
                uid = 1,
                sender = "orders@voltwerk.example",
                subject = "Notice",
                at = 1,
                text = "Body",
                newsletter = c.b("newsletter"),
            )
            val verdict = ShopPurchase.Verdict.valueOf(c.s("verdict").uppercase())
            assertEquals(c.s("name"), c.b("expect"), ShopPurchase.allowsUnsure(mail, c.s("kind"), c.s("order"), c.s("item"), verdict))
        }
        for (raw in pg.arr("stateCases")) {
            val c = raw.jsonObject
            val expect = c.getValue("expect").jsonObject
            val mail = app.caboose.folders.FolderMail(
                account = "1",
                box = "all",
                uid = 1,
                sender = c.s("sender"),
                senderName = c.s("senderName"),
                subject = c.s("subject"),
                at = 1,
                text = c.s("text"),
                newsletter = c.b("newsletter"),
            )
            val state = ShopPurchase.state(mail)
            assertEquals("${c.s("name")} sender", expect.s("sender"), state.s("sender"))
            assertFalse("${c.s("name")} sender has no @", '@' in state.s("sender"))
            assertEquals("${c.s("name")} subject", expect.s("subject"), state.s("subject"))
            assertEquals("${c.s("name")} forwarded", expect.b("forwarded"), state.b("forwarded"))
            assertEquals("${c.s("name")} mailing_list", expect.b("mailing_list"), state.b("mailing_list"))
        }
    }

    @Test fun giftOfferFollowsSharedSuggestionRules() {
        for (c in doc.cases("giftOffer")) {
            val name = c.s("id")
            val ledger = Json.decodeFromJsonElement(app.caboose.suggestions.SuggestionLedger.serializer(), c.getValue("ledger"))
            val o = c.getValue("context").jsonObject
            val ctx = app.caboose.suggestions.SuggestionContext(
                suggestionsEnabled = o.b("suggestionsEnabled"), relevant = o.b("relevant"), alreadySetUp = o.b("alreadySetUp"), canWork = o.b("canWork"),
                isNewestAnswer = o.b("isNewestAnswer"), hasCompletedFirstAnswer = o.b("hasCompletedFirstAnswer"), temporary = o.b("temporary"),
                surface = app.caboose.suggestions.SuggestionSurface.of(o.s("surface"))!!, answering = o.b("answering"), approvalWaiting = o.b("approvalWaiting"),
                researchRunning = o.b("researchRunning"), runGoing = o.b("runGoing"), composerTextNotEmpty = o.b("composerTextNotEmpty"),
                composerFocused = o.b("composerFocused"), chatId = o.s("chatId"), messageId = o.s("messageId"), alreadyHasCardOnAnswer = o.b("alreadyHasCardOnAnswer"),
            )
            val got = GiftOffer.decide(ledger, ctx, c.getValue("nowMs").jsonPrimitive.long, java.time.ZoneId.of("UTC"))
            val e = c.getValue("expect").jsonObject
            assertEquals("$name shown", e.b("shown"), got.shown)
            assertEquals("$name counts", e.b("countsAsNewOffer"), got.countsAsNewOffer)
        }
    }
}
