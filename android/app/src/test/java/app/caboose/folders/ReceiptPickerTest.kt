package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The picker rows, running total and receipt details in receipt-picker.json, which the iPhone app reads too. */
class ReceiptPickerTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/receipt-picker.json")!!.readText()).jsonObject
    private val rows = doc["rows"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }

    private fun offer(row: JsonObject, idx: Int) = ReceiptOffer(
        account = "1", box = "all", uid = (idx + 1).toLong(),
        messageId = "<${row.s("id")}@receipt-picker.example>",
        subject = row.s("subject"), sender = row.s("sender"), senderName = row.s("senderName"),
        at = Instant.parse(row.s("at")).toEpochMilli(), amount = row.s("amount"),
        ticked = row["counted"]?.jsonPrimitive?.boolean ?: true,
    )

    private fun info(row: JsonObject) = ReceiptPicker.read(row.s("text"))

    @Test fun theInstructionIsTheSameOnBothPhones() {
        assertEquals("Tick the receipts that belong to this trip.", doc.s("instruction"))
        assertEquals(doc.s("instruction"), ReceiptPicker.INSTRUCTION)
        assertEquals("Open the mail", ReceiptPicker.OPEN_MAIL)
        assertEquals("Counts for this trip", ReceiptPicker.CHOICE)
    }

    @Test fun eachRowShowsItsTitleLineSpokenLabelAndCheckbox() {
        assertTrue(rows.size >= 11)
        for ((idx, row) in rows.withIndex()) {
            val id = row.s("id")
            val o = offer(row, idx)
            val zone = ZoneId.of(row.s("zone"))
            val counted = row["counted"]!!.jsonPrimitive.boolean
            val got = info(row)
            assertEquals("$id title", row.s("title"), ReceiptPicker.title(o))
            assertEquals("$id line", row.s("line"), ReceiptPicker.line(o, zone, got))
            assertEquals("$id spoken", row.s("spoken"), ReceiptPicker.spoken(o, zone, got))
            assertEquals("$id check", row.s("check"), ReceiptPicker.checkbox(counted))
            assertFalse("$id line shows an address", ReceiptPicker.line(o, zone, got).contains("@"))
            assertFalse("$id line shows a relay", ReceiptPicker.line(o, zone, got).contains("[via ", ignoreCase = true))
            val merchant = ReceiptPicker.merchant(o)
            if (merchant.isNotEmpty()) {
                val titleWords = ReceiptPicker.title(o).lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()
                val whatWords = ReceiptPicker.what(o).lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()
                assertTrue("$id repeats a word on both lines", (titleWords intersect whatWords).isEmpty())
                assertFalse("$id title shows the full subject", ReceiptPicker.title(o) == row.s("subject"))
            } else {
                assertNotEquals("$id title uses a placeholder", "Unknown sender", ReceiptPicker.title(o))
            }
        }
    }

    @Test fun rowsAreOrderedOldestFirstByWhenEachHappened() {
        val byId = rows.mapIndexed { idx, row -> row.s("id") to (offer(row, idx) to info(row)) }.toMap()
        val cases = doc["order"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val zone = ZoneId.of(c.s("zone"))
            val input = c.all("rows").map { byId.getValue(it).first }
            val infos = c.all("rows").associate { id -> byId.getValue(id).let { it.first.key to it.second } }
            val got = ReceiptPicker.sorted(input, zone, infos).map { it.messageId.removePrefix("<").substringBefore("@") }
            assertEquals(c.s("id"), c.all("expect"), got)
        }
    }

    @Test fun defaultSelectionSkipsUntickedOffersAndOldJsonDefaultsTicked() {
        val offers = rows.mapIndexed { idx, row -> offer(row, idx) }
        val expected = doc.all("defaultSelected").map { "<$it@receipt-picker.example>" }.toSet()
        assertEquals(expected, ReceiptPicker.defaultKeys(offers))
        val legacy = """{"account":"1","box":"all","uid":7,"messageId":"<old@trip.example>","subject":"Your ride receipt","sender":"r@t.example","senderName":"Taxis Lisboa","at":1805404500000,"amount":"14.20 EUR"}"""
        assertTrue(Json.decodeFromString(ReceiptOffer.serializer(), legacy).ticked)
    }

    @Test fun theRunningTotalCountsOnlyTickedReceipts() {
        val offers = rows.mapIndexed { idx, row -> row.s("id") to offer(row, idx) }.toMap()
        for (c in doc["totals"]!!.jsonArray.map { it.jsonObject }) {
            val ticked = c.all("ticked").map { offers[it]!! }
            assertEquals(c.s("id"), c.s("expect"), ReceiptPicker.total(ticked))
        }
    }

    @Test fun detailsShowTheReceiptAndTheSafeSender() {
        val byId = rows.associateBy { it.s("id") }
        for (c in doc["details"]!!.jsonArray.map { it.jsonObject }) {
            val row = byId.getValue(c.s("row"))
            val idx = rows.indexOf(row)
            val e = c.getValue("expect").jsonObject
            val o = offer(row, idx)
            val zone = ZoneId.of(row.s("zone"))
            val d = ReceiptPicker.details(o, zone, info(row))
            assertEquals(c.s("id") + " merchant", e.s("merchant"), d.merchant)
            assertEquals(c.s("id") + " when", e.s("when"), d.whenText)
            assertEquals(c.s("id") + " amount", e.s("amount"), d.amount)
            assertEquals(c.s("id") + " place", e.s("place"), d.place)
            assertEquals(c.s("id") + " subject", e.s("subject"), d.subject)
            assertEquals(c.s("id") + " sender", e.s("sender"), d.sender)
            assertEquals(c.s("id") + " text", e.s("text"), d.text)
            assertFalse(c.s("id") + " sender is an address", d.sender.contains("@"))
            assertEquals(c.s("id") + " open", e.s("open"), ReceiptPicker.OPEN_MAIL)
            assertEquals(c.s("id") + " choice", e.s("choice"), ReceiptPicker.CHOICE)
        }
    }
}
