package app.caboose.contacts

import app.caboose.agent.Builtins
import app.caboose.agent.KeepRules
import app.caboose.agent.PartTools
import app.caboose.agent.StepText
import app.caboose.agent.Tier
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolRegistry
import app.caboose.agent.ToolShort
import app.caboose.agent.ToolStep
import app.caboose.agent.ruleHits
import app.caboose.audio.NumberWords
import app.caboose.audio.Speakable
import app.caboose.net.RhException
import app.caboose.ui.Kept
import app.caboose.ui.keptFrom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.Locale

class ContactsReadTest {
    private val vector: JsonObject by lazy {
        val raw = javaClass.classLoader!!.getResource("contacts.json")!!.readText()
        Json.parseToJsonElement(raw).jsonObject
    }

    private fun parseDateObj(o: JsonObject?): ContactDate? {
        if (o == null) return null
        val y = o["year"]?.let { if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.intOrNull }
        return ContactDate(y, o["month"]!!.jsonPrimitive.int, o["day"]!!.jsonPrimitive.int)
    }

    private fun parseContacts(arr: JsonArray): List<ContactRecord> = arr.map { el ->
        val o = el.jsonObject
        ContactRecord(
            name = o["name"]!!.jsonPrimitive.content,
            nicknames = o["nicknames"]!!.jsonArray.map { it.jsonPrimitive.content },
            relations = o["relations"]!!.jsonArray.map { r ->
                ContactRelation(r.jsonObject["label"]!!.jsonPrimitive.content, r.jsonObject["name"]!!.jsonPrimitive.content)
            },
            phones = o["phones"]!!.jsonArray.map { p ->
                LabeledValue(p.jsonObject["label"]!!.jsonPrimitive.content, p.jsonObject["value"]!!.jsonPrimitive.content)
            },
            emails = o["emails"]!!.jsonArray.map { e ->
                LabeledValue(e.jsonObject["label"]!!.jsonPrimitive.content, e.jsonObject["value"]!!.jsonPrimitive.content)
            },
            addresses = o["addresses"]!!.jsonArray.map { a ->
                LabeledValue(a.jsonObject["label"]!!.jsonPrimitive.content, a.jsonObject["value"]!!.jsonPrimitive.content)
            },
            birthday = o["birthday"]?.let { if (it is kotlinx.serialization.json.JsonNull) null else parseDateObj(it.jsonObject) },
            otherDates = o["otherDates"]!!.jsonArray.map { d ->
                LabeledDate(d.jsonObject["label"]!!.jsonPrimitive.content, parseDateObj(d.jsonObject["date"]!!.jsonObject)!!)
            },
            organization = o["organization"]!!.jsonPrimitive.content,
            jobTitle = o["jobTitle"]!!.jsonPrimitive.content,
            isMe = o["isMe"]?.jsonPrimitive?.boolean ?: false,
        )
    }

    @Test fun sharedVectorCasesMatch() {
        val contacts = parseContacts(vector["contacts"]!!.jsonArray)
        for (el in vector["cases"]!!.jsonArray) {
            val c = el.jsonObject
            val id = c["id"]!!.jsonPrimitive.content
            val query = c["query"]!!.jsonPrimitive.content
            val expectError = c["expectError"]?.jsonPrimitive?.contentOrNull
            if (expectError != null) {
                val err = runCatching { ContactsRead.match(contacts, query) }.exceptionOrNull()
                assertTrue("$id should fail with RhException", err is RhException)
                assertEquals(id, expectError, err!!.message)
                continue
            }
            val limited = c["limited"]?.jsonPrimitive?.boolean ?: false
            val matches = ContactsRead.match(contacts, query)
            val text = ContactsRead.text(query, matches, limited = limited)
            c["expectCount"]?.jsonPrimitive?.intOrNull?.let { want ->
                assertEquals(id, want, matches.take(ContactsRead.MAX_RESULTS).size)
            }
            c["expectNames"]?.jsonArray?.map { it.jsonPrimitive.content }?.let { wantNames ->
                val gotNames = matches.take(ContactsRead.MAX_RESULTS).map { ContactsRead.flat(it.name, 120) }
                assertEquals(id, wantNames, gotNames)
            }
            c["mustContain"]?.jsonArray?.map { it.jsonPrimitive.content }?.forEach { needle ->
                assertTrue("$id missing '$needle' in:\n$text", needle in text)
            }
            c["mustNotContain"]?.jsonArray?.map { it.jsonPrimitive.content }?.forEach { forbidden ->
                assertFalse("$id should not contain '$forbidden' in:\n$text", forbidden in text)
            }
        }
    }

    @Test fun sharedDateCasesFormatNaturally() {
        for (el in vector["dateCases"]!!.jsonArray) {
            val c = el.jsonObject
            val raw = c["raw"]!!.jsonPrimitive.content
            val want = c["formatted"]!!.jsonPrimitive.content
            val parsed = ContactsRead.parseDate(raw)
            assertNotNull("failed to parse $raw", parsed)
            assertEquals(raw, want, ContactsRead.formatDate(parsed!!))
        }
    }

