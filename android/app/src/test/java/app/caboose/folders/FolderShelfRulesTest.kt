package app.caboose.folders

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class FolderShelfRulesTest {
    @Test fun folderShelfFollowsTheSharedCases() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/folder-shelf.json")!!.readText()).jsonObject
        for (el in doc.getValue("cases").jsonArray) {
            val c = el.jsonObject
            val id = c.getValue("id").jsonPrimitive.content
            val today = c.getValue("today").jsonPrimitive.content
            val folders = c.getValue("folders").jsonArray.map { e ->
                val o = e.jsonObject
                fun s(k: String) = o[k]?.jsonPrimitive?.content
                val n = o["next"]?.takeIf { !it.toString().equals("null", true) }?.jsonObject
                FolderItem(
                    id = s("id")!!, name = s("name")!!, state = s("state")!!, locked = o.getValue("locked").jsonPrimitive.boolean,
                    order = o.getValue("order").jsonPrimitive.boolean,
                    next = n?.let { FolderNext(it.getValue("yours").jsonPrimitive.boolean, it["due"]?.takeIf { d -> d.toString() != "null" }?.jsonPrimitive?.content) },
                    activity = o.getValue("activity").jsonPrimitive.long, newMails = o.getValue("newMails").jsonPrimitive.int,
                    newMailAt = o.getValue("newMailAt").jsonPrimitive.long, stepAt = o.getValue("stepAt").jsonPrimitive.long,
                    lastMail = o["lastMail"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.content,
                    busy = o.getValue("busy").jsonPrimitive.boolean,
                    stop = o["stop"]?.jsonObject?.let { FolderStop(it.getValue("why").jsonPrimitive.content, it.getValue("who").jsonPrimitive.content, it.getValue("since").jsonPrimitive.content, it.getValue("needs").jsonPrimitive.boolean,
                        it["boxes"]?.jsonArray.orEmpty().map { b -> b.jsonObject.let { x -> FolderBox(x.getValue("id").jsonPrimitive.content, x.getValue("name").jsonPrimitive.content) } }, it["first"]?.jsonPrimitive?.long ?: 0) },
                    lookedAt = o["lookedAt"]?.jsonPrimitive?.long ?: 0,
                    changed = o["changed"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.content,
                    kind = o["kind"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.content.orEmpty(),
                    tripFrom = o["tripFrom"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.content,
                    tripTo = o["tripTo"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.content,
                    orders = o["orders"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.int ?: 0,
                    mails = o["mails"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.int ?: 0,
                    tripClosed = o["tripClosed"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.boolean ?: false,
                    refunded = o["refunded"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.boolean ?: false,
                    closedOn = o["closedOn"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.content,
                    todayCount = o["todayCount"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.int ?: 0,
                )
            }
            val inTurn = c.getValue("inTurn").jsonArray.map { it.jsonPrimitive.content }.toSet()
            val big = c.getValue("big").jsonPrimitive.boolean
            val exp = c.getValue("expect").jsonObject
            val eh = exp.getValue("home").jsonObject
            val home = FolderShelfRules.home(folders, today, big, inTurn)
            assertEquals("$id: home rows", eh.getValue("rows").jsonArray.map { it.jsonPrimitive.content }, home.rows.map { it.id })
            assertEquals("$id: all folders", eh.getValue("allFolders").jsonPrimitive.int, home.allFolders)
            assertEquals("$id: more need", eh.getValue("moreNeed").jsonPrimitive.int, home.moreNeed)
            assertEquals("$id: closed", eh.getValue("closed").jsonPrimitive.int, home.closed)
            assertEquals("$id: count", eh.getValue("count").jsonPrimitive.content, home.countLine)
            eh["moreNew"]?.let { assertEquals("$id: more new", it.jsonPrimitive.int, home.moreNew) }
            eh["countShort"]?.let { assertEquals("$id: short count", it.jsonPrimitive.content, home.countShort) }
            val ep = exp.getValue("page").jsonArray
            val page = FolderShelfRules.page(folders, today)
            assertEquals("$id: page keys", ep.map { it.jsonObject.getValue("key").jsonPrimitive.content }, page.map { it.key })
            assertEquals("$id: page titles", ep.map { it.jsonObject.getValue("title").jsonPrimitive.content }, page.map { it.title })
            assertEquals("$id: page rows", ep.map { it.jsonObject.getValue("rows").jsonArray.map { r -> r.jsonPrimitive.content } }, page.map { g -> g.rows.map { it.id } })
            val faults = exp["faults"]?.jsonArray.orEmpty().map { x -> x.jsonObject.let { f -> FolderFault(f.getValue("words").jsonPrimitive.content, f.getValue("action").jsonPrimitive.content, f.getValue("box").jsonPrimitive.content) } }
            assertEquals("$id: faults on Chats", faults, home.faults)
            assertEquals("$id: faults on the page", faults, page.firstOrNull { it.key == "needs" }?.faults.orEmpty())
            exp["moreFaults"]?.let { assertEquals("$id: more faults", it.jsonPrimitive.content, FolderShelfRules.moreFaults(faults)) }
            exp["above"]?.jsonObject?.forEach { (f, words) -> assertEquals("$id: $f under the line", words.jsonPrimitive.content, FolderShelfRules.stands(page.flatMap { it.rows }.first { it.id == f }, today, false, above = true)) }
            val st = exp.getValue("stands").jsonObject
            for (f in folders) st[f.id]?.jsonObject?.let { e ->
                assertEquals("$id: ${f.id} normal", e.getValue("normal").jsonPrimitive.content, FolderShelfRules.stands(f, today, false))
                assertEquals("$id: ${f.id} short", e.getValue("short").jsonPrimitive.content, FolderShelfRules.stands(f, today, true))
            }
        }
        for (el in doc["todayCases"]?.jsonArray.orEmpty()) {
            val c = el.jsonObject
            val id = c.getValue("id").jsonPrimitive.content
            val today = LocalDate.parse(c.getValue("today").jsonPrimitive.content)
            val state = FolderState(emptyList(), VectorEntries.ofRows(c.getValue("entries").jsonArray))
            assertEquals("$id: today count", c.getValue("expect").jsonPrimitive.int, FolderShelfRules.todayCount(state, today))
        }
    }

    @Test fun aLookThatStoppedCountsItsTriesAsTheSharedCasesSay() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/folder-shelf.json")!!.readText()).jsonObject
        val cases = doc.getValue("stopCases").jsonArray
        assertEquals(17, cases.size)
        for (el in cases) {
            val c = el.jsonObject; val id = c.getValue("id").jsonPrimitive.content; val e = c.getValue("expect").jsonObject
            val start = 1_798_000_000_000L
            val s = c.getValue("tries").jsonArray.map { it.jsonObject }.fold(null as LookStop?) { was, t ->
                LookStop.after(was, t.getValue("why").jsonPrimitive.content, t.getValue("who").jsonPrimitive.content, start + t.getValue("hour").jsonPrimitive.long * 3_600_000L, t["boxes"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content })
            }!!
            assertEquals("$id: needs", e.getValue("needs").jsonPrimitive.boolean, s.needs)
            assertEquals("$id: why", e.getValue("why").jsonPrimitive.content, s.why)
            assertEquals("$id: tries", e.getValue("tries").jsonPrimitive.int, s.tries)
            assertEquals("$id: mailboxes", e["boxes"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }, s.boxes)
        }
    }

    /** Folders in any state: the number in the heading is what stands under it, and each of these says why. */
    @Test fun theCountIsWhatSaysWhy() {
        val today = "2026-12-27"; val r = java.util.Random(338)
        val whys = listOf(LookStop.SIGN_IN, LookStop.SERVICE, LookStop.KEY, LookStop.SERVER, LookStop.MAIL, LookStop.OTHER, LookStop.OFFLINE)
        val dues = listOf(null, "2026-12-01", "2026-12-26", "2026-12-27", "2026-12-30", "2027-03-01")
        val reason = Regex("things? today|Your turn|your turn|was due|Not read to the end")
        repeat(3_000) { round ->
            val l = (0 until r.nextInt(12)).map { i ->
                val why = whys[r.nextInt(whys.size)]
                FolderItem("$i", "Matter $i", if (r.nextInt(6) == 0) "closed" else "kept", locked = r.nextInt(6) == 0, order = r.nextInt(12) == 0,
                    next = if (r.nextBoolean()) null else FolderNext(r.nextBoolean(), dues[r.nextInt(dues.size)]), activity = r.nextInt(4).toLong(), newMails = r.nextInt(3), newMailAt = r.nextInt(3).toLong(),
                    stop = if (r.nextBoolean()) null else FolderStop(why, "Gmail", "2026-12-2${r.nextInt(6)}", why != LookStop.OFFLINE && r.nextBoolean(), if (why == LookStop.SIGN_IN || (why == LookStop.KEY || why == LookStop.MAIL) && r.nextBoolean()) listOf(FolderBox("${r.nextInt(3)}", "Mail ${r.nextInt(2)}")) else emptyList(), r.nextInt(5).toLong()),
                    todayCount = if (r.nextInt(5) == 0) 1 + r.nextInt(2) else 0, lookedAt = r.nextInt(5).toLong())
            }
            val page = FolderShelfRules.page(l, today); val needs = page.firstOrNull { it.key == "needs" }; val faults = needs?.faults.orEmpty()
            fun says(f: FolderItem) = FolderShelfRules.stands(f, today, false, above = true)
            assertEquals("$round: the heading", if (needs == null) null else "Needs you \u00b7 ${needs.rows.size + faults.size}", needs?.title)
            for (g in page) if (g.key != "closed") for (f in g.rows) assertEquals("$round: ${says(f)}", g.key == "needs", reason.containsMatchIn(says(f)))
            assertEquals("$round: said once", emptyList<String>(), page.flatMap { it.rows }.map(::says).filter { w -> faults.any { it.words in w } || "needs you" in w || "refused" in w || "not answered" in w })
            assertEquals("$round: each fault once", faults.size, faults.map { it.words to it.box }.toSet().size)
            for (big in listOf(false, true)) {
                val turn = l.filter { r.nextInt(5) == 0 }.map { it.id }.toSet(); val home = FolderShelfRules.home(l, today, big, turn)
                assertEquals("$round: Chats", faults, home.faults)
                val left = needs?.rows.orEmpty().count { n -> n.id !in turn && home.rows.none { it.id == n.id } }
                assertEquals("$round: left over", left, home.moreNeed)
                if (left > 0) assertEquals("$round: it is counted", true, "$left need" in home.countLine)
                for (g in page.filter { it.key != "closed" }.map { g -> g.rows.map { it.id } }) assertEquals("$round: the page has the same order", g.filter { id -> home.rows.any { it.id == id } }, home.rows.map { it.id }.filter { it in g })
            }
            // What is in a locked folder changes nothing but its own row.
            val other = l.map { if (it.locked) it.copy(newMails = 5, next = FolderNext(true, "2026-12-01"), stop = FolderStop(LookStop.SIGN_IN, "Proton", "2026-12-20", true, listOf(FolderBox("9", "Proton"))), lookedAt = 99) else it }
            assertEquals("$round: locked", page.map { g -> Triple(g.title, g.faults, g.rows.map { it.id }) }, FolderShelfRules.page(other, today).map { g -> Triple(g.title, g.faults, g.rows.map { it.id }) })
        }
    }
}
