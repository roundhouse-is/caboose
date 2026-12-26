package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Every pair of papers of one bill in both orders, and some longer rows: what joins them and what the page says of it then, as `bills-pairs.json` says. The iPhone reads the same rows. */
class BillPairsTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.parse("2026-12-22")
    private val data = Json.parseToJsonElement(javaClass.getResource("/bills-pairs.json")!!.readText()).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private val before = "joined before: "

    /** Puts in the papers and says the words of [steps], each paper on a later day. */
    private fun folder(steps: List<String>, numbers: String): FolderState = runBlocking {
        val dao = FakeFolders(); var time = Instant.parse("2026-12-15T10:00:00Z").toEpochMilli(); val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { time }, zone = zone); val id = w.bills(); var old = emptyList<FolderEntry>()
        suspend fun state() = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone, today)
        suspend fun bills() = dao.entriesOnce(id).filter { FolderBill.of(it) != null }.sortedBy { it.id }
        for ((at, step) in steps.withIndex()) {
            time += 86_400_000
            when (step) {
                "marked paid" -> FolderCare(w).done(id, state().let { s -> BillCases.with(s.bills.last().first.id, BillCases.of(s, zone, today))!!.id })
                "same bill", "not the same" -> old = BillCases.of(state(), zone, today).firstNotNullOfOrNull { it.compare }.let { checkNotNull(it) { "nothing is asked" } }.let { w.joinBill(id, it.step, step == "same bill", it.there.step) }
                "undo" -> w.undo(id, entries = old)
                "take back" -> old = w.partBack(id, BillCases.of(state(), zone, today).single { it.said.isNotEmpty() }.id)
                else -> if (step.startsWith("paid ")) w.partBill(id, BillCases.of(state(), zone, today).last { it.open }.id, step.removePrefix("paid "))?.let { old = listOf(it) } else if (step.startsWith("move to ")) old = w.moveBill(id, BillCases.of(state(), zone, today).last().id, step.removePrefix("move to ")) else {
                    val paper = json.decodeFromJsonElement(FolderBill.Info.serializer(), data.getValue("papers").jsonObject.getValue(step.removePrefix(before)))
                    val i = paper.copy(number = paper.number.takeIf { numbers == "both" || numbers == if (at == 0) "first" else "second" }.orEmpty())
                        .let { if (step.startsWith(before)) it.copy(join = BillJoin.SAME, into = bills().first().id, rule = 1) else it }
                    dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan", time, "Bill")); val mail = dao.mailsOnce(id).maxOf { it.id }
                    dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = mail, at = time, plan = FolderBill.write(i))))
                    w.joinBills(id)
                }
            }
        }
        state()
    }

    /** "What the last paper became: each case, its sum, its state". */
    private fun after(steps: List<String>, numbers: String): String {
        val s = folder(steps, numbers); val cases = BillCases.of(s, zone, today)
        return s.bills.maxBy { it.first.id }.second.join + ": " + cases.sortedBy { it.id }.joinToString(" + ") { c ->
            c.info.amount + (if (c.info.account == "DE02120300000000202051") " to the other account " else " ") + c.state + (if (c.compare != null) ", asked" else "") + (if (c.again.isNotEmpty()) ", again" else "") + if (c.id in s.unknownBills) ", no notice" else ""
        }
    }

    @Test fun `every pair of papers ends as the shared table says, and no different bill is taken as paid`() {
        val wrong = data.getValue("pairs").jsonObject.flatMap { (numbers, rows) -> rows.jsonObject.mapNotNull { (steps, want) ->
            after(steps.split(" > "), numbers).takeIf { it != want.jsonPrimitive.content }?.let { "$numbers, $steps\n  want ${want.jsonPrimitive.content}\n  got  $it" } } }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `corrected invoices, numbers of contracts and answers of the person end as the shared rows say`() {
        val wrong = data.getValue("longer").jsonArray.map { it.jsonObject }.mapNotNull { o ->
            val steps = o.getValue("steps").jsonPrimitive.content; val want = o.getValue("expect").jsonPrimitive.content
            runCatching { after(steps.split(" > "), "both") }.getOrElse { it.message.orEmpty() }.takeIf { it != want }?.let { "$steps\n  want $want\n  got  $it" } }
        assertEquals("", wrong.joinToString("\n"))
    }

    private fun List<BillCase>.told() = sortedBy { it.id }.joinToString(" + ") { c -> c.info.amount + " " + c.state + (if (c.compare != null) ", asked" else "") + (if (c.again.isNotEmpty()) ", again" else "") + if (c.partly.isEmpty()) "" else " (${c.partly})" }

    @Test fun `a bill keeps what was paid of it in parts, and no version takes it as paid too early`() {
        val gone = setOf("part", "parts")
        val wrong = data.getValue("parts").jsonObject.getValue("rows").jsonArray.map { it.jsonObject }.mapNotNull { o ->
            val steps = o.getValue("steps").jsonPrimitive.content; val s = runCatching { folder(steps.split(" > "), "both") }.getOrElse { return@mapNotNull "$steps\n  ${it.message}" }; val cases = BillCases.of(s, zone, today)
            // An earlier version reads the same entries and passes over the fields that it does not know.
            val before = FolderState(s.mails, s.given.map { e -> if (FolderBill.of(e) == null) e else e.copy(plan = JsonObject(Json.parseToJsonElement(e.plan).jsonObject - gone).toString()) }, zone, today)
            val got = listOf(cases.told(), BillTotals.line(BillTotals.month(cases, today)).orEmpty(), BillCases.of(before, zone, today).told())
            val words = cases.filter { it.open }.map { c -> s.stepCards.first { it.id == c.id }.words }; assertEquals(steps, cases.filter { it.open }.map { FolderBill.pay(it.info) }, words)
            val want = listOf("expect", "month", "older").map { o.getValue(it).jsonPrimitive.content }
            val more = listOf("says" to cases.joinToString("") { it.sums }, "back" to if (cases.any { BillCases.word(s, it) != null }) "word" else "").filter { (k, v) -> o[k]?.let { it.jsonPrimitive.content != v } ?: false }
            if (got == want && more.isEmpty()) null else "$steps\n  want $want\n  got  ${got.joinToString("\n       ")}${more.joinToString("") { "\n       ${it.first}: ${it.second}" }}" }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `a bill with a medical paper is medical, whichever came first, and the person can move it`() {
        val wrong = data.getValue("sections").jsonObject.getValue("rows").jsonArray.map { it.jsonObject }.mapNotNull { o ->
            val steps = o.getValue("steps").jsonPrimitive.content; val s = folder(steps.split(" > "), "both"); val want = o.getValue("expect").jsonPrimitive.content
            val got = "${BillCases.of(s, zone, today).sortedBy { it.id }.joinToString(" + ") { it.section }}, ${BillCases.medical(s, emptyList(), zone, today).size} locked"
            if (got == want) null else "$steps\n  want $want\n  got  $got" }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `the question says what differs, and no account is paid into before the answer or in silence after it`() {
        fun texts(l: JsonElement?) = l!!.jsonArray.map { it.jsonPrimitive.content }
        val wrong = data.getValue("pages").jsonObject.getValue("rows").jsonArray.map { it.jsonObject }.mapNotNull { o ->
            val steps = o.getValue("steps").jsonPrimitive.content; val cases = BillCases.of(folder(steps.split(" > "), "both"), zone, today).sortedBy { it.id }; val asked = cases.firstNotNullOfOrNull { it.compare }
            val got = listOf(listOf(asked?.why.orEmpty()), asked?.differs.orEmpty().map { it.name }, cases.filter { it.open }.map { c -> "${c.info.account.takeLast(3)}: ${BillsPage.ways(c).joinToString(", ") { it.name.lowercase() }.ifEmpty { "none" }}" + if (c.newAccount.isEmpty()) "" else ". ${c.newAccount}" })
            val want = listOf(listOf(o.getValue("says").jsonPrimitive.content), texts(o["marked"]), texts(o["pay"]))
            val locked = cases.filter { it.medical }.map { c -> c.papers.map { BillJoin.payInto(it.info) }.first { it.isNotEmpty() }.takeLast(3) }
            if (got == want && (o["locked"] == null || locked == texts(o["locked"]))) null else "$steps\n  want $want ${o["locked"]}\n  got  $got $locked"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** Each paper gives its account as an entry of the folder too, as its reading does. */
    @Test fun `the folder answer says that an account is in question, in the words of the card`() {
        for ((steps, held) in listOf("invoice" to 0, "invoice > more" to 0, "invoice > account" to 2, "invoice > receipt > account" to 1, "invoice > account > same bill" to 0)) {
            val s = folder(steps.split(" > "), "both"); val bills = s.bills.filter { it.second.account.isNotEmpty() }
            val accounts = bills.mapIndexed { n, (e, i) -> FolderEntry(id = 900L + n, folderId = e.folderId, kind = "number", label = FolderBill.ACCOUNT, words = "Account", value = i.account, quote = "IBAN", source = FolderEntry.MAIL, sourceId = e.sourceId, at = e.at) }
            val whole = FolderWhole(Folder(id = 1, name = "Your bills", kind = Folder.BILLS, createdAt = 0), s.mails, s.bills.map { it.first } + accounts, zone)
            fun told(l: String) = l.split(BillsPage.WAITS).size - 1
            assertEquals("$steps, page", held, told(FolderAsk.page(whole, 20_000))); assertEquals("$steps, card", held, told(FolderAsk.card(whole, 20_000)))
            assertEquals("$steps, name", held == 0, accounts.last().value in FolderAsk.label(whole))
        }
    }
}
