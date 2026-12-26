package app.caboose.shop

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One product a shop page gave for a gift idea. Its [name] is a stranger's text and is only ever shown, see [GiftPage.clean]. [cents] is -1 when the page gave no price. */
@Serializable
data class GiftProduct(
    val name: String = "",
    val host: String = "",
    val url: String = "",
    val cents: Long = -1,
    val delivery: Long = -1,
    val currency: String = "EUR",
    val source: String = ShopPrice.PAGE,
    val at: Long = 0,
    val doubt: Boolean = false,
) {
    val total: Long get() = ShopCheck.total(cents, delivery)
}

/**
 * What the looks in shops left with a gift idea, kept as JSON in [ShopGift.look], the same on both phones. [tried] is the last look and
 * [at] the last one that found something: a look that failed says so in [fault] and leaves [found] and its day alone.
 */
@Serializable
data class GiftLook(
    val words: String = "",
    val at: Long = 0,
    val found: List<GiftProduct> = emptyList(),
    /** Shop pages read by the last look. */
    val read: Int = 0,
    /** 0: nobody opened the idea's page yet, so nothing was looked up. */
    val tried: Long = 0,
    val fault: String = "",
    /** The page behind the idea's own link. */
    val kept: GiftProduct? = null,
    /** Why the page behind the link gave no price, a fault of [ShopWatchDraft.fetchPage], or empty. */
    val keptFault: String = "",
    val bought: GiftProduct? = null,
    val boughtAt: Long = 0,
    /** The watch of the idea was started from its page. False: the person started it themselves, or nothing says who. */
    val own: Boolean = false,
    /** The person typed the idea's link. False: the assistant gave it. Null: an idea from before this was kept, until [GiftDesk.settle] has told. */
    val byHand: Boolean? = null,
) {
    fun encode(): String = json.encodeToString(this)

    companion object {
        /** The words name only a wide kind of gift, so nothing was looked up. */
        const val BROAD = "broad"
        const val NOTHING = "nothing"
        /** No web search answered. */
        const val SILENT = "silent"
        /** Written when a look starts and replaced when it ends: what a look leaves that the phone cut short. */
        const val STOPPED = "stopped"
        private const val MOST = 20
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        fun of(text: String): GiftLook {
            if (text.isBlank()) return GiftLook()
            val l = runCatching { json.decodeFromString<GiftLook>(text) }.getOrNull() ?: return GiftLook()
            // A restored backup is a file: what it holds is checked as what a shop sent.
            fun safe(p: GiftProduct?) = p?.takeIf { it.url.isEmpty() || GiftPage.web(it.url) }?.let { it.copy(name = GiftPage.clean(it.name), host = GiftPage.clean(it.host)) }
            return l.copy(words = GiftPage.clean(l.words), found = l.found.filter { it.url.isNotEmpty() }.mapNotNull(::safe).take(MOST), kept = safe(l.kept)?.takeIf { it.url.isNotEmpty() }, bought = safe(l.bought))
        }
    }
}

/** The rules of a gift idea's row and page. Pure, and tested on both phones against `gift-idea.json`. */
object GiftPage {
    /** Asked once, on the first look. Also in GiftPageRules.swift. */
    const val BROAD_QUESTION = "Do the words name only a wide kind of gift, so that shops would show many quite different things for them and a person would first pick a more exact idea? " +
        "Something for the garden is wide. A glass teapot with a warmer is not. Answer yes or no."
    const val BROAD = 0.6

    fun web(url: String): Boolean = url.length <= 2_000 && (url.startsWith("https://") || url.startsWith("http://"))

    /** A stranger's words on one line: no control or direction signs, and not longer than a row can hold. */
    fun clean(text: String, max: Int = 120): String {
        val out = StringBuilder()
        for (c in text.take(max * 4)) when (Character.getType(c)) {
            Character.FORMAT.toInt() -> Unit
            Character.CONTROL.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt() -> out.append(' ')
            else -> out.append(c)
        }
        val flat = out.toString().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (flat.length <= max) return flat
        val cut = if (flat[max - 1].isHighSurrogate()) max - 1 else max
        return flat.substring(0, cut).trimEnd()
    }

    /** The title of a list that nobody gave a name. */
    const val LIST = "Gift list"

    /**
     * The names an idea may hold: the person's, and the name of a list made by hand. A birthday whose title does not say which word is the
     * name gives all its words, and "Mias Geburtstag" also gives "Mia".
     */
    fun names(g: ShopGift): List<String> {
        val known = GiftStop.person(g.title)
        val words = if (g.occasion == ShopGift.BIRTHDAY && known.isEmpty()) Regex("[^\\p{L}\\p{M}\\p{N}-]+").split(g.title).map { it.trim('-') }.filter { it.length > 1 && it.any(Char::isLetter) } else emptyList()
        val genitives = words.dropLast(1).filter { it.length > 2 && it.endsWith("s", true) }.map { it.dropLast(1) }
        return (listOf(g.person, known, if (g.occasion == ShopGift.OTHER) g.title else "") + words + genitives).map { it.trim() }.filter { it.isNotEmpty() && it != LIST }.distinct()
    }

