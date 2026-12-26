package app.caboose.shop

import app.caboose.agent.FoundLinks
import android.content.Context
import app.caboose.agent.AgentEvent
import app.caboose.agent.Builtins
import app.caboose.agent.MoreTools
import app.caboose.agent.Searching
import app.caboose.agent.SearchKind
import app.caboose.agent.SearchTable
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.agent.Jobs
import app.caboose.agent.obj
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.net.Scored
import app.caboose.net.Decide
import app.caboose.net.Word
import app.caboose.cards.FactCard
import app.caboose.agent.Router
import app.caboose.agent.Action
import app.caboose.ui.searchReady
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

@Serializable
data class ShopDraftNote(
    val kind: String = "watch",
    val title: String = "",
    val product: String = "",
    val url: String = "",
    val host: String = "",
    val markCents: Long = -1,
    val picks: List<Pick> = emptyList(),
    val orderId: Long = 0,
    val pieces: Int = 1,
    val unit: String = "",
    val piecesKnown: Boolean = false,
    val state: String = "draft",
    val at: Long = 0,
) {
    @Serializable
    data class Pick(
        val host: String = "", val url: String = "", val title: String = "", val cents: Long = 0,
        val deliveryCents: Long = -1, val listCents: Long = -1, val currency: String = "EUR",
        val etag: String = "", val modified: String = "", val ticked: Boolean = true, val doubt: Boolean = false,
        val source: String = ShopPrice.PAGE, val stated30Cents: Long = -1,
    )

    fun encode(): String = Json.encodeToString(this)
    fun draft(): WatchDraft {
        val first = picks.firstOrNull()
        val price = PriceRead.Price(first?.cents ?: 0, first?.currency ?: "EUR", first?.deliveryCents ?: -1, first?.listCents ?: -1, title)
        return WatchDraft(
            url = first?.url ?: url, host = first?.host ?: host, title = title.ifBlank { product }, price = price, markCents = markCents,
            etag = first?.etag.orEmpty(), modified = first?.modified.orEmpty(),
            picks = picks.map { WatchPick(it.host, it.url, it.title.ifBlank { title }, PriceRead.Price(it.cents, it.currency, it.deliveryCents, it.listCents, it.title), it.etag, it.modified, it.ticked, it.doubt, it.source, it.stated30Cents) },
            orderId = orderId, pieces = pieces, unit = unit, piecesKnown = piecesKnown, name = product,
        )
    }

    companion object {
        const val KIND = "shop_draft"
        fun of(text: String): ShopDraftNote? = runCatching { Json.decodeFromString<ShopDraftNote>(text) }.getOrNull()
        fun watch(title: String, product: String, url: String, host: String, price: PriceRead.Price, markCents: Long, picks: List<WatchPick> = emptyList(), orderId: Long = 0, pieces: Int = 1, unit: String = "", piecesKnown: Boolean = false): ShopDraftNote {
            val all = if (picks.isNotEmpty()) picks else listOf(WatchPick(host, url, title, price, ticked = true))
            return ShopDraftNote(kind = "watch", title = title, product = product, url = url, host = host, markCents = markCents,
                picks = all.map { Pick(it.host, it.url, it.title, it.price.cents, it.price.deliveryCents, it.price.listCents, it.price.currency, it.etag, it.modified, it.ticked, it.doubt, it.source, it.stated30Cents) },
                orderId = orderId, pieces = pieces, unit = unit, piecesKnown = piecesKnown, state = "draft", at = System.currentTimeMillis())
        }
    }
}

object ShopTool {
    const val NAME = "shop"
    const val LABEL = "Help with shopping"
    const val GROUP = "Built in"

