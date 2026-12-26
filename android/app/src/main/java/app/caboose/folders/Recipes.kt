package app.caboose.folders

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** One block of a recipe with its settings. Which settings a block takes is [Recipes.BLOCKS]; none holds a colour, a size, text or markup. */
@Serializable
data class Block(
    val block: String,
    /** A fixed section, whose heading the app words. */
    val of: String? = null,
    /** A field whose value makes a heading each, such as the category of a bill. */
    val by: String? = null,
    val group: String? = null,
    /** The row kind, see [RowKinds]. */
    val rows: String? = null,
    val sort: String? = null,
    /** How many before Show all. */
    val show: Int? = null,
    /** Fields of [rows] moved towards less, see [RowKinds.lower]. */
    val fields: Map<String, Seen>? = null,
    val date: String? = null,
    val period: String? = null,
    val rule: String? = null,
    val keys: List<String>? = null,
    val actions: List<String>? = null,
)

/** Which blocks a folder has, in order. Data, checked by [Recipes.check], kept with the folder and drawn by the app the same way on every visit. */
@Serializable
data class Recipe(val v: Int = Recipes.VERSION, val blocks: List<Block>)

/**
 * The block catalogue and the schema of a recipe, see docs/design/generated-folders.md. The model may propose a recipe; it never draws one.
 * Everything a recipe may say is a name from a fixed list here, so the look, the words, the largest text and the gates stay the app's. A recipe
 * that fails draws the general folder. The cases are in recipes.json, which both apps are held to. Pure.
 */
object Recipes {
    const val VERSION = 1

    /** Each block with the settings a recipe may give it. The catalogue only grows. */
    val BLOCKS: Map<String, List<String>> = linkedMapOf(
        "summary" to listOf("keys"), "turn" to emptyList(), "due" to listOf("date", "show"), "section" to listOf("of", "by", "group", "rows", "sort", "show", "fields"),
        "row" to listOf("rows", "fields"), "group" to listOf("rule"), "totals" to listOf("period"), "steps" to emptyList(), "details" to listOf("fields"),
        "timeline" to listOf("show"), "papers" to emptyList(), "mails" to emptyList(), "status" to emptyList(), "actions" to listOf("actions"),
    )

    /** Buttons a recipe may ask for. Each maps to its own gate in code, which no recipe can restyle or skip. */
    val ACTIONS = listOf("pay", "paid", "track", "order", "reply", "cancel", "add", "ask")
    /** The rules that may join items into one, each explainable and tested. */
    val GROUPS = listOf("case", "order", "visit", "same_number", "same_thread", "sum_adds_up", "same_day_and_name")
    val SORTS = listOf("pay_by", "next_charge", "order_by", "day", "when", "newest", "name")
    val DATES = listOf("pay_by", "next_charge", "order_by", "return_by", "day", "when")
    val PERIODS = listOf("month", "year")
    val BY = listOf("category", "day", "state")
    val SECTIONS = listOf("bills", "medical", "subscriptions", "one_off", "fines", "taxes", "medicines", "appointments", "results", "diagnoses", "people", "orders", "watches", "notes", "coming_up")

    private val REPEATS = setOf("section", "row", "group")
    private const val MOST_BLOCKS = 20
    private const val MOST_SHOWN = 20
    private const val MOST_DUE = 3

    /** What [check] made of a text: the recipe, or null and the code of the first fault. */
    data class Checked(val recipe: Recipe?, val fault: String = "")

    private val json = Json { encodeDefaults = true; explicitNulls = false }

