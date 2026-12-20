package app.caboose.folders

/** How far a field of a row is shown, from most to least. A recipe may only move a field down this list. */
@Suppress("EnumEntryName")
enum class Seen {
    /** In the list. */
    row,
    /** In the row only when something is wrong with it. */
    warning,
    /** On the item's own page. */
    open,
    /** Only after the folder's lock. */
    locked,
    /** Not shown at all. */
    never,
}

/**
 * The fixed row kinds of folders and the visibility of each field, set in code and never by a model. A recipe picks a row kind and may lower a
 * field; it cannot invent a kind or a field. The general folder draws its numbers as the kind `note`. See docs/design/generated-folders.md. The
 * table is in recipes.json, which both apps are held to.
 */
object RowKinds {
    private val R = Seen.row; private val W = Seen.warning; private val O = Seen.open; private val L = Seen.locked; private val N = Seen.never

    val all: Map<String, Map<String, Seen>> = linkedMapOf(
        "bill" to linkedMapOf("name" to R, "what_for" to R, "amount" to R, "pay_by" to R, "state" to R, "account" to W, "reference" to O, "invoice_number" to O, "code" to O,
            "paid_to" to O, "patient" to O, "address" to O, "invoice_lines" to L, "fee_codes" to L),
        "subscription" to linkedMapOf("name" to R, "what_for" to R, "per_month" to R, "per_year" to R, "next_charge" to R, "how_to_end" to R, "term" to O, "notice" to O,
            "account" to W, "contract_number" to O, "price_change" to W),
        "order" to linkedMapOf("name" to R, "item" to R, "state" to R, "day" to R, "order_number" to O, "carrier" to O, "tracking" to O, "address" to O, "missing" to W),
        "medicine" to linkedMapOf("name" to R, "strength" to R, "order_by" to R, "dose" to O, "pack" to O, "diagnosis" to L),
        "appointment" to linkedMapOf("name" to R, "when" to R, "place" to R, "address" to O, "phone" to O, "reason" to L),
        "booking" to linkedMapOf("name" to R, "when" to R, "from_to" to R, "number" to O, "seat" to O, "gate" to O, "traveller" to O, "tight" to W),
        "result" to linkedMapOf("name" to R, "day" to R, "value" to L, "range" to L),
        "step" to linkedMapOf("words" to R, "by" to R, "who" to R, "quote" to O),
        "person" to linkedMapOf("name" to R, "role" to R, "phone" to O, "email" to O, "address" to O),
        "note" to linkedMapOf("words" to R, "day" to R, "case" to R, "order" to R, "booking" to R, "tracking" to R, "serial" to O, "phone" to O, "account" to W,
            "address" to O, "other" to O, "card" to N, "pin" to N, "password" to N),
    )

    fun seen(kind: String, field: String): Seen? = all[kind]?.get(field)

    /** True when a recipe may show [field] of [kind] as [to]: only towards less, and never a field that is not shown at all. */
    fun lower(kind: String, field: String, to: Seen): Boolean {
        val now = seen(kind, field) ?: return false
        return now != Seen.never && to >= now
    }

    /** The field of the general folder that a number fills, by its label. */
    fun field(e: FolderEntry): String = e.label.takeIf { seen(NOTE, it) != null } ?: "other"

    /** Up to two sure numbers whose field is shown in the list, the case first. They stand on top of the general folder. */
    fun key(numbers: List<FolderEntry>): List<FolderEntry> =
        numbers.filter { it.sure && it.kind == "number" && seen(NOTE, field(it)) == Seen.row }.sortedBy { FIRST.indexOf(it.label).takeIf { i -> i >= 0 } ?: FIRST.size }.take(2)

    /**
     * What the general folder says on top about a field that is shown only when it is wrong: a new account that is not the one before, and
     * that the person has not looked at. A first account is no change.
     */
    fun warnings(numbers: List<FolderEntry>): List<String> = warned(numbers).mapNotNull(::warning)

    /** The numbers that [warnings] speaks of, the first of each kind, so that the warning on top carries their This is right and their rows do not say it again. */
    fun warned(numbers: List<FolderEntry>): List<FolderEntry> = numbers.filter { it.kind == "number" && seen(NOTE, field(it)) == Seen.warning && !it.sure && it.doubt == FolderEntry.NEW }
        .filter { e -> WARNINGS[e.label] != null && numbers.any { o -> o.sure && o.label == e.label && o.at < e.at && plain(o.value) != plain(e.value) } }
        .distinctBy { it.label }

    fun warning(e: FolderEntry): String? = WARNINGS[e.label]
    /** What to do about a new account, under its warning. */
    const val CHECK = "Call them on a number you already know before you pay."

    private fun plain(s: String) = s.filter(Char::isLetterOrDigit).uppercase()
    private const val NOTE = "note"
    private val FIRST = listOf("case", "order", "booking")
    private val WARNINGS = mapOf("account" to "New account. Check before paying.")
}