    /**
     * The words that go to the web search: those of the idea, without a name in [names], whole or one part of it. A part in small letters
     * counts only in a name that has no capital at all. Empty when nothing else is left.
     */
    fun words(idea: String, names: List<String>): String {
        var out = clean(idea, 200)
        val all = names.flatMap { n -> listOf(n) + n.split(Regex("[\\s,&+/'’]+")).filter { it.length > 1 && it.any(Char::isLetter) && (!it.first().isLowerCase() || n.none(Char::isUpperCase)) } }.distinct().sortedByDescending { it.length }
        for (n in all) {
            // Where a script writes no spaces, or puts small words right on a name, a name has no edge to look for.
            val edges = n.none { Character.UnicodeScript.of(it.code) in UNSPACED }
            val name = Regex.escape(n) + (if (edges) "(?:['’]?s|['’])?" else "")
            out = Regex(if (edges) "(?<![\\p{L}\\p{N}])$name(?![\\p{L}\\p{N}])" else name, RegexOption.IGNORE_CASE).replace(out, " ")
        }
        val left = clean(out, 200).trim { !it.isLetterOrDigit() && it != ')' && it != '(' && it != '"' && !it.isSurrogate() && Character.getType(it) !in MARKS }
        return if (left.any(Char::isLetterOrDigit)) left else ""
    }
    /** Vowel signs and accents, which belong to the letter before them. */
    private val MARKS = setOf(Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt())
    private val UNSPACED = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI,
        Character.UnicodeScript.HANGUL, Character.UnicodeScript.ARABIC, Character.UnicodeScript.HEBREW)

    /** "today", or "Sat 19 Dec". */
    fun day(at: Long, today: String): String = ShopText.dateMs(at).let { if (it == today) "today" else ShopText.day(it) }
    fun time(at: Long, today: String): String = day(at, today) + ", " + ShopText.clock(at)

    /** The price the idea came with, when it starts with a number: "30 to 70 EUR". Else empty. */
    fun estimate(g: ShopGift): String = clean(g.price, 60).takeIf { it.firstOrNull()?.isDigit() == true }.orEmpty()

    fun price(p: GiftProduct): String = ShopText.money(p.cents, p.currency)
    fun shop(p: GiftProduct): String = ShopText.shopName(p.host)
    fun delivery(p: GiftProduct): String = when {
        p.delivery == 0L -> "Free delivery"
        p.delivery > 0L -> "Delivery ${ShopText.money(p.delivery, p.currency)}"
        else -> "Delivery not stated"
    }
    /** The line under the big price of the first product: "Teehaus Nord, free delivery". */
    fun shopLine(p: GiftProduct): String = "${shop(p)}, ${delivery(p).replaceFirstChar { it.lowercase() }}"
    fun priceAt(p: GiftProduct): String = "${price(p)} at ${shop(p)}"

    enum class Lamp { NONE, AMBER, GREEN }
    data class Row(val line: String, val lamp: Lamp = Lamp.NONE)

    /** What the running watch of an idea watches. */
    data class Watched(val kind: String, val count: Int)

    /** The second line of an idea's row. [watched]: its running watch, or null. */
    fun row(g: ShopGift, watched: Watched?, today: String): Row {
        if (g.state == ShopGift.BOUGHT) return Row("Bought", Lamp.GREEN)
        if (g.state == ShopGift.GIVEN) return Row("Given", Lamp.GREEN)
        if (watched != null) return Row(if (watched.count > 0) "Watching ${WatchRules.many(watched.kind, watched.count)}" else "Watching, no shop yet", Lamp.AMBER)
        val look = GiftLook.of(g.look)
        val low = sure(look, kept(g, look)).minByOrNull { it.total }
        if (low != null) return Row("From ${priceAt(low)}" + if (ShopText.dateMs(low.at) == today) "" else ", ${ShopText.day(ShopText.dateMs(low.at))}")
        return Row(estimate(g).let { if (it.isEmpty()) "" else "About $it" })
    }

    /**
     * Whether the person typed the link of [g], an idea from before that was kept with it. One that a card of ideas names came from the
     * assistant. The link has to be that of the card too: the person can have given the idea another one. The words tell it where a backup
     * gave it a new id.
     */
    fun typedBefore(id: String, idea: String, link: String, cards: List<ShopIdeasNote.Idea>): Boolean =
        cards.none { it.giftId.isNotEmpty() && it.link.trim() == link && (it.giftId == id || it.idea.trim() == idea) }

    /** The page behind the idea's link that may be read, or empty. One from the assistant that is a page of search results is none. */
    fun link(g: ShopGift): String = g.link.takeIf { web(it) && (GiftLook.of(g.look).byHand != false || !ShopLinks.isSearch(it, priced = true)) }.orEmpty()

    /**
     * The page behind the idea's link as a product. The person's own stands also when it gave no price: it is the page they kept, and it
     * opens. One from the assistant is a product with a price or nothing.
     */
    private fun kept(g: ShopGift, l: GiftLook): GiftProduct? = if (l.byHand == false) l.kept?.takeIf { it.cents >= 0 && !ShopLinks.isSearch(it.url, priced = true) && !ShopLinks.isSearch(g.link, priced = true) }
        else l.kept ?: g.link.takeIf { web(it) && l.keptFault.isNotEmpty() }?.let { GiftProduct(name = clean(g.idea), host = ShopWatchDraft.hostOf(it), url = it) }

    /** The products that fit and have a price, the kept page among them. */
    private fun sure(l: GiftLook, kept: GiftProduct?): List<GiftProduct> = (listOfNotNull(kept) + l.found.filter { !it.doubt }).filter { it.cents >= 0 }.distinctBy { it.url }

    enum class Kind { NEW, OFF, BROAD, NOTHING, SILENT, STOPPED, PRODUCTS, DONE }
    enum class First { NONE, KEPT, CHEAPEST }

    /** What the page shows. [first] is the card; [others] and [doubts] are rows, cheapest first. */
    data class View(
        val kind: Kind,
        val firstIs: First = First.NONE,
        val first: GiftProduct? = null,
        val others: List<GiftProduct> = emptyList(),
        val doubts: List<GiftProduct> = emptyList(),
    ) {
        /** What Which one did you buy offers. */
        val choices: List<GiftProduct> get() = listOfNotNull(first) + others + doubts
    }

    /** While the idea is watched, its page shows the watch in place of this. */
    fun view(g: ShopGift, searchOn: Boolean): View {
        if (g.state == ShopGift.BOUGHT || g.state == ShopGift.GIVEN) return View(Kind.DONE)
        val l = GiftLook.of(g.look)
        val kept = kept(g, l)
        val fits = sure(l, kept).sortedBy { it.total }
        val (which, first) = when {
            kept != null -> First.KEPT to kept
            fits.isNotEmpty() -> First.CHEAPEST to fits.first()
            else -> First.NONE to null
        }
        val others = (fits + listOfNotNull(kept)).distinctBy { it.url }.filter { it.url != first?.url }
        val doubts = l.found.filter { it.doubt && it.cents >= 0 && it.url != first?.url }.sortedBy { it.total }
        if (first != null || doubts.isNotEmpty()) return View(Kind.PRODUCTS, which, first, others, doubts)
        return View(when {
            !searchOn -> Kind.OFF
            l.fault == GiftLook.BROAD -> Kind.BROAD
            l.fault == GiftLook.NOTHING -> Kind.NOTHING
            l.fault == GiftLook.SILENT -> Kind.SILENT
            l.fault == GiftLook.STOPPED -> Kind.STOPPED
            // A look that ended has read only the page behind the link.
            l.tried > 0 || l.keptFault.isNotEmpty() -> Kind.NOTHING
            else -> Kind.NEW
        })
    }

    /** The line under the products: when they were looked up, or that the last look brought nothing and from when they are. */
    fun lookedUp(l: GiftLook, today: String): String {
        val from = if (l.at > 0) "These prices are from ${time(l.at, today)}." else ""
        return when (l.fault) {
            GiftLook.SILENT -> listOf("The web search did not answer ${time(l.tried, today)}.", from)
            GiftLook.NOTHING -> listOf("No other shop with a price found ${time(l.tried, today)}.", from)
            GiftLook.STOPPED -> listOf("The last look was cut short.", from)
            else -> listOf(if (l.at > 0) "Looked up ${time(l.at, today)}" else "")
        }.filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** The own day of [p]'s price, where the page does not say it: [said] is when the page says the prices are from, 0 when it says nothing. */
    fun ownDay(p: GiftProduct, said: Long, today: String): String =
        if (p.at <= 0 || ShopText.dateMs(p.at) == (if (said > 0) ShopText.dateMs(said) else today)) "" else "Price from ${time(p.at, today)}"

    /** "For Mia's birthday, Sat 16 Jan", "For Jonas". */
    fun forWhom(g: ShopGift): String {
        val what = if (g.occasion == ShopGift.CHRISTMAS) "the end of the year" else g.title.ifBlank { g.person }
        return (if (what.isBlank()) "" else "For $what") + if (g.day.isNotBlank() && what.isNotBlank()) ", ${ShopText.day(g.day)}" else ""
    }

    /** The state line: "Not bought yet", "Bought today", "Given Sat 19 Dec". */
    fun stateLine(g: ShopGift, today: String): String = when (g.state) {
        ShopGift.BOUGHT, ShopGift.GIVEN -> {
            val at = GiftLook.of(g.look).boughtAt
            val word = GiftListRules.stateLabel(g.state)
            if (g.state == ShopGift.BOUGHT && at > 0) "$word ${day(at, today)}" else word
        }
        else -> "Not bought yet"
    }
}
