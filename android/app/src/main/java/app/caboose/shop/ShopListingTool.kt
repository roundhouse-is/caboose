package app.caboose.shop

import android.content.Context
import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolEnv
import app.caboose.agent.Web
import app.caboose.folders.FolderDesk
import app.caboose.net.RhException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.net.URI

@Serializable
data class ShopListingNote(
    val title: String = "",
    val price: String = "",
    val place: String = "",
    val host: String = "",
    val url: String = "",
    val lines: List<Line> = emptyList(),
    val at: Long = 0,
) {
    @Serializable data class Line(val level: String, val text: String)
    fun encode(): String = Json.encodeToString(this)
    companion object {
        const val KIND = "shop_listing"
        fun of(text: String): ShopListingNote? = runCatching { Json.decodeFromString<ShopListingNote>(text) }.getOrNull()
    }
}

/** The shop tool's check action: reads a shared listing as the person's own reading and checks the facts in code. */
object ShopListingTool {
    private const val NO_LINK = "Nothing was checked: no search, page or message of this chat gave this link. Ask the user for the link of the listing."
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

    suspend fun check(a: JsonObject, env: ToolEnv): String {
        val link = a.s("link").let { if (it.isNotEmpty()) it else a.s("name") }
        if (link.isBlank() || !(link.startsWith("http://") || link.startsWith("https://"))) return "Could not open this page."
        val given = ShopLinks.given(link, app.caboose.agent.FoundLinks.inChat(env))?.url ?: return NO_LINK
        env.progress("Reading the listing")
        val page = try { Web.page(given) } catch (_: Exception) { return "Could not open this page." }
        if (page.text.isBlank()) return "Caboose could not find a listing on this page."
        val text = listOf(page.title, page.text).filter { it.isNotBlank() }.joinToString("\n")
        val raw = try {
            val model = FolderDesk.work(env.ctx).model()
            val input = ListingRead.input(page.title, page.text)
            model.ask(ListingRead.ASK, input) ?: model.ask(ListingRead.ASK, input)
        } catch (_: Exception) { null } ?: return "Caboose could not find a listing on this page."
        val obj = runCatching {
            val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
            if (from < 0 || to < from) null else Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject
        }.getOrNull() ?: return "Caboose could not find a listing on this page."
        val fields = ListingRead.accept(text, obj)
        if (fields.title.isEmpty() && fields.priceCents < 0 && fields.seller.kind.isEmpty() && fields.pay.isEmpty() && fields.place.isEmpty()) {
            return "Caboose could not find a listing on this page."
        }
        val host = runCatching { URI(page.url).host }.getOrNull()?.lowercase().orEmpty()
        var known = ShopText.cents(a.s("mark")) ?: -1
        if (known < 0) {
            val title = fields.title.ifBlank { page.title }
            val watches = ShopDesk.dao(env.ctx).allWatchesOnce().filter { it.state == ShopWatch.ON }
            val match = watches.filter { ShopNameSearch.sameName(it.title, title) }
            if (match.isNotEmpty()) {
                val prices = match.flatMap { w -> ShopDesk.dao(env.ctx).pricesOnce(w.id).map { p -> ShopCheck.total(p.cents, p.deliveryCents) } }
                known = prices.minOrNull() ?: -1
            }
        }
        val today = ShopText.dateMs(System.currentTimeMillis())
        val result = ListingCheck.of(fields, today, known, ListingCheck.marketplace(host))
        val price = if (fields.priceCents >= 0) ShopText.money(fields.priceCents, fields.currency) else ""
        val note = ShopListingNote(
            title = fields.title.ifBlank { page.title }, price = price, place = fields.place, host = host, url = page.url,
            lines = result.lines.map { ShopListingNote.Line(it.level, it.text) }, at = System.currentTimeMillis(),
        )
        env.show(AgentEvent.ShopListing(note))
        return "A listing card for ${note.title.ifBlank { "this link" }} is shown to the user. Nothing is bought or paid."
    }
}
