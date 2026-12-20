package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** Round 2e vectors: Book words, reason out until tapped, no folder data, and the doctors tool. */
class Health2eVectorsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/health.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.o(k: String) = getValue(k).jsonObject
    private fun JsonObject.a(k: String) = getValue(k).jsonArray.map { it.jsonObject }

    @Test fun bookingWordsMatchSharedCases() {
        val booking = doc.o("booking")
        for (c in booking.a("words")) {
            val got = HealthBooking.words(
                region = c.s("region"),
                insurance = c.s("insurance"),
                kind = c.s("kind"),
                custom = c.s("custom"),
                name = c.s("name_fill"),
                reason = c.s("reason"),
                addReason = c["add_reason"]!!.jsonPrimitive.boolean,
            )
            val want = c.o("expect")
            assertEquals(c.s("name") + " primary", want.s("primary"), got.primary)
            assertEquals(c.s("name") + " secondary", want["secondary"]?.jsonPrimitive?.contentOrNull, got.secondary)
            assertEquals(c.s("name") + " online", want.s("online"), got.online)
            assertEquals(c.s("name") + " mail subject", want.s("mail_subject"), got.mailSubject)
            assertEquals(c.s("name") + " mail subject line", want.s("mail_subject_line"), HealthBooking.mailSubjectLine(got))
            assertEquals(c.s("name") + " mail body", want.s("mail_body"), HealthBooking.mailDraft("x@example.test", got).body)
            assertEquals(c.s("name") + " mail preview", want["mail_preview"]?.jsonPrimitive?.contentOrNull, got.secondary)
        }
    }

    @Test fun bookingTemplatesMatchSharedText() {
        val templates = doc.o("booking").o("templates")
        for ((k, v) in templates) {
            assertEquals(k, v.jsonPrimitive.content, HealthBooking.template(k))
        }
        assertEquals(doc.o("booking").s("default_name"), HealthBooking.defaultName(""))
        assertEquals(doc.o("booking").o("kind_words").o("de").s("dermatologist"), HealthBooking.kindWord("de", "dermatologist", ""))
        assertEquals(doc.o("booking").o("kind_words").o("en").s("dermatologist"), HealthBooking.kindWord("en", "dermatologist", ""))
    }

    @Test fun bookingWordsNeverCarryFolderData() {
        val got = HealthBooking.words(
            region = "DE", insurance = "public", kind = "dermatologist", custom = "",
            name = "Sam Example", reason = "Abklärung eines Muttermals", addReason = true,
        )
        val joined = listOfNotNull(got.primary, got.secondary, got.online).joinToString("\n")
        for (secret in listOf("Ramipril", "Metformin", "Arterielle Hypertonie", "M51.2", "6.1 mmol", "I10.90")) {
            assertFalse("folder data leaked: $secret", joined.contains(secret))
        }
    }

    @Test fun bookingReasonIsOutUntilAdded() {
        val without = HealthBooking.words(
            region = "GB", insurance = "nhs", kind = "dermatologist", custom = "",
            name = "Sam Example", reason = "Mole check", addReason = false,
        )
        assertFalse(without.primary.contains("Mole check"))
        val with = HealthBooking.words(
            region = "GB", insurance = "nhs", kind = "dermatologist", custom = "",
            name = "Sam Example", reason = "Mole check", addReason = true,
        )
        assertTrue(with.primary.endsWith("\n\nReason for referral: Mole check"))
    }

    @Test fun bookingReferralCodeGroupsDigitsForDisplayOnly() {
        for (c in doc.o("booking").a("code_display")) {
            assertEquals(c.s("raw"), c.s("expect"), HealthBooking.groupCode(c.s("raw")))
        }
        assertEquals("1234 5678 9012", HealthBooking.groupCode("123456789012"))
    }

    @Test fun conciseFolderDatesMatchSharedCases() {
        val dates = doc.o("dates")
        for (c in dates.a("brief")) assertEquals(c.s("iso"), c.s("expect"), HealthDates.brief(LocalDate.parse(c.s("iso"))))
        for (c in dates.a("day")) assertEquals(c.s("iso"), c.s("expect"), HealthDates.day(LocalDate.parse(c.s("iso"))))
    }

    @Test fun booking116117NeedsGermanyPublicAndTwelveDigitCode() {
        assertTrue(HealthBooking.can116117("DE", "public", "123456789012"))
        assertFalse(HealthBooking.can116117("DE", "public", "12345"))
        assertFalse(HealthBooking.can116117("DE", "private", "123456789012"))
        assertFalse(HealthBooking.can116117("GB", "nhs", "123456789012"))
        assertFalse(HealthBooking.can116117("DE", "public", "12345678901x"))
    }

    @Test fun doctorToolTextMatchesSharedText() {
        val t = doc.o("doctors_tool")
        assertEquals(t.s("name"), DoctorTool.NAME)
        assertEquals(t.s("description"), HealthWords.DOCTORS_TOOL)
        assertEquals(t.s("refusal"), HealthWords.DOCTOR_TOOL_REFUSAL)
        assertEquals(t.s("kind"), DoctorTool.KIND_ARG)
        assertEquals(t.s("place"), DoctorTool.PLACE_ARG)
        assertEquals(t.s("languages"), DoctorTool.LANGUAGES_ARG)
        assertEquals(
            t.s("answer").replace("{n}", "3").replace("{kind}", "dermatologist").replace("{place}", "Köln"),
            HealthWords.doctorToolAnswer(3, "dermatologist", "Köln"),
        )
        assertEquals(t.s("plan_title"), HealthWords.doctorPlanTitle("dermatologist", "Köln"))
        for (c in t.a("plan_summary")) {
            assertEquals(
                c.s("region"),
                c.s("expect"),
                DoctorTool.planSummary(c.s("region"), c.s("insurance"), c.get("languages")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()),
            )
        }
    }

    @Test fun doctorToolJoinsOnlyWithHealthFolderAndWebSearchAndStays() {
        assertFalse(DoctorTool.available(hasHealthFolder = false, hasWebSearch = false, carried = false))
        assertFalse(DoctorTool.available(hasHealthFolder = true, hasWebSearch = false, carried = false))
        assertFalse(DoctorTool.available(hasHealthFolder = false, hasWebSearch = true, carried = false))
        assertTrue(DoctorTool.available(hasHealthFolder = true, hasWebSearch = true, carried = false))
        assertTrue(DoctorTool.available(hasHealthFolder = false, hasWebSearch = false, carried = true))
        assertEquals(HealthWords.DOCTOR_TOOL_REFUSAL, DoctorTool.checkKind(""))
        assertEquals(HealthWords.DOCTOR_TOOL_REFUSAL, DoctorTool.checkKind("   "))
        assertNull(DoctorTool.checkKind("dermatologist"))
    }
}