    val schema = buildJsonObject {
        fun s(desc: String, vararg e: String) = buildJsonObject {
            put("type", "string"); if (e.isNotEmpty()) put("enum", JsonArray(e.map(::JsonPrimitive))); put("description", desc)
        }
        put("type", "object")
        put("properties", buildJsonObject {
            put("action", s("watch: start a price watch from a page link or from the words for a product or a kind of thing. check: check a listing link for warning signs. ideas: show gift ideas for one person as a card. track: set, change or remove the parcel number and carrier of a kept order, when the user gives one", "watch", "check", "ideas", "track"))
            put("order", s("For track: the kept order, by its product or shop as the user said it"))
            put("parcel", s("For track: the parcel number, copied sign by sign from the user's message"))
            put("carrier", s("For track: the carrier the user or their message names, like DHL"))
            put("remove", buildJsonObject { put("type", "boolean"); put("description", "For track: true to take out the parcel number the user gave") })
            put("link", s("The product page or listing link the user gave or shared. For track: the carrier's tracking link the user shared"))
            put("name", s("For watch without a link: the product or the kind of thing in the user's own words, with the size, colour or material they said"))
            put("mark", s("The price the user named, with its currency code, like 90 EUR or 150 USD"))
            put("for", s("Who the gift is for, as the user said it"))
            put("ideas", buildJsonObject {
                put("type", JsonPrimitive("array"))
                put("description", JsonPrimitive("Gift ideas for that person"))
                put("items", buildJsonObject {
                    put("type", JsonPrimitive("object"))
                    put("properties", buildJsonObject {
                        put("idea", s("One gift idea"))
                        put("price", s("A price range, like 30 to 50 EUR"))
                        put("link", s("Optional: a product page's address, only as a web search or a page read in this chat gave it, never a guess or search page"))
                    })
                })
            })
        })
        put("required", JsonArray(listOf(JsonPrimitive("action"))))
    }

    val def = ToolDef(
        NAME, LABEL,
        "Shopping help. watch: when the user wants to hear when something gets cheaper, start a price watch from its page link or its name; it starts at once, finds the shops itself, checks them once a day, and the user can undo it on the card. Start a watch only when the user asks you to watch or to tell them. To a wish or a hope that something gets cheaper, or a question if a price is good, answer in words only; you may offer a watch. " +
            "check: check a listing link from a marketplace or a shop for warning signs; the app shows the facts as a card. " +
            "ideas: show gift ideas for one person as a card, each with a price range and maybe a link; the user keeps the ones they like. " +
            "track: put the parcel number the user gives on a kept order in Your shopping, so its page can track the parcel; also to change or remove it. Never use it to buy, pay or write to a seller.",
        schema, "read", "auto", GROUP
    ) { a, env -> run(a, env) }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

    fun searchOn(ctx: Context): Boolean = SearchOn(ctx)

    private fun SearchOn(ctx: Context): Boolean {
        val s = Prefs.get(ctx).value
        val k = s.searchKind
        if (k == SearchKind.BuiltIn) return SearchTable.freeOrder.any { it.id !in s.searchOff } || SearchKind.Wikipedia.id !in s.searchOff
        val login = s.searchLogin(k)
        return searchReady(k, login.url, login.key.isNotEmpty())
    }

    /** Also in ShopDesk1b.swift. The person may write a full product name or only what they want, like a type, a size and an amount. */
    const val MATCH_QUESTION = "Is the page title a product that the person's words describe? The words may be a full product name, or only a kind of product with its size, amount or other details; " +
        "then a product of any brand that fits all of them counts. When the words name a brand or a model, only that one counts. Sizes and amounts written another way, like 96 GB for 2x48GB, still count. Answer yes or no."

    internal suspend fun scoreName(ctx: Context, product: String, title: String): Double? =
        chance(ctx, MATCH_QUESTION, buildJsonObject { put("product", product.take(200)); put("title", title.take(200)) })

    /** The chance that the answer to [question] about [state] is yes: by the decision model, else by the word of the chat model. Null when neither answers. */
    internal suspend fun chance(ctx: Context, question: String, state: JsonObject): Double? {
        val s = Prefs.get(ctx).value
        (Decide.of(s).score(question, state, 3_000, "interactive") as? Scored.Of)?.p()?.let { return it }
        if (!s.of(ModelJob.Chat).ready) return null
        return when (Decide(s.of(ModelJob.Chat), null).word(Router.pick(Action.Background, s, "").model, question, state.toString(), 8_000, "shop", "background")) { Word.Yes -> 1.0; Word.No -> 0.0; else -> null }
    }

    /** One slow shop must not hold up the others: what is not read by then is left out. */
    private const val READ_MS = 45_000L

    internal suspend fun wants(ctx: Context, name: String, home: ShopNameSearch.Home): Wants? = kotlinx.coroutines.withTimeoutOrNull(READ_MS) { Wants.read(ctx, name, home.country) }

