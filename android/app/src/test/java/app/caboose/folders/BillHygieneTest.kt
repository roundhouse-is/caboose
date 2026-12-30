package app.caboose.folders

import app.caboose.shop.FoodRides
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Merchant keys, INR parsing and speech, non-EUR fallback, and receipt dedupe from bills-hygiene.json. */
class BillHygieneTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val doc = json.parseToJsonElement(javaClass.classLoader!!.getResource("bills-hygiene.json")!!.readText()).jsonObject
    private val today = LocalDate.parse("2026-12-30")
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    @Test fun `merchantKey strips legal suffixes while payeeKey stays strict`() {
        for (o in doc.getValue("merchantKeys").jsonArray.map { it.jsonObject }) {
            val name = o.str("name")
            assertEquals(name, o.str("key"), BillSections.merchantKey(name))
        }
        assertNotEquals(BillSections.payeeKey("Vanta Telecom Limited"), BillSections.payeeKey("Vanta Telecom Ltd."))
        assertEquals(BillSections.merchantKey("Vanta Telecom Limited"), BillSections.merchantKey("Vanta Telecom Ltd."))
        assertEquals(BillSections.merchantKey("Looma AI Limited"), BillSections.merchantKey("Looma AI Ltd."))
    }

    @Test fun `amount lines recognize INR and leading currency symbols`() {
        for (o in doc.getValue("amountLines").jsonArray.map { it.jsonObject }) {
            val line = o.str("line")
            val want = o.getValue("expect").jsonPrimitive.boolean
            val facts = BillSections.facts("Vanta Telecom", line)
            assertEquals(line, want, facts.lines.isNotEmpty())
        }
    }

    @Test fun `spoken amounts read INR in rupees and never guess EUR`() {
        for (o in doc.getValue("spokenInr").jsonArray.map { it.jsonObject }) {
            val info = FolderBill.Info(amount = o.str("amount"), currency = o.str("currency"))
            assertEquals(o.str("expect"), BillCases.spokenAmount(info))
        }
        assertEquals("1768 rupees 82", BillCases.spokenCents(176882L, "INR"))
        assertEquals("11.40, currency not read", BillCases.spokenCents(1140L, ""))
    }

    @Test fun `FoodRides total never silently assumes EUR`() {
        for (o in doc.getValue("foodRidesTotals").jsonArray.map { it.jsonObject }) {
            val items = o.getValue("items").jsonArray.map { el ->
                val x = el.jsonObject
                FoodRides.Item(x.str("kind"), x.str("day"), x.getValue("cents").jsonPrimitive.long, x.str("currency"))
            }
            assertEquals(o.str("id"), o.str("expect"), FoodRides.total(items))
        }
        assertEquals("EUR", BillMail.splitMoney("19.13 EUR").second)
        assertEquals("INR", BillMail.splitMoney("Rs. 1,768.82").second)
        assertEquals("INR", BillMail.splitMoney("₹ 1,768.82").second)
        assertEquals("", BillMail.splitMoney("19.13").second)
    }

    @Test fun `exact receipt duplicates merge silently and ambiguous pairs offer Compare`() {
        val zone = ZoneOffset.UTC
        for (o in doc.getValue("duplicates").jsonArray.map { it.jsonObject }) {
            val id = o.str("id")
            val a = json.decodeFromJsonElement(FolderBill.Info.serializer(), o.getValue("a"))
            val b = json.decodeFromJsonElement(FolderBill.Info.serializer(), o.getValue("b"))
            val mails = listOf(1L, 2L).map { n ->
                FolderMail(id = n, folderId = 1, account = "", box = "", uid = n, sender = "", subject = "Receipt $n", at = n * 1000L, text = "Receipt", place = FolderMail.IN, readAt = 1)
            }
            val steps = listOf(a, b).mapIndexed { idx, info ->
                val n = (idx + 1).toLong()
                FolderEntry(id = n, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info), quote = "Receipt", source = FolderEntry.MAIL, sourceId = n, at = n * 1000L, plan = FolderBill.write(info.copy(join = BillJoin.NEW)))
            }
            val cases = BillCases.of(FolderState(mails, steps, zone), zone, today)
            assertEquals("$id cases", o.getValue("expectCases").jsonPrimitive.int, cases.size)
            assertEquals("$id papers", o.getValue("expectPapers").jsonPrimitive.int, cases.first().papers.size)
            assertEquals("$id compare", o.getValue("expectCompare").jsonPrimitive.boolean, cases.any { it.compare != null })
        }
    }
}
