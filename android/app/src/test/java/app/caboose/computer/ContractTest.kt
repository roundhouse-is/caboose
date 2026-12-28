package app.caboose.computer

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import kotlinx.serialization.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** The contract with a computer against the vectors of the desktop project, which the iPhone app reads too. */
class ContractTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun vector(name: String) = json.parseToJsonElement(javaClass.getResource("/computer/$name.json")!!.readText())

    private val types: Map<String, KSerializer<*>> = mapOf(
        "Answered" to serializer<ComputerAnswered>(), "Called" to serializer<ComputerCalled>(), "Fault" to serializer<ComputerFault>(),
        "Hello" to serializer<ComputerHello>(), "ScreenPiece" to serializer<ComputerScreenPiece>(), "Live" to serializer<ComputerLive>(), "Numbered" to serializer<ComputerNumbered>(), "State" to serializer<ComputerState>(), "TerminalPiece" to serializer<ComputerTerminalPiece>(),
    )

    /** A missing field means the same as null. */
    private fun meaning(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.filterValues { it !is JsonNull }.mapValues { meaning(it.value) })
        is JsonArray -> JsonArray(e.map(::meaning))
        else -> e
    }

    private fun withMore(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { withMore(it.value) } + ("notKnownYet" to buildJsonObject { put("a", 1) }))
        is JsonArray -> JsonArray(e.map(::withMore))
        else -> e
    }

    private fun <T> written(type: KSerializer<T>, e: JsonElement) = json.parseToJsonElement(json.encodeToString(type, json.decodeFromString(type, e.toString())))

    @Test fun everyExampleIsReadAndWrittenWithTheSameMeaning() {
        val all = vector("wire").jsonObject
        assertEquals(types.keys, all.keys)
        assertTrue(all.values.sumOf { it.jsonArray.size } >= 174)
        for ((name, list) in all) list.jsonArray.forEachIndexed { i, e -> assertEquals("$name $i", meaning(e), meaning(written(types.getValue(name), e))) }
    }

    @Test fun aFieldThatIsNotKnownYetIsIgnored() {
        for ((name, list) in vector("wire").jsonObject) list.jsonArray.forEachIndexed { i, e ->
            assertEquals("$name $i", meaning(e), meaning(written(types.getValue(name), withMore(e))))
        }
    }

    @Test fun numbersAndNamesAreMadeFitWhenTheyAreRead() {
        val doc = vector("reading").jsonObject
        for (c in doc["texts"]!!.jsonArray.map { it.jsonObject }.also { assertEquals(11, it.size) }) {
            val most = if (c["most"]!!.jsonPrimitive.content == "name") ComputerText.NAME else ComputerText.FILE
            assertEquals("$c", c["clean"]!!.jsonPrimitive.content, ComputerText.clean(c["given"]!!.jsonPrimitive.content, most))
        }
        fun <T> read(type: KSerializer<T>, e: JsonElement) = json.parseToJsonElement(json.encodeToString(type, ContractReading.read(type, e.toString())!!))
        for (c in doc["messages"]!!.jsonArray.map { it.jsonObject }.also { assertEquals(12, it.size) })
            assertEquals("$c", meaning(c["want"]!!), meaning(read(types.getValue(c["type"]!!.jsonPrimitive.content), c["given"]!!)))
        // What the computer says in earnest stays as it is.
        for ((name, list) in vector("wire").jsonObject) if (name != "Called") list.jsonArray.forEachIndexed { i, e ->
            assertEquals("$name $i", meaning(e), meaning(read(types.getValue(name), e)))
        }
        assertEquals("a .jpg", ComputerPick("f-1", "a\u202e\n.jpg").shown)
    }

    @Test fun anIdOfAnotherFormGoesNowhere() {
        assertEquals("answer/q-1", ContractRules.answerPath("q-1")); assertEquals("parcel/p-1", ContractRules.parcelPath("p-1"))
        for (id in listOf("../state", "q-1?from=0", "q|1", "")) {
            assertNull(ContractRules.answerPath(id)); assertNull(ContractRules.parcelPath(id))
            for (i in 0..2) { val ids = List(3) { if (it == i) id else "a-1" }; assertNull(ContractRules.pickText(ids[0], ids[1], ids[2])) }
        }
    }

    /** The computer leaves out what a later contract added, so such a message is an error and not something to guess at. */
    @Test fun aCaseThatIsNotKnownYetIsRefused() {
        for (e in listOf("""{"type":"later"}""", """{"type":"news","content":{"n":1,"at":1,"news":{"type":"later"}}}"""))
            assertThrows(SerializationException::class.java) { json.decodeFromString<ComputerLive>(e) }
        assertThrows(SerializationException::class.java) { json.decodeFromString<ComputerFault>("""{"why":"later"}""") }
        // The whole answer is lost with it, also its id.
        assertThrows(SerializationException::class.java) { json.decodeFromString<ComputerAnswered>("""{"id":"k-1","result":{"type":"fault","content":{"why":"later"}}}""") }
    }

    /** So no call is overlooked that has to be asked about first. */
    @Test fun ofEachCallItIsSaidWhetherItChangesSomething() {
        val doc = vector("changes").jsonObject; fun words(key: String) = doc[key]!!.jsonArray.map { it.jsonPrimitive.content }
        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        val calls = serializer<ComputerCall>().descriptor.getElementDescriptor(1).let { d -> List(d.elementsCount) { d.getElementName(it) } }
        assertEquals(calls.sorted(), (words("changes") + words("changesNothing")).sorted())
    }

    /** Counts up to 2^53 - 1, as in JavaScript, so a size over 4 GB must come back whole. */
    @Test fun aLargeFileKeepsItsSize() {
        val sizes = Regex(""""bytes":\s*(\d{10,})""").findAll(vector("wire").toString()).map { it.groupValues[1].toLong() }.toList()
        assertTrue(sizes.any { it > UInt.MAX_VALUE.toLong() })
        val item = ComputerItem("Film.mov", "Film.mov", bytes = sizes.max(), changed = 1798000000)
        assertEquals(item, json.decodeFromString<ComputerItem>(json.encodeToString(item)))
    }

    /** What the computer promises to keep to. The phone asks for no more, and the examples have no more. */
    @Test fun noListIsLongerThanItsLimit() {
        val doc = vector("limits").jsonObject
        assertEquals(listOf("deleteOwn 500 null", "deleteOwn 501 tooMany", "start 500 null", "start 501 tooMany", "lookInto 500 null", "lookInto 501 tooMany"),
            doc["calls"]!!.jsonArray.map { c -> listOf("call", "files", "why").joinToString(" ") { c.jsonObject[it]!!.jsonPrimitive.content } })
        val limits = doc["lists"]!!.jsonObject.mapValues { it.value.jsonPrimitive.int }
        assertEquals(10, limits.size)
        val works = vector("wire").jsonObject["State"]!!.jsonArray.map { json.decodeFromJsonElement<ComputerState>(it).works.size }
        assertTrue(works.max() in 1..limits.getValue("State.works"))
    }

    @Test fun aTypedCodeIsReadInEverySpelling() {
        val cases = vector("code").jsonArray.map { it.jsonObject }
        assertEquals(10, cases.size)
        for (c in cases) assertEquals("$c", c["code"]!!.jsonPrimitive.contentOrNull, ContractRules.typedCode(c["typed"]!!.jsonPrimitive.content))
        assertNull(ContractRules.typedCode("4F9K 22XQ 8Nß"))
    }

    @Test fun bothSidesUseTheHighestCommonContract() {
        val cases = vector("versions").jsonArray.map { it.jsonObject }
        assertEquals(5, cases.size)
        for (c in cases) {
            fun side(name: String) = json.decodeFromJsonElement<ComputerVersions>(c[name]!!)
            val want = c["contract"]!!.jsonPrimitive.intOrNull?.let { CommonContract.Use(it) }
                ?: CommonContract.Update(json.decodeFromJsonElement(c["update"]!!))
            assertEquals("$c", want, ContractRules.common(phone = side("phone"), computer = side("computer")))
        }
    }

    @Test fun aSignedPickFitsOnlyItsOwnFile() {
        val doc = vector("pick").jsonObject
        val public = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(doc["public"]!!.jsonPrimitive.content)))
        val cases = doc["cases"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf(true, false, false, false, false), cases.map { it["fits"]!!.jsonPrimitive.boolean })
        for (c in cases) {
            fun text(name: String) = c[name]!!.jsonPrimitive.content
            val signed = ContractRules.pickText(text("computer"), text("list"), text("file"))!!
            assertEquals(text("text"), signed)
            val fits = Signature.getInstance("SHA256withECDSA").run { initVerify(public); update(signed.toByteArray()); verify(Base64.getDecoder().decode(text("proof"))) }
            assertEquals(signed, c["fits"]!!.jsonPrimitive.boolean, fits)
        }
        // A key made here has the same form as the invented one: the same first bytes, then 64 of its own.
        val own = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public.encoded
        assertEquals(91, own.size)
        assertEquals(public.encoded.take(27), own.take(27))
    }
}
