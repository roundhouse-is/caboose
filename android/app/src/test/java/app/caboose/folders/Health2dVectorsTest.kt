package app.caboose.folders

import app.caboose.place.Spot
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Round 2d vectors: people roles, away notices, doctor queries, facts, flags, cards, sorting and expiry. */
class Health2dVectorsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/health.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.o(k: String) = getValue(k).jsonObject
    private fun JsonObject.a(k: String) = getValue(k).jsonArray.map { it.jsonObject }
    private fun JsonObject.strList(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }
    private fun JsonObject.objOrNull(k: String) = (this[k] as? JsonObject)
    private fun JsonObject.arrOrNull(k: String) = (this[k] as? JsonArray)

    private fun page(c: JsonObject): DoctorFind.DoctorPageInfo =
        DoctorFind.read(c.s("page"), c.o("said").toString(), c.s("url"), c.s("read"), c.s("kind"))

    @Test fun peopleRolesAndAwayNoticesMatchSharedCases() {
        val pe = doc.o("people")
        for (r in pe.a("roles")) {
            assertEquals(r.s("label"), HealthPeople.roleLabel(r.s("role")))
        }
        for (c in pe.a("stored")) {
            val e = FolderEntry(kind = "person", label = "", value = "Dr Lena Beispiel", words = "Radiologist", quote = "", plan = c.s("input"))
            val info = HealthPeople.parse(e)
            assertEquals(c.s("role"), info.role)
            if (c.s("input").isNotEmpty()) {
                assertEquals(c.s("encoded"), HealthPeople.encode(info))
            }
            assertEquals(c.s("encoded"), if (info == HealthPeople.PersonInfo()) "" else HealthPeople.encode(info))
        }
        for (c in pe.a("place_dedupe")) {
            assertEquals(c.s("place"), c.s("expect"), HealthPeople.placeLine(c.s("words"), c.s("place")))
        }
        for (c in pe.a("away")) {
            val n = c.o("notice")
            val notice = FolderEntry(kind = "notice", label = n.s("kind"), value = "", quote = n.s("quote"), at = 1_000L,
                plan = HealthOrders.encodeNotice(NoticeInfo(kind = n.s("kind"), from = n.s("from"), to = n.s("to"), doctor = n.s("doctor"), seen = "2026-12-14")))
            val info = HealthPeople.PersonInfo(role = c.s("role"))
            val person = FolderEntry(kind = "person", label = "doctor", value = c.s("name"), words = "Dermatologist", quote = "", plan = HealthPeople.encode(info))
            val got = HealthPeople.awayLine(person, listOf(notice), ZoneOffset.UTC)
            assertEquals(c.s("name") + " " + c.s("role"), c["expect"]?.jsonPrimitive?.contentOrNull, got)
        }
    }

    @Test fun doctorQueriesMatchSharedCases() {
        val d = doc.o("doctors")
        for (c in d.a("queries")) {
            assertEquals(c.s("name"), c.strList("expect"), DoctorFind.queries(c.s("region"), c.s("kind"), c.s("town"), c.s("language"), ""))
        }
    }

    @Test fun doctorInstructionMatchesSharedText() {
        val d = doc.o("doctors")
        assertEquals(d.s("instruction"), HealthWords.DOCTOR_FACTS)
        assertEquals(d.s("instruction").replace("{kind}", "Dermatologe") + "\n" + app.caboose.data.PersonLanguage.line("German"),
            HealthRead.doctorFacts("Dermatologe", "German"))
    }

    @Test fun doctorFactsKeepOnlyQuotedFields() {
        val d = doc.o("doctors")
        for (c in d.a("facts")) {
            val got = page(c)
            val want = c.o("expect")
            val wantFacts = want.o("facts")
            for ((k, v) in wantFacts) assertEquals(c.s("name") + " fact " + k, v.jsonPrimitive.content, got.facts[k].orEmpty())
            for (k in got.facts.keys) assertTrue(c.s("name") + " extra fact " + k + " = " + got.facts[k], k in wantFacts)
            val wantLists = want.o("lists")
            for (k in listOf("insurance", "languages", "booking")) {
                val expected = wantLists[k]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                assertEquals(c.s("name") + " " + k, expected, got.lists[k].orEmpty())
            }
            val wr = want.objOrNull("reviews")
            if (wr == null) assertNull(c.s("name") + " reviews", got.reviews)
            else {
                assertNotNull(c.s("name") + " reviews", got.reviews)
                assertEquals(wr.s("site"), got.reviews!!.site)
                assertEquals(wr.s("stars"), got.reviews!!.stars)
                assertEquals(wr.s("of"), got.reviews!!.of)
                assertEquals(wr.s("count").toInt(), got.reviews!!.count)
                assertEquals(wr.s("recent").toInt(), got.reviews!!.recent)
            }
            val wt = want.a("themes")
            assertEquals(c.s("name") + " themes", wt.size, got.themes.size)
            wt.zip(got.themes).forEach { (w, g) ->
                assertEquals(w.s("theme"), g.theme)
                assertEquals(w.s("count").toInt(), g.count)
                assertEquals(w.s("quote"), g.quote)
            }
        }
    }

    @Test fun doctorFlagsMatchSharedCases() {
        for (c in doc.o("doctors").a("flags")) {
            val info = DoctorFind.decodeCandidate(c.o("candidate").toString())
            val got = DoctorFind.flags(info)
            assertEquals(c.s("name"), c.strList("expect"), got.map { it.title })
        }
    }

    @Test fun doctorHoursMatchSharedCases() {
        for (c in doc.o("doctors").a("hours")) {
            assertEquals(c.s("raw"), c.s("expect"), HealthHours.display(c.s("raw")))
        }
    }

    @Test fun doctorCardRowsMatchSharedCases() {
        for (c in doc.o("doctors").a("cards")) {
            val info = DoctorFind.decodeCandidate(c.o("candidate").toString())
            val o = c.o("origin")
            val rows = DoctorFind.card(info, Spot(o["lat"]!!.jsonPrimitive.double, o["lon"]!!.jsonPrimitive.double))
            val want = c.o("expect")
            assertEquals(c.s("name") + " who", want.s("who"), rows.who)
            assertEquals(c.s("name") + " register", want.s("register"), rows.register)
            assertEquals(c.s("name") + " distance", want.s("distance"), rows.distance)
            assertEquals(c.s("name") + " new patients", want.s("new_patients"), rows.newPatients)
            assertEquals(c.s("name") + " insurance", want.s("insurance"), rows.insurance)
            assertEquals(c.s("name") + " languages", want.s("languages"), rows.languages)
            assertEquals(c.s("name") + " booking", want.s("booking"), rows.booking)
            assertEquals(c.s("name") + " hours", want.s("hours"), rows.hours)
            assertEquals(c.s("name") + " reviews", want.strList("reviews"), rows.reviews)
            assertEquals(c.s("name") + " themes", want.strList("themes"), rows.themes)
            assertEquals(c.s("name") + " flags", want.strList("flags"), rows.flags.map { it.title })
            assertEquals(c.s("name") + " flags line", want["flags_line"]?.jsonPrimitive?.contentOrNull, rows.flagsLine)
            assertEquals(c.s("name") + " not known", want.s("not_known"), rows.notKnown)
            assertEquals(
                c.s("name") + " row flags",
                want.o("row_flags").mapValues { it.value.jsonPrimitive.content },
                rows.rowFlags.mapValues { it.value.title },
            )
        }
    }

    @Test fun doctorSortAndExpiryMatchSharedCases() {
        val d = doc.o("doctors")
        for (c in d.a("sort")) {
            val list = c.a("candidates").map { x ->
                val days = when (val v = x["soonest_days"]) {
                    null, is JsonNull -> null
                    else -> v.jsonPrimitive.int
                }
                DoctorFind.CandidateInfo(name = x.s("name"), lat = x["lat"]?.jsonPrimitive?.doubleOrNull, lon = x["lon"]?.jsonPrimitive?.doubleOrNull, soonestDays = days)
            }
            val got = if (c["origin"] != null) {
                val o = c.o("origin")
                DoctorFind.sortNearest(list, Spot(o["lat"]!!.jsonPrimitive.double, o["lon"]!!.jsonPrimitive.double))
            } else DoctorFind.sortSoonest(list)
            assertEquals(c.s("name"), c.strList("expect"), got.map { it.name })
        }
        for (c in d.a("expiry")) {
            val now = LocalDate.parse("2026-12-14").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val at = now - c.s("days").toLong() * 86_400_000L
            assertEquals(c.s("name"), c["expired"]!!.jsonPrimitive.boolean, DoctorFind.expired(at, now, c["kept"]!!.jsonPrimitive.boolean))
        }
    }

    @Test fun excludedCandidatesRankBelowEligibleOnes() {
        val origin = Spot(50.938, 6.96)
        val closed = DoctorFind.CandidateInfo(
            name = "Dr Erika Muster", lat = 50.94, lon = 6.96, originLat = 50.938, originLon = 6.96,
            insurance = "public", soonestDays = 1,
            pages = listOf(DoctorFind.DoctorPageInfo(
                url = "https://praxis-markt.example/", host = "praxis-markt", kind = "official", ok = true,
                facts = mapOf("name" to "Dr Erika Muster", "new_patients" to "no", "closed" to "21 Dec to 3 Jan"),
                lists = mapOf("insurance" to listOf("private", "self_pay")),
            )),
        )
        val open = DoctorFind.CandidateInfo(
            name = "Dr Lena Haut", lat = 50.957, lon = 6.96, originLat = 50.938, originLon = 6.96,
            insurance = "public", soonestDays = 10,
            pages = listOf(DoctorFind.DoctorPageInfo(
                url = "https://hautpraxis-beispiel.example/", host = "hautpraxis-beispiel.example", kind = "official", ok = true,
                facts = mapOf("name" to "Dr Lena Haut", "new_patients" to "yes"),
                lists = mapOf("insurance" to listOf("public", "private")),
            )),
        )
        val unknown = DoctorFind.CandidateInfo(
            name = "Dr Max Muster", insurance = "public",
            pages = listOf(DoctorFind.DoctorPageInfo(
                url = "https://praxis-muster.example/", host = "praxis-muster.example", kind = "official", ok = true,
                facts = mapOf("name" to "Dr Max Muster"), lists = mapOf("insurance" to listOf("public")),
            )),
        )
        assertEquals(listOf("Dr Lena Haut", "Dr Max Muster", "Dr Erika Muster"),
            DoctorFind.sortNearest(listOf(closed, open, unknown), null).map { it.name })
        assertEquals(listOf("Dr Lena Haut", "Dr Max Muster", "Dr Erika Muster"),
            DoctorFind.sortSoonest(listOf(closed, open, unknown)).map { it.name })
        assertTrue(DoctorFind.flags(closed).all { it.detail.contains("praxis-markt.example") || it.title == "Identity unclear" })
        assertEquals(listOf("Dr Lena Haut", "Dr Max Muster", "Dr Erika Muster"),
            DoctorFind.sortNearest(listOf(closed, open, unknown), origin).map { it.name })
    }

    @Test fun referralLabelsAndRound2dWordsMatchSpec() {
        assertEquals("Find a dermatologist", HealthWords.findKind("Dermatologie"))
        assertEquals("Find an eye doctor", HealthWords.findKind("Augenheilkunde"))
        assertEquals("Find an ENT doctor", HealthWords.findKind("HNO"))
        assertEquals("Find a GP", HealthWords.findKind("Hausarzt"))
        assertEquals("Find a doctor: Radiologie", HealthWords.findKind("Radiologie"))
        assertEquals("dermatologist", HealthWords.referralKindKey("Dermatologie"))
        assertEquals("other", HealthWords.referralKindKey("Radiologie"))
        assertEquals("From the letter of 11 Dec 2026", HealthWords.fromLetter("11 Dec 2026"))
        assertEquals("email", HealthWords.BOOK_MAIL)
        assertEquals("Try any insurance", HealthWords.ANY_INSURANCE)
        assertEquals("No dermatologists found within 10\u00A0km who take public insurance and new patients", HealthWords.noDoctors("dermatologists", "public"))
        assertEquals("No dermatologists found within 10\u00A0km who take new patients", HealthWords.noDoctors("dermatologists", "any"))
        assertEquals("1 doctor found", HealthWords.doctorsFound(1))
        assertEquals("3 doctors found", HealthWords.doctorsFound(3))
    }
}