    /** The recipe in [text] when it passes the schema, else the first fault: the codes are those of recipes.json. */
    fun check(text: String): Checked {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return Checked(null, "not_json")
        if (root.keys.any { it != "v" && it != "blocks" }) return Checked(null, "setting")
        if ((root["v"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull != VERSION) return Checked(null, "version")
        val blocks = root["blocks"] as? JsonArray ?: return Checked(null, "empty")
        if (blocks.isEmpty()) return Checked(null, "empty")
        if (blocks.size > MOST_BLOCKS) return Checked(null, "number")
        val seen = mutableSetOf<String>()
        for (b in blocks) {
            val fault = block(b as? JsonObject ?: return Checked(null, "block"))
            if (fault.isNotEmpty()) return Checked(null, fault)
            val name = b.text("block")!!
            if (name !in REPEATS && !seen.add(name)) return Checked(null, "twice")
        }
        val recipe = runCatching { json.decodeFromString(Recipe.serializer(), text) }.getOrNull() ?: return Checked(null, "setting")
        return Checked(recipe)
    }

    private fun JsonObject.text(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun block(o: JsonObject): String {
        val name = o.text("block") ?: return "block"
        val settings = BLOCKS[name] ?: return "block"
        if (o.keys.any { it != "block" && it !in settings }) return "setting"
        fun word(k: String, list: Collection<String>, fault: String): String? = o[k]?.let { v -> if ((v as? JsonPrimitive)?.isString == true && v.content in list) null else fault }
        val rows = o["rows"]?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { k -> k in RowKinds.all } ?: return "kind" }
        o["fields"]?.let { f ->
            if (rows == null) return "kind"
            val m = f as? JsonObject ?: return "field"
            for ((field, to) in m) {
                if (RowKinds.seen(rows, field) == null) return "field"
                val level = (to as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { s -> Seen.entries.firstOrNull { it.name == s } } ?: return "field"
                if (!RowKinds.lower(rows, field, level)) return "raised"
            }
        }
        word("group", GROUPS, "group")?.let { return it }
        word("rule", GROUPS, "group")?.let { return it }
        word("sort", SORTS, "sort")?.let { return it }
        word("of", SECTIONS, "section")?.let { return it }
        word("by", BY, "section")?.let { return it }
        word("date", DATES, "date")?.let { return it }
        word("period", PERIODS, "period")?.let { return it }
        o["show"]?.let { v ->
            val n = (v as? JsonPrimitive)?.takeIf { !it.isString && it.booleanOrNull == null }?.content?.toIntOrNull() ?: return "number"
            if (n < 1 || n > (if (name == "due") MOST_DUE else MOST_SHOWN)) return "number"
        }
        o["actions"]?.let { a -> if (a !is JsonArray || a.any { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content !in ACTIONS }) return "action" }
        o["keys"]?.let { a -> if (a !is JsonArray || a.any { k -> (k as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { RowKinds.seen("note", it) } != Seen.row }) return "field" }
        return ""
    }

    /** The text a recipe is kept as. */
    fun text(r: Recipe): String = json.encodeToString(Recipe.serializer(), r)

    /** The recipe that is kept with a folder, or null when it has none or it no longer passes: then the general folder is drawn. */
    fun of(kept: String): Recipe? = kept.takeIf { it.isNotBlank() }?.let { check(it).recipe }

    /** The recipe of a built-in kind, or null for the general folder. */
    fun builtin(kind: String): Recipe? = when (kind) {
        Folder.BILLS -> BILLS
        Folder.PEOPLE -> PEOPLE
        else -> null
    }

    /** Your bills: to pay next, the month's total, the cases by category, subscriptions, then the proof. */
    private val BILLS = Recipe(blocks = listOf(
        Block("due", date = "pay_by", show = 3),
        Block("totals", period = "month"),
        Block("section", by = "category", group = "case", rows = "bill", sort = "pay_by", show = 5),
        Block("section", of = "subscriptions", rows = "subscription", sort = "next_charge", show = 5),
        Block("papers"),
        Block("mails"),
    ))

    /** Your people: what comes up, then everybody from A to Z. */
    private val PEOPLE = Recipe(blocks = listOf(
        Block("section", of = "coming_up", rows = "person", sort = "when"),
        Block("section", of = "people", rows = "person", sort = "name"),
    ))
}
