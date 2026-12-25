package app.caboose.agent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.Locale

/**
 * `cards.json` is what both apps make of the same cards: what a model sent in `from`, and in `to` what comes out. The iPhone runs the same file.
 * A case is added with its `from`, and the failure of this test prints its `to`.
 */
class CardCasesTest {
    private val here = Locale.getDefault()
    @Before fun english() = Locale.setDefault(Locale.US)
    @After fun back() = Locale.setDefault(here)

    private val cases = Json.parseToJsonElement(javaClass.getResource("/cards.json")!!.readText()).jsonObject
    private fun JsonObject.text(k: String) = getValue(k).jsonPrimitive.content
    private fun JsonElement.texts() = jsonArray.map { it.jsonPrimitive.content }
    private fun JsonElement.numbers() = jsonArray.map { it.jsonPrimitive.double }
    private fun texts(l: List<String>) = JsonArray(l.map(::JsonPrimitive))
    private fun numbers(l: List<Double?>) = JsonArray(l.map { if (it == null) JsonNull else JsonPrimitive(it) })
    /** 1, 1.0 and 1e0 are one number. */
    private fun alike(e: JsonElement?): JsonElement? = when (e) {
        is JsonObject -> JsonObject(e.mapValues { alike(it.value)!! })
        is JsonArray -> JsonArray(e.map { alike(it)!! })
        is JsonPrimitive -> if (e.isString) e else e.doubleOrNull?.let { JsonPrimitive(it) } ?: e
        null -> null
    }
    private fun check(name: String, to: (JsonObject) -> JsonElement) {
        val all = cases.getValue(name).jsonArray.map { it.jsonObject }
        assertTrue(all.isNotEmpty())
        all.forEach { c -> assertEquals((c - "to").toString(), alike(c["to"]), alike(to(c))) }
    }

    private fun read(c: UiShow.Card): JsonObject = buildJsonObject {
        put("text", UiShow.fallback(c)); put("summary", UiShow.summary(c)); put("picked", listOfNotNull(UiShow.pickText(c, listOf(0)), UiShow.pickText(c, (0..11).toList())).let(::texts))
        if (c is UiShow.Chart) {
            put("markdown", ChartData.markdown(c))
            put("values", JsonArray(c.series.indices.map { s -> texts(c.x.indices.map { ChartData.value(c, it, s, Locale.US) }) }))
            put("against", texts(c.x.indices.map { ChartData.against(c, it, 0, Locale.US) }))
            put("orders", JsonArray(listOf("value" to true, "value" to false, "name" to false).map { (by, down) -> JsonArray(ChartData.order(c, by, down).map(::JsonPrimitive)) }))
        }
        if (c is UiShow.Table) put("chart", ChartData.ofCard(c)?.let(UiShow::toJson) ?: JsonNull)
        (c as? UiShow.Note)?.link?.let { put("link", it.shown); put("warn", it.warn) }
    }
    @Test fun whatAModelSendsBecomesTheSameCard() = check("calls") { c ->
        val steps = c["steps"]?.jsonObject.orEmpty().map { (k, v) -> ToolStep("1", k, status = v.jsonPrimitive.content) }
        val turn = UiShow.Turn(); turn.found = FoundLinks.Known(c["found"]?.texts().orEmpty().map { FoundLinks.Found(it, FoundLinks.From.PAGE) })
        val out = turn.handle(c.text("from"), steps)
        buildJsonObject {
            put("result", out.result)
            val card = out.stored?.let { (UiShow.load(it) as UiShow.Loaded.Shown).card }
            if (card != null) { put("card", UiShow.toJson(card)); read(card).forEach { (k, v) -> put(k, v) } }
            else turn.handle(c.text("from"), steps).let { put("again", it.result); put("text", it.fallback) }
        }
    }
    @Test fun whatIsKeptIsShownAgain() = check("stored") { c -> when (val l = UiShow.load(c.text("from"))) { is UiShow.Loaded.AsText -> buildJsonObject { put("text", l.text) }; is UiShow.Loaded.Shown -> UiShow.toJson(l.card) } }
    @Test fun aTableIsAChart() = check("tables") { c -> ChartData.ofTable(c.getValue("cols").texts(), c.getValue("rows").jsonArray.map { it.texts() })?.let(UiShow::toJson) ?: JsonNull }
    @Test fun aCardInWordsIsFound() = check("texts") { c ->
        val hits = CardText.find(c.text("from"))
        buildJsonObject { put("cards", JsonArray(hits.map { it.json })); put("without", CardText.without(c.text("from"), hits)); put("soFar", CardText.soFar(c.text("from")))
            listOf("said" to false, "saidAtEnd" to true).forEach { (k, done) -> CardText.sayable(c.text("from"), done).let { (t, free) -> put(k, buildJsonArray { add(t); add(free) }) } } }
    }
    @Test fun aColumnTellsWhatItsPointsMean() = check("columns") { c -> ChartNumbers.column(c.getValue("from").texts()).let { r -> buildJsonObject { put("values", numbers(r.values)); put("unit", r.unit); put("mixed", r.mixed) } } }
    @Test fun anAxisHasRoundSteps() = check("scales") { c -> ChartScale.of(c.getValue("from").numbers(), c.getValue("base").jsonPrimitive.boolean).let { numbers(listOf(it.lo, it.hi) + it.steps) } }
    @Test fun timeGoesFromLeftToRight() = check("ordered") { c -> JsonPrimitive(ChartData.ordered(c.getValue("from").texts())) }
    @Test fun valuesAreWrittenAlike() = check("decimals") { c -> JsonPrimitive(ChartNumbers.decimals(c.getValue("from").numbers())) }
    @Test fun anAnswerGetsTheCardItSpeaksOf() = check("answers") { c ->
        val turn = UiShow.Turn(); c.getValue("calls").texts().forEach { turn.handle(it, emptyList()) }
        val e = runBlocking { CardNet(true, c.text("question"), turn).end(c.text("from"), emptyList()) }
        buildJsonObject { put("cards", JsonArray(e.cards.map { Json.parseToJsonElement(it.stored!!) })); put("text", e.text); put("calls", JsonArray(e.calls.map(Json::parseToJsonElement))); put("note", e.note) }
    }
}