    /** The one search for shops by a product's name or a person's words, for a watch and for a gift idea. Only [name] leaves the phone. */
    suspend fun findByName(ctx: Context, name: String, onPage: (Int, Int) -> Unit = { _, _ -> },
        read: suspend (String) -> ShopWatchDraft.ReadResult = { ShopWatchDraft.fetchPage(ctx, it, search = true) }): ShopNameSearch.Outcome {
        val settings = Prefs.get(ctx).value
        val searching = Searching.of(settings)
        val language = app.caboose.agent.WebSearch.wikiLanguage(settings.language)
        val home = ShopNameSearch.Home.of(app.caboose.agent.SearchWhere.phone(settings.language).country)
        return ShopNameSearch.find(name, language, home, wants = { wants(ctx, name, home) }, look = { Wants.look(ctx, it) }, search = { searching.hits(it) },
            read = { kotlinx.coroutines.withTimeoutOrNull(READ_MS) { read(it) } ?: ShopWatchDraft.ReadResult.Fail("noanswer") }, score = { scoreName(ctx, name, it) }, onPage = onPage)
    }

    suspend fun run(a: JsonObject, env: ToolEnv): String {
        return when (a.str("action").lowercase()) {
            "watch" -> watch(a, env)
            "check" -> app.caboose.shop.ShopListingTool.check(a, env)
            "ideas" -> ideas(a, env)
            "track" -> track(a, env)
            else -> throw app.caboose.net.RhException("Use watch, check, ideas or track.")
        }
    }

    /** The result says exactly what was set, or why nothing was, so the answer cannot claim a change that did not happen. */
    private suspend fun track(a: JsonObject, env: ToolEnv): String {
        val remove = (a["remove"] as? JsonPrimitive)?.booleanOrNull == true
        val found = OrderParcel.find(env.ctx, a.str("order"))
        if (found.isEmpty()) return "Nothing was set: no kept order in Your shopping matches \"${a.str("order")}\". Ask the user which order it is."
        if (found.size > 1) return "Nothing was set: several kept orders could be meant: " + found.joinToString("; ") { it.second } + ". Ask the user which one, then call again with order set to its name."
        val (id, name) = found.single()
        if (remove) {
            return if (OrderParcel.remove(env.ctx, id)) { env.acted(); "The parcel number the user gave is taken out of the order $name." } else "Nothing was taken out: the order $name has no parcel number the user gave."
        }
        val parcel = a.str("parcel")
        if (parcel.isEmpty()) return "Nothing was set: give the parcel number, copied from the user's message."
        val said = app.caboose.folders.FolderTool.lines(env.db.dao().messagesOnce(env.chat)).filter { it.mine }.takeLast(10)
        val flat = parcel.filterNot(Char::isWhitespace)
        if (said.none { it.text.filterNot(Char::isWhitespace).contains(flat, ignoreCase = true) }) return "Nothing was set: the parcel number $parcel is not in the user's messages. Ask them for it."
        val link = a.str("link").let { l -> if (l.isEmpty()) l else ShopLinks.given(l, FoundLinks.inChat(env))?.url.orEmpty() }
        val carrier = OrderParcel.carrier(a.str("carrier"), parcel, link)
        val e = OrderParcel.set(env.ctx, id, parcel, carrier, link)
        env.acted()
        val kept = e.words.isNotEmpty()
        val linkLine = if (a.str("link").isNotEmpty() && !kept) " The shared link was not kept: it is not the carrier's own tracking page for this number." else ""
        val track = if (kept || carrier.isNotEmpty()) " The order page shows Track the parcel." else " No carrier is known, so the page shows the number to copy and no Track button."
        return "Parcel $parcel${if (carrier.isNotEmpty()) " with $carrier" else ""} is now on the order $name.$track$linkLine"
    }

