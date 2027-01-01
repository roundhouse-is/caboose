package app.caboose.agent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Driven by shared invented vectors in `temp-chat-redaction.json`. */
class RedactionTest {
    private val vectors = Json.parseToJsonElement(
        javaClass.getResource("/temp-chat-redaction.json")!!.readText(),
    ).jsonObject

    private fun kotlinx.serialization.json.JsonObject.s(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    @Test fun detectsEveryPiiClassFromSharedVectors() {
        for (c in vectors["detection"]!!.jsonArray.map { it.jsonObject }) {
            val name = c.s("name")
            val text = c.s("text")
            val proposal = RedactionEngine.proposeLocal(text)
            val want = c["want"]!!.jsonArray.map { it.jsonObject }
            assertEquals(name, want.size, proposal.items.size)
            want.forEachIndexed { idx, w ->
                val item = proposal.items[idx]
                assertEquals("$name[$idx].kind", w.s("kind"), item.kind.id)
                assertEquals("$name[$idx].original", w.s("original"), item.original)
                assertEquals("$name[$idx].placeholder", w.s("placeholder"), item.placeholder)
            }
            val result = proposal.apply()
            assertEquals("$name.outgoing", c.s("outgoing"), result.outgoingText)
        }
    }

    @Test fun resolvesOverlapsDeterministically() {
        for (c in vectors["overlap"]!!.jsonArray.map { it.jsonObject }) {
            val name = c.s("name")
            val text = c.s("text")
            val want = c["want"]!!.jsonArray.map { it.jsonObject }
            val spansJson = c["spans"]?.jsonArray
            if (spansJson != null) {
                val spans = spansJson.map { el ->
                    val o = el.jsonObject
                    DetectedSpan(
                        kind = RedactionKind.of(o.s("kind"))!!,
                        start = o["start"]!!.jsonPrimitive.int,
                        end = o["end"]!!.jsonPrimitive.int,
                        value = o.s("value"),
                    )
                }
                val resolved = RedactionEngine.resolveOverlaps(spans, text.length)
                assertEquals(name, want.size, resolved.size)
                want.forEachIndexed { idx, w ->
                    assertEquals("$name[$idx].kind", w.s("kind"), resolved[idx].kind.id)
                    assertEquals("$name[$idx].start", w["start"]!!.jsonPrimitive.int, resolved[idx].start)
                    assertEquals("$name[$idx].end", w["end"]!!.jsonPrimitive.int, resolved[idx].end)
                }
            } else {
                val proposal = RedactionEngine.proposeLocal(text)
                assertEquals(name, want.size, proposal.items.size)
                want.forEachIndexed { idx, w ->
                    assertEquals("$name[$idx].kind", w.s("kind"), proposal.items[idx].kind.id)
                    assertEquals("$name[$idx].original", w.s("original"), proposal.items[idx].original)
                }
            }
        }
    }

    @Test fun appliesEditKeepRemoveAndOffSwitch() {
        for (c in vectors["actions"]!!.jsonArray.map { it.jsonObject }) {
            val name = c.s("name")
            val text = c.s("text")
            val enabled = c["enabled"]?.jsonPrimitive?.boolean ?: true
            var proposal = RedactionEngine.proposeLocal(text, enabled = enabled)
            c["overrides"]?.jsonArray?.map { it.jsonObject }?.forEach { o ->
                val kind = o.s("kind")
                val target = proposal.items.first { it.kind.id == kind }
                proposal = when (o.s("action")) {
                    "edit" -> proposal.editPlaceholder(target.id, o.s("placeholder"))
                    "keep" -> proposal.setAction(target.id, RedactionAction.Keep)
                    "remove" -> proposal.setAction(target.id, RedactionAction.Remove)
                    else -> proposal
                }
            }
            val result = proposal.apply()
            assertEquals("$name.outgoing", c.s("outgoing"), result.outgoingText)
            assertEquals("$name.applied", c["applied"]!!.jsonPrimitive.int, result.appliedCount)
            c["kept"]?.jsonPrimitive?.int?.let { assertEquals("$name.kept", it, result.keptCount) }
            c["removed"]?.jsonPrimitive?.int?.let { assertEquals("$name.removed", it, result.removedCount) }
        }
    }

    @Test fun restoresPlaceholdersLocallyWithoutDoubleExpansionOrLeakOnFollowUp() {
        for (c in vectors["restore"]!!.jsonArray.map { it.jsonObject }) {
            val name = c.s("name")
            if (c.containsKey("map")) {
                var map = RedactionMap()
                c["map"]!!.jsonObject.forEach { (placeholder, el) ->
                    val o = el.jsonObject
                    map = map.put(RedactionKind.of(o.s("kind"))!!, o.s("original"), placeholder)
                }
                assertEquals(name, c.s("want"), RedactionEngine.restore(c.s("reply"), map))
            } else {
                val first = RedactionEngine.proposeLocal(c.s("first")).apply()
                assertFalse("Nora Lind" in first.outgoingText)
                val second = RedactionEngine.proposeLocal(c.s("second"), existing = first.map).apply()
                assertEquals(name, c.s("want_second_outgoing"), second.outgoingText)
                assertFalse("Nora Lind" in second.outgoingText)
                assertFalse("+49 30 555 0194" in second.outgoingText)
            }
        }
    }

    @Test fun attachmentToggleDefaultsOffAndRespectsPerAttachmentState() {
        val switches = TempChatSwitches(redact = true)
        for (c in vectors["attachments"]!!.jsonArray.map { it.jsonObject }) {
            val name = c.s("name")
            val id = c.s("attachment_id")
            val on = c["toggle_on"]!!.jsonPrimitive.boolean
            val current = if (on) switches.withAttachmentRedact(id, true) else switches
            val prop = RedactionEngine.proposeAttachment(id, c.s("extracted_text"), current)
            assertEquals("$name.enabled", c["want_enabled"]!!.jsonPrimitive.boolean, prop.enabled)
            val result = prop.apply()
            assertEquals("$name.outgoing", c.s("want_outgoing"), result.outgoingText)
            assertEquals("$name.applied", c["want_applied"]!!.jsonPrimitive.int, result.appliedCount)
        }
    }

    @Test fun redactsSearchQueriesOnlyWhenEnabled() {
        for (c in vectors["search_queries"]!!.jsonArray.map { it.jsonObject }) {
            val name = c.s("name")
            val result = RedactionEngine.redactSearchQuery(c.s("query"), enabled = c["enabled"]!!.jsonPrimitive.boolean)
            assertEquals(name, c.s("want"), result.outgoingText)
        }
    }

    @Test fun hybridDetectorFallsBackCleanlyWithoutOnDeviceModelOrOnFailure() = runBlocking {
        var modelCalled = false
        val failingModel = object : RedactionDetector {
            override suspend fun detect(text: String): List<DetectedSpan> {
                modelCalled = true
                throw IllegalStateException("boom")
            }
        }
        val noModel = HybridRedactionDetector(model = failingModel, onDeviceAvailable = { false })
        val outNoModel = noModel.detect("Reply to nora.lind@example.test")
        assertFalse(modelCalled)
        assertFalse(outNoModel.usedFallback)
        assertEquals(1, outNoModel.spans.size)

        val brokenModel = HybridRedactionDetector(model = failingModel, onDeviceAvailable = { true })
        val outBroken = brokenModel.detect("Reply to nora.lind@example.test")
        assertTrue(modelCalled)
        assertTrue(outBroken.usedFallback)
        assertEquals(1, outBroken.spans.size)
    }

    @Test fun sessionNeverLeaksPiiInToStringAndClearsMemory() = runBlocking {
        val session = RedactionSession()
        val prop = session.propose("For Nora Lind (nora.lind@example.test).", enabled = true)
        val result = session.apply(prop)
        assertFalse("Nora Lind" in prop.toString())
        assertFalse("nora.lind@example.test" in result.toString())
        assertFalse("Nora Lind" in session.toString())
        assertFalse("nora.lind@example.test" in session.snapshot().toString())
        assertEquals(2, session.size)
        assertEquals("Hi Nora Lind", session.restore("Hi [NAME_1]"))

        session.clear()
        assertTrue(session.isEmpty)
        assertEquals("Hi [NAME_1]", session.restore("Hi [NAME_1]"))
    }

    @Test fun bracketedCustomPlaceholderRestoresButPlainWordEditDoesNot() {
        assertTrue(RedactionEngine.isPlaceholderToken("[NAME_1]"))
        assertTrue(RedactionEngine.isPlaceholderToken("[CLIENT]"))
        assertFalse(RedactionEngine.isPlaceholderToken("the client"))
        assertFalse(RedactionEngine.isPlaceholderToken("[]"))
        assertFalse(RedactionEngine.isPlaceholderToken("prefix [CLIENT]"))

        val base = RedactionEngine.proposeLocal("Note for Nora Lind.")
        val item = base.items.single()

        val bracketed = base.editPlaceholder(item.id, "[CLIENT]").apply()
        assertEquals("Note for [CLIENT].", bracketed.outgoingText)
        assertEquals("Nora Lind", bracketed.map.originalFor("[CLIENT]"))
        assertEquals("Reply to Nora Lind.", RedactionEngine.restore("Reply to [CLIENT].", bracketed.map))

        val plainWord = base.editPlaceholder(item.id, "the client").apply()
        assertEquals("Note for the client.", plainWord.outgoingText)
        assertTrue(plainWord.map.isEmpty)
        assertEquals("Asked the client today.", RedactionEngine.restore("Asked the client today.", plainWord.map))
    }
}