    @Test fun sharedPermissionStatesMatch() {
        for (el in vector["permissionStates"]!!.jsonArray) {
            val c = el.jsonObject
            val id = c["state"]!!.jsonPrimitive.content
            val granted = c["granted"]!!.jsonPrimitive.boolean
            val askedBefore = c["askedBefore"]!!.jsonPrimitive.boolean
            val canAskAgain = c["canAskAgain"]!!.jsonPrimitive.boolean
            val limited = c["limited"]!!.jsonPrimitive.boolean
            val st = ContactsAccess.state(granted = granted, askedBefore = askedBefore, canAskAgain = canAskAgain, limited = limited)
            assertEquals("$id offered", c["expectOffered"]!!.jsonPrimitive.boolean, st.offered)
            assertEquals("$id allowed", c["expectAllowed"]!!.jsonPrimitive.boolean, st.allowed)
            assertEquals("$id askFirst", c["expectAskFirst"]!!.jsonPrimitive.boolean, st.askFirst)
            assertEquals("$id limited", c["expectLimited"]!!.jsonPrimitive.boolean, st.limited)
            assertEquals("$id shouldOffer", c["expectOffered"]!!.jsonPrimitive.boolean, ContactsRead.shouldOffer(granted, askedBefore))
        }
    }

    @Test fun contactsTextStripsDataFooterIdempotently() {
        val raw = "Found 1 contact for \"mom\":\n- Clara Lind (nickname: Mom)\n  Birthday: 12 April 1962\n${ContactsRead.DATA}"
        val shown = ContactsText.shown(raw)
        assertFalse(ContactsRead.DATA in shown)
        assertTrue("Clara Lind" in shown)
        assertTrue("Birthday: 12 April 1962" in shown)
        assertEquals(shown, ContactsText.shown(shown))
        assertEquals(shown, StepText.shown(ContactsRead.LABEL, raw))
    }

    @Test fun toolRegistryAndContractsIncludeContactsRead() {
        val def = Builtins.all.first { it.name == ContactsRead.NAME }
        assertEquals(ContactsRead.LABEL, def.label)
        assertEquals("read", def.risk)
        assertEquals("auto", def.defaultPerm)
        assertEquals("Phone", def.group)
        assertTrue("description should point to calendar_read for missing birthdays", "calendar_read" in def.description)
        assertTrue("description should steer ahead of web_search", "web_search" in def.description)
        assertTrue(KeepRules.sorted(ContactsRead.NAME))
        assertTrue(ContactsRead.NAME in PartTools.open)
        assertTrue(ToolNames.known(ContactsRead.LABEL))
        assertNotNull(ToolShort.of(ContactsRead.NAME))
        assertEquals(
            "Look up contacts before web_search for address, phone, email; try calendar_read.",
            ToolShort.of(ContactsRead.NAME),
        )
        assertTrue(ContactsRead.NAME in ruleHits(Builtins.all, "Can you check my contacts for mom's birthday?"))
        assertTrue(ContactsRead.NAME in ruleHits(Builtins.all, "What is my sister's phone number?"))
        val cases = Json.parseToJsonElement(javaClass.getResource("/tool-short.json")!!.readText()).jsonObject["contacts"]!!.jsonArray
        for (c in cases) {
            val o = c.jsonObject
            val text = o["text"]!!.jsonPrimitive.content
            val want = o["want"]!!.jsonPrimitive.boolean
            assertEquals(text, want, ContactsRead.NAME in ruleHits(Builtins.all, text))
        }
        // Invariant 1: rendering the tool spec twice produces byte-identical JSON.
        val spec1 = ToolRegistry.render(listOf(def), Tier.Full).toString()
        val spec2 = ToolRegistry.render(listOf(def), Tier.Full).toString()
        assertEquals(spec1, spec2)
        // AllowButton recognises refused contacts permission.
        val refusedStep = ToolStep("1", ContactsRead.LABEL, status = "failed", result = ContactsAccess.MISSING)
        assertEquals(Kept.Contacts, keptFrom(listOf(refusedStep)))
        assertEquals(ContactsAccess.MISSING + "\n\nAnswer.", ContactsAccess.report("Answer.", listOf(refusedStep)))
    }

    @Test fun spokenBirthdayReadsNaturally() {
        val words = object : NumberWords {
            override val locale = Locale.US
            override fun cardinal(n: BigDecimal) = n.toPlainString()
            override fun year(n: Int) = "y$n"
            override fun ordinal(n: Int) = "nth$n"
            override fun currency(sign: String, n: BigDecimal): String? = null
            override fun unit(symbol: String, n: BigDecimal): String? = null
            override val point = "point"
            override val large = emptyList<String>()
        }
        assertEquals(
            "Clara's birthday is 12 April y1962.",
            Speakable.of("Clara's birthday is 12 April 1962.", words),
        )
        assertEquals(
            "Maren's birthday is 3 September.",
            Speakable.of("Maren's birthday is 3 September.", words),
        )
        assertEquals(
            "Clara's birthday is nth12 April y1962.",
            Speakable.of("Clara's birthday is 1962-04-12.", words),
        )
    }
}