    private suspend fun ideas(a: JsonObject, env: ToolEnv): String {
        val forWhom = a.str("for")
        val found = FoundLinks.inChat(env)
        var leftOut = 0
        val ideas = (a["ideas"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
            val idea = (o["idea"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            if (idea.isEmpty()) return@mapNotNull null
            val price = (o["price"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val raw = (o["link"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val link = ShopLinks.given(raw, found)?.takeIf { GiftPage.web(it.url) }
            if (link == null && raw.isNotEmpty()) leftOut++
            ShopIdeasNote.Idea(idea.take(200), price.take(80), link?.url.orEmpty(), from = link?.from?.word.orEmpty())
        }.take(12)
        if (ideas.isEmpty()) return "No gift ideas were shown. Ask the user what the person likes."
        val target = GiftChats.of(env.ctx, env.chat) ?: GiftTarget()
        val note = ShopIdeasNote(forWhom = forWhom.take(120), ideas = ideas, occasion = target.occasion, title = target.title, day = target.day,
            eventKey = target.eventKey, person = target.person, at = System.currentTimeMillis())
        env.show(AgentEvent.ShopIdeas(note)); env.acted()
        return "Gift ideas for ${forWhom.ifBlank { "the person" }} are shown to the user. Prices are estimates, not deals. Nothing is kept until they tap Keep." + leftOutLine(leftOut)
    }

    private fun leftOutLine(n: Int): String = if (n == 0) "" else
        " ${if (n == 1) "1 link was" else "$n links were"} left out: no web search or page read in this chat gave ${if (n == 1) "it" else "them"}, or it was a page of search results. Do not give such a link in the answer."

    /** Starts the watch at once and draws its card, then waits for the first look, so that the answer can say what is watched. */
    private suspend fun watch(a: JsonObject, env: ToolEnv): String {
        val said = a.str("link")
        val link = if (ShopLinks.isLink(said)) ShopLinks.given(said, FoundLinks.inChat(env))?.url.orEmpty() else ""
        val name = a.str("name").ifBlank { if (ShopLinks.isLink(said)) "" else said }
        if (link.isEmpty() && name.isBlank()) return if (said.isEmpty()) "Nothing is watched: ask the user what to watch." else "Nothing is watched: no message, web search or page in this chat gave that link. Call again with name, the product in the user's words."
        val mark = ShopText.sum(a.str("mark"), PriceWatches.home(env.ctx).currency)
        env.progress("Looking in shops")
        val id = PriceWatches.start(env.ctx, link.ifEmpty { name }, mark)
        // The number and the moment of the start together name the watch, also after a backup went to another phone.
        val at = ShopDesk.dao(env.ctx).priceWatch(id)?.createdAt ?: 0
        val note = env.draw(FactCard(FactCard.WATCH, at = at, title = name.ifBlank { ShopText.shopName(ShopWatchDraft.hostOf(link)) }, ref = "$id", state = FactCard.SET))
        env.acted()
        PriceWatches.wait(id)
        val s = PriceWatches.state(env.ctx, id) ?: return "The user took the watch back. Nothing is watched."
        return said(s, searchOn(env.ctx)) + note
    }

    private fun said(s: PriceWatches.State, searchOn: Boolean): String {
        val w = s.watch
        val hears = if (w.targetCents >= 0) "The user hears when one costs ${ShopText.money(w.targetCents, w.targetCurrency)} or less." + (if (s.apart.isEmpty()) "" else " But the shops found price in ${s.apart.joinToString()}, which Caboose does not compare with ${w.targetCurrency}. Tell the user they can set a price in ${s.apart.first()}.") else "The user hears when it is at least ${WatchRules.PERCENT} percent under its lowest price so far."
        return "The watch \"${w.name}\" has started. " + when (s.shows(false, searchOn)) {
            WatchRules.Shows.ITEMS -> "Caboose looks once a day. Now: ${s.chat}. $hears"
            WatchRules.Shows.LOOKING -> "Caboose is still looking in shops."
            WatchRules.Shows.BROAD -> "The words are very wide, so Caboose has not looked in shops yet. Ask the user for more exact words, or they can open the watch and tap Watch anyway."
            WatchRules.Shows.OFF -> "Web search is off, so nothing was found yet. The watch stays and looks as soon as the user turns web search on."
            WatchRules.Shows.SILENT -> "The web search does not answer right now, so nothing was found yet. The watch stays and tries again by itself."
            WatchRules.Shows.DOUBT -> "Caboose is not sure that what it found fits, so nothing is watched yet. The user can open the watch and choose."
            WatchRules.Shows.LINK -> WatchFaults.link(w.fault) + " No price is watched yet. The user can open the watch and then the page."
            WatchRules.Shows.NONE -> "Caboose found no shop with a price yet. The watch stays and looks again tomorrow. Other words may help."
        }
    }
}
