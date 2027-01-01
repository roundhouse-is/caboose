package app.caboose.parcel

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The shared cases of parcels.json, read exactly as the iPhone app reads them. */
class ParcelRulesTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/parcels.json")!!.readText()).jsonObject
    private val zone = ZoneId.of("Europe/Berlin")
    private val services = Json { ignoreUnknownKeys = true }.decodeFromJsonElement<List<ParcelService>>(doc["services"]!!)
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.booleanOrNull == true
    private fun ms(t: String) = LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()
    private fun each(k: String, body: (JsonObject, String) -> Unit) = doc[k]!!.jsonArray.forEach { body(it.jsonObject, "$k: ${it.jsonObject.s("name")}") }
    private fun week(k: String) = when (k) { "week" -> doc["week"]!!.jsonArray.map { it.jsonPrimitive.content }; "all" -> List(7) { "00:00-23:59" }; else -> emptyList() }

    @Test fun `both phones ask the same`() = assertEquals(doc.s("ask") to doc.s("check"), ParcelRead.ASK to ParcelRead.CHECK)
    @Test fun `the last day follows the table`() = each("days") { c, n ->
        val u = ParcelDays.of(LocalDate.parse(c.s("mail")), c.s("words"), c.s("date"), c.s("count").toIntOrNull() ?: 0, services.firstOrNull { it.name == c.s("service") }, clock = LocalTime.parse(c.s("time").ifEmpty { "09:00" }))
        // A reminder alone, on its own day.
        assertEquals(n, c.s("day") to c.s("basis"), u.day to u.basis)
        if ("said" in c) assertEquals(n, c.s("said"), u.words)
    }
    @Test fun `two mails agree on one day`() = each("join") { c, n ->
        fun k(o: JsonObject) = ParcelUntil(o.s("day"), o.s("basis"), o.s("at").toLong())
        val a = k(c["a"]!!.jsonObject); val b = k(c["b"]!!.jsonObject)
        for (r in listOf(ParcelDays.join(a, b), ParcelDays.join(b, a))) assertEquals(n, c.s("day") to c.s("basis"), r.day to r.basis)
    }
    @Test fun `what is kept of an answer stands in the mail`() = each("read") { c, n ->
        val p = ParcelRead.accept(c.s("text"), c.s("from"), ms(c.s("mail") + "T09:00"), c["answer"]!!.jsonObject, zone, services, twice = c.b("twice"))
        val w = c["want"] as? JsonObject
        if (w == null) { assertEquals(n, null, p); return@each }
        val got = mapOf("state" to p?.state, "kind" to p?.kind, "carrier" to p?.carrier, "number" to p?.number, "shop" to p?.shop, "place" to p?.place, "street" to p?.street, "town" to p?.town, "day" to p?.until?.day,
            "basis" to p?.until?.basis, "code" to p?.code, "bring" to p?.bring, "for" to p?.forName, "asks" to p?.asks, "news" to p?.news, "written" to p?.written, "said" to p?.until?.words)
        for ((k, v) in w) if (k == "hours") assertEquals("$n $k", v.jsonArray.map { it.jsonPrimitive.content }, p?.hours) else assertEquals("$n $k", v.jsonPrimitive.content, got[k])
    }
    @Test fun `who sent it decides how much is believed`() = each("trust") { c, n ->
        assertEquals(n, c.s("want"), ParcelTrust.of(c.b("failed"), c.b("proven"), c.b("known"), c.b("ours"), c.b("relay"), c.b("relayProven"), c.b("fits"), c.b("poses"), c.b("silent"), c.s("asks")))
    }
    private fun parcel(c: JsonObject) = Parcel(id = "p", carrier = "Parcelway", number = c.s("number").ifEmpty { "551200987705" }, kind = c.s("kind").ifEmpty { "shop" }, place = c.s("place").ifEmpty { "Kiosk Lindenblatt" },
        until = ParcelUntil(c.s("day"), c.s("basis"), ms(c.s("mail").ifEmpty { "2027-01-07T09:00" }), c.s("said")), hours = week(c.s("hours")), trust = c.s("trust").ifEmpty { "checked" }, real = c.b("real"), news = c.s("news"), state = c.s("state").ifEmpty { "waiting" },
        mails = listOf(ParcelMail(at = ms(c.s("mail").ifEmpty { "2027-01-07T09:00" }))))
    @Test fun `each moment has its words and its notices`() = each("plan") { c, n ->
        val p = parcel(c); val now = LocalDateTime.parse(c.s("now")); val phase = ParcelPlan.phase(p, now, c.s("region"), zone)
        assertEquals(n, c.s("phase"), phase)
        assertEquals(n, c.b("count"), phase == ParcelPlan.LAST)
        assertEquals(n, c.s("title"), ParcelPlan.title(p, phase))
        assertEquals(n, c.s("detail"), ParcelPlan.detail(p, now, c.s("region"), zone))
        // One that rang more than a day ago is over, so only those of now and later are named.
        assertEquals(n, c["notices"]!!.jsonArray.map { it.jsonPrimitive.content }, if (phase == ParcelPlan.GONE || phase == ParcelPlan.ASK) emptyList<String>() else
            ParcelPlan.notices(p, c.s("region"), zone).filter { it.at >= now.minusMinutes(1) }.map { "${it.kind} ${it.at}" })
    }
    @Test fun `a notice says where only when the phone is open`() = each("words") { c, n ->
        val none = c.s("basis") == "none"
        val p = Parcel(carrier = "Parcelway", number = "551200987705", place = "Kiosk Lindenblatt", until = if (none) ParcelUntil(at = ms("2027-01-07T09:00"), words = c.s("said")) else ParcelUntil("2027-01-13", "counted", ms("2027-01-07T09:00")),
            hours = week(c.s("hours").ifEmpty { "week" }), bring = "Bitte bringen Sie Ihren Personalausweis mit.", mails = listOf(ParcelMail(at = ms("2027-01-07T09:00"))))
        val s = ParcelPlan.said(p, LocalDateTime.parse(c.s("now")), "", zone)
        assertEquals("$n ${c.s("notice")}", listOf("title", "text", "lockedTitle", "lockedText").map { c.s(it) }, listOf(s.title, s.text, s.lockedTitle, s.lockedText))
    }
    @Test fun `one answer may carry several parcels in a fixed order`() = each("readAll") { c, n ->
        val a = c["answer"]!!.jsonObject
        val l = ParcelRead.acceptAll(c.s("text"), c.s("from"), ms(c.s("mail") + "T09:00"), a, zone, services, twice = c.b("twice"))
        val want = c["want"]!!.jsonArray.map { it.jsonObject }
        assertEquals(n, want.size, l.size)
        if ("closes" in c) assertEquals("$n closes", c.b("closes"), ParcelRead.closes(a))
        if ("waits" in c) assertEquals("$n waits", c.b("waits"), ParcelRead.waits(a))
        if ("said" in c) assertEquals("$n said", c.s("said"), ParcelRead.said(a))
        for ((w, p) in want.zip(l)) {
            val got = mapOf("state" to p.state, "kind" to p.kind, "carrier" to p.carrier, "number" to p.number, "shop" to p.shop, "place" to p.place,
                "day" to p.until.day, "basis" to p.until.basis, "code" to p.code, "news" to p.news)
            for ((k, v) in w) assertEquals("$n $k", v.jsonPrimitive.content, got[k])
        }
    }
    @Test fun `equal entries tie-break on extracted order`() {
        val text = "Your parcel is ready at Kiosk Lindenblatt. Orders ORD-2 and ORD-1."
        val a = Json.parseToJsonElement("""{"parcels":[{"waits":"yes","words":"is ready at Kiosk Lindenblatt","kind":"shop","carrier":"Parcelway","order":"ORD-2","shop":"Voltwerk","place":{"name":"Kiosk Lindenblatt"}},{"waits":"yes","words":"is ready at Kiosk Lindenblatt","kind":"shop","carrier":"Parcelway","order":"ORD-1","shop":"Voltwerk","place":{"name":"Kiosk Lindenblatt"}}]}""").jsonObject
        val l = ParcelRead.acceptEntries(text, "info@parcelway.example", ms("2027-01-07T09:00"), a, zone, services)
        assertEquals(1, l.size)
        assertEquals("ORD-1", l.single().order)
    }
    @Test fun `one parcel is one record`() = each("merge") { c, n ->
        var at = 0
        fun one(o: JsonObject) = Parcel(carrier = "Parcelway", number = o.s("number"), shop = o.s("shop"), place = o.s("place"), code = o.s("code"), until = ParcelUntil(o.s("day"), o.s("basis").ifEmpty { "none" }, ++at * 1000L), trust = o.s("trust").ifEmpty { "checked" },
            state = o.s("state").ifEmpty { "waiting" }, stateAt = at * 1000L, mine = o.b("mine"), real = o.b("real"), news = o.s("news"), asks = o.s("asks"), mails = listOf(ParcelMail(messageId = "<$at@x>", at = at * 1000L, sender = o.s("sender").ifEmpty { "info@parcelway.example" })))
        val first = (c["first"] as? JsonObject)?.let { listOf(one(it).copy(id = "1")) }.orEmpty()
        val all = ParcelJoin.add(first, one(c["then"]!!.jsonObject)) { "2" }
        assertEquals(n, c.s("records").toInt(), all.size)
        if (c.s("records") == "1") { if ("day" in c) assertEquals(n, c.s("day"), all[0].until.day); assertEquals(n, c.s("state"), all[0].state)
            if ("news" in c) assertEquals(n, c.s("news"), all[0].news); if ("real" in c) assertEquals(n, c.b("real"), all[0].real) }
    }
    @Test fun `a sender counts by the domain that is his`() = doc["senders"]!!.jsonArray.map { it.jsonObject }.forEach { assertEquals(it.s("host"), it.s("name"), ParcelServices.ofHost(it.s("host"))?.name.orEmpty()) }
    @Test fun `a picture does not lead to another host by itself`() = each("follow") { c, n -> assertEquals(n, c.b("want"), ParcelLink.follows(c.s("from"), c.s("to"), c.b("tapped"))) }
}
