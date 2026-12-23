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
                    busy = o.getValue("busy").jsonPrimitive.boolean, stopped = o.getValue("stopped").jsonPrimitive.boolean,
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
            val ep = exp.getValue("page").jsonArray
            val page = FolderShelfRules.page(folders, today)
            assertEquals("$id: page keys", ep.map { it.jsonObject.getValue("key").jsonPrimitive.content }, page.map { it.key })
            assertEquals("$id: page titles", ep.map { it.jsonObject.getValue("title").jsonPrimitive.content }, page.map { it.title })
            assertEquals("$id: page rows", ep.map { it.jsonObject.getValue("rows").jsonArray.map { r -> r.jsonPrimitive.content } }, page.map { g -> g.rows.map { it.id } })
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
}
