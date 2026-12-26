package app.caboose.folders

import app.caboose.calendar.BringLines
import app.caboose.calendar.MomentCard
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Which ticket belongs to the next booking, from the cases of day in boarding-passes.json, read by iPhone too. No failure text has a code. */
class TicketDeskTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/boarding-passes.json")!!.readText()).jsonObject
    private val zone = ZoneId.of("Europe/Berlin")

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.words(k: String) = this[k]?.jsonArray?.map { it.jsonPrimitive.content }
    private fun ms(s: String) = Instant.parse(s).toEpochMilli()

    private class Shown(val state: FolderState, val card: MomentCard.Card?, val desk: TicketDesk)

    private fun shown(c: JsonObject): Shown {
        val folder = doc["folders"]!!.jsonObject[c.s("folder")] as? JsonObject
        val part = { k: String -> c[k] ?: folder!![k]!! }
        val state = FolderState(
            part("mails").jsonArray.map { it.jsonObject }.map { m ->
                FolderMail(id = m.s("id").toLong(), folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = m.s("subject"), at = ms(m.s("at")), text = m.s("subject"),
                    place = m.s("place"), paper = m.s("paper"), part = m["part"]?.jsonPrimitive?.long ?: 0, readAt = ms(m.s("at")), filesAt = ms(m.s("at")))
            },
            part("entries").jsonArray.map { it.jsonObject }.map { e ->
                FolderEntry(id = e.s("id").toLong(), folderId = 1, kind = e.s("kind"), words = e.s("words"), value = e.s("value"), quote = e.s("words"), source = FolderEntry.MAIL, sourceId = e.s("mail").toLong(),
                    at = ms(e.s("at")), plan = e["leg"].toString(), replacedBy = e["by"]?.jsonPrimitive?.long, doubt = if (e["doubtful"] == null) "" else FolderEntry.COMPARE, fix = if (e["gone"] == null) "" else FolderEntry.GONE, confirmed = e["confirmed"] != null)
            }, zone)
        val codes = part("codes").jsonObject.entries.associate { (k, v) -> k.toLong() to v.jsonArray.map { it.jsonObject }.map { DetectedCode(it["page"]!!.jsonPrimitive.int, it.s("format"), it.s("value"), "", false) } }
        val now = Instant.parse(c.s("now")); val today = now.atZone(zone).toLocalDate()
        val trip = state.dayTrip!!; val terms = AgreementTerms.of(state.given, state.mails, zone)
        val same = c.l("same").associate { BringLines.key(it.s("a"), it.s("b")) to it["same"]!!.jsonPrimitive.boolean }
        return Shown(state, MomentCard.of(trip, terms, now, today),
            TicketDesk.of(state, codes, trip, state.frame(TripData(), "", today), terms, now, today, c["lost"]?.jsonArray.orEmpty().map { it.jsonPrimitive.long }.toSet()) { a, b -> same[BringLines.key(a, b)] })
    }

    /** The places in [all] of [codes], so that a failure names no code. */
    private fun places(codes: List<String>, all: List<String>) = codes.map(all::indexOf)

    @Test fun eachCaseOfTheDay() {
        val cases = doc.l("day"); assertTrue(cases.size >= 20); val wrong = ArrayList<String>()
        for (c in cases) {
            val id = c.s("id"); val s = shown(c); val deck = s.desk.deck; val all = deck.passes.map { it.value }
            /** One case that is wrong does not hide the next. */
            fun same(what: String, want: Any?, got: Any?) { if (want != got) wrong += "$what: $want, but it is $got" }
            c["tickets"]?.let { want ->
                same("$id tickets", want.jsonArray.size, deck.passes.size)
                want.jsonArray.map { it.jsonObject }.zip(deck.passes).forEachIndexed { i, (w, got) ->
                    val at = "$id[$i]"
                    same("$at paper", w.s("paper").toLong(), got.paperId)
                    if ("name" in w) same("$at name", w.s("name"), got.name)
                    w.words("rides")?.let { same("$at rides", it, got.rides.map { r -> r.said }) }
                    w.words("times")?.let { same("$at times", it, got.rides.map(got::time)) }
                    w.words("seats")?.let { same("$at seats", it, got.rides.map { r -> r.seats }) }
                    w.words("uncovered")?.let { same("$at uncovered", it, got.uncovered) }
                    if ("party" in w) same("$at party", w.s("party"), got.party)
                    w.words("bring")?.let { same("$at bring", it, got.bring) }
                    if ("order" in w) same("$at order", w.s("order"), got.order)
                    if ("over" in w) same("$at over", Instant.parse(w.s("over")), got.over)
                    if ("doubtful" in w) same("$at doubtful", w["doubtful"]!!.jsonPrimitive.boolean, got.doubtful)
                    if ("says" in w) same("$at says", w.s("says"), TicketDesk.says(got))
                    if ("link" in w) same("$at link", w["link"]!!.jsonPrimitive.boolean, got.link)
                }
            }
            if ("first" in c) same("$id first", c["first"]!!.jsonPrimitive.int, deck.initialIndex)
            val on = s.desk.on(s.card)
            c.words("card")?.let { same("$id card", places(it, all), places(on.map { p -> p.value }, all)) }
            c.words("below")?.let { same("$id below", places(it, all), places(s.desk.without(on).takeIf { d -> d.visible }?.passes.orEmpty().map { p -> p.value }, all)) }
            c["compare"]?.let { l -> same("$id compare", l.jsonArray.map { it.jsonPrimitive.boolean }, on.map { p -> TicketDesk.compare(s.card!!, p) }) }
            c.words("say")?.let { same("$id say", it, on.map { p -> TicketDesk.says(p, s.card!!.sources) }) }
            c.words("lines")?.let { same("$id lines", it, TicketDesk.notes(on[0], s.card!!.sources).single().second.lines) }
            c.words("choices")?.let { same("$id choices", it, TicketDesk.notes(on[0], s.card!!.sources).single().second.choices.map { o -> o.label }) }
            if ("button" in c) same("$id button", c.s("button"), TicketDesk.button(s.card!!))
            if ("spoken" in c) same("$id spoken", c.s("spoken"), on.firstOrNull()?.let { TicketDesk.spoken(s.card!!, it) })
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /**
     * Small papers of 1 to 3 rides, 1 or 2 people and 1 to 4 codes, with one ride that was moved, cancelled, read with doubt, left out as a
     * repeat of the mail, or taken out, or with an entry for each person of a ride. Some papers are no ticket: the booking that they are for
     * is no ride, and stands in the paper or in its mail. Others have such a booking beside their rides, with the last of several codes for
     * it: "beside", or "own" when only their mail gave the rides. What each code is for is fixed when the paper is made, and a ticket that
     * names a train or a person has to name those.
     */
    @Test fun aCodeThatNamesSomethingNamesTheRightOne() {
        val r = kotlin.random.Random(95); val names = listOf("Mara Beispiel", "Jonas Beispiel"); val wrong = ArrayList<String>(); val named = HashMap<String, Int>()
        repeat(1000) { round ->
            val rides = 1 + r.nextInt(3); val people = 1 + r.nextInt(2); val codes = 1 + r.nextInt(4); val at = r.nextInt(rides); val words = r.nextBoolean()
            val change = listOf("none", "moved", "cancelled", "doubtful", "repeat", "gone", "each", "voucher", "voucher of the mail", "beside", "own")[r.nextInt(11)]; val later = listOf("07:10", "11:20", "15:30")[r.nextInt(3)]
            if (change == "gone" && rides == 1) return@repeat
            val kind = listOf("stay", "car", "table", "other")[r.nextInt(4)]; val none = change.startsWith("voucher"); val day = 9 + r.nextInt(2)
            val more = change == "beside" || change == "own"; val rail = if (more && codes > 1) codes - 1 else codes
            val every = (0 until rides).toSet(); val all = (0 until people).toSet()
            val ways = buildList<(Int) -> Pair<Set<Int>, Set<Int>>> {
                if (rail == 1) add { every to all }
                if (rail > 1 && rail == rides) add { setOf(it) to all }
                if (rail > 1 && rail == people) add { every to setOf(it) }
                if (rides > 1 && people > 1 && rail == rides * people) { add { setOf(it / people) to setOf(it % people) }; add { setOf(it % rides) to setOf(it / rides) } }
            }
            val way = if (none || ways.isEmpty()) null else ways[r.nextInt(ways.size)]
            fun ride(id: Int, i: Int, mail: Int, day: String, clock: String, seats: Boolean, more: String = "", leg: String = "", who: Set<Int> = all) =
                """{"id":$id,"kind":"plan","mail":$mail,"at":"$day","value":"2027-02-09T$clock","words":"Train"$more,"leg":{"type":"train","number":"R ${i + 1}","from":{"name":"Town $i","zone":"Europe/Berlin"},"to":{"name":"Town ${i + 1}","zone":"Europe/Berlin"}$leg""" +
                    (if (seats) ""","people":[${who.joinToString(",") { """{"name":"${names[it]}","seat":"${i + 1}/${it + 1}"}""" }}]""" else "") + "}}"
            val clocks = every.map { "%02d:00".format(8 + 2 * it) }; val first = "2026-12-22T09:00:01Z"; val then = "2027-01-10T09:00:01Z"
            val entries = every.flatMap { i ->
                val by = if (i != at) "" else when (change) { "moved", "cancelled" -> ""","by":50"""; "doubtful" -> ""","doubtful":true"""; "gone" -> ""","gone":true"""; else -> "" }
                if (change == "each") all.map { ride(10 + i + 20 * it, i, 1, first, clocks[i], true, who = setOf(it)) }
                else listOf(ride(10 + i, i, if (none || change == "own" || i == at && change == "repeat") 5 else 1, first, clocks[i], true, by))
            } + when (change) { "moved" -> listOf(ride(50, at, 3, then, later, false)); "cancelled" -> listOf(ride(50, at, 3, then, clocks[at], false, leg = ""","cancelled":true"""));
                "voucher", "voucher of the mail", "beside", "own" -> listOf("""{"id":60,"kind":"plan","mail":${if (change == "voucher of the mail") 5 else 1},"at":"$first","value":"2027-02-${"%02d".format(day)}T15:00","words":"Booked","leg":{"type":"$kind","name":"Beispiel","from":{"name":"Town $rides","zone":"Europe/Berlin"}}}""")
                else -> emptyList() }
            val subject = if (words && none) "Voucher for $day February 2027, 15:00" else if (words) "Ticket for 9 February 2027, ${clocks.joinToString(", ")}" else "Ticket"
            val c = Json.parseToJsonElement("""{"folder":"none","now":"2027-02-09T04:00:00Z","mails":[{"id":5,"paper":"","place":"in","at":"2026-12-22T09:00:00Z","subject":"Booking"},
                {"id":1,"paper":"mail","part":5,"place":"in","at":"2026-12-22T09:00:00Z","subject":"$subject"},{"id":3,"paper":"","place":"in","at":"2027-01-10T09:00:00Z","subject":"News"}],
                "entries":[${entries.joinToString(",")}],"codes":{"1":[${(0 until codes).joinToString(",") { """{"page":0,"format":"QR","value":"TEST-$it"}""" }}]}}""").jsonObject
            val told = "$round: $rides rides, $people people, $codes codes, ride $at $change${if (words) ", with words" else ""}"
            val got = shown(c).desk.deck.passes.associateBy { it.id.substringAfterLast(':').toInt() }
            val over = if (change == "cancelled" || change == "gone") setOf(at) else emptySet()
            for (i in 0 until codes) {
                val t = got[i]; val want = if (i < rail) way?.invoke(i) else emptySet<Int>() to emptySet<Int>()
                // The voucher that says itself what it is for is no ticket. The other one may be there and names nothing.
                if (none && (t == null || change != "voucher" && t.unsure && t.rides.isEmpty() && t.who.isEmpty())) continue
                // Without the words nothing says that the paper is for the rides of its mail as well.
                if (change == "own" && !words) { if (t != null) wrong += "$told: code $i is there"; continue }
                if (t == null) { if (((want?.first ?: every) - over).isNotEmpty()) wrong += "$told: code $i is not there"; continue }
                val said = t.rides.map { if (it.entry == 50L) at else (it.entry.toInt() - 10) % 20 }.toSet()
                if (said.isEmpty() && t.who.isEmpty()) { if (!t.unsure) wrong += "$told: code $i names nothing and does not say so"; continue }
                named[change] = (named[change] ?: 0) + 1
                if (want == null || said != want.first - over || t.who != want.second.joinToString(", ") { names[it] }) wrong += "$told: code $i names rides $said and ${t.who}"
            }
        }
        assertTrue(wrong.take(20).joinToString("\n"), wrong.isEmpty()); assertEquals("each kind of paper names something", 9, named.size)
    }

    @Test fun aWebLinkIsKnownByItsStart() {
        for (c in doc.l("links")) assertEquals(c.s("id"), c["link"]!!.jsonPrimitive.boolean, TravelCodeFilter.isLink(c.s("value")))
    }

    @Test fun aTicketKeepsItsIdWhenAnotherComesBeforeIt() {
        val c = doc.l("day").first { it.s("id") == "a-new-ticket-goes-before-the-old-one" }
        val both = shown(c).desk.deck.passes; val old = JsonObject(c + ("codes" to JsonObject(c["codes"]!!.jsonObject.filterKeys { it == "1" })))
        val alone = shown(old).desk.deck.passes.single()
        assertEquals("the place changed", 1, both.indexOfFirst { it.id == alone.id })
        assertEquals("two codes have two ids", 2, both.map { it.id }.distinct().size)
        assertTrue("an id has nothing of the code", both.none { it.value in it.id })
    }
}
