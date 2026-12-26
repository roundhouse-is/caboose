package app.caboose.folders

import android.content.Context
import app.caboose.agent.Ssrf
import app.caboose.agent.WebSearch
import app.caboose.net.PoliteFetch
import app.caboose.net.Robots
import app.caboose.place.Position
import app.caboose.shop.DbShopStore
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopFetch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The phone's side of [RentalBranch]: the web search, polite page reads, the folder's model and the geocoder. */
object RentalDesk {
    /** After a trip folder was read. Only when the server's chats can search the web, and quiet when the look fails: it is tried again later. */
    suspend fun look(ctx: Context, w: FolderWork, id: Long) {
        if (FolderDesk.dao(ctx).one(id)?.kind != Folder.TRIP || !DoctorTool.searchOn(ctx)) return
        try { w.branches(id, web(ctx, w)) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
    }

    internal fun web(ctx: Context, w: FolderWork) = object : RentalBranch.Web {
        override suspend fun search(q: String) = WebSearch.hits(q).map { RentalBranch.Hit(it.url, it.title) }
        override suspend fun page(url: String): String? = withContext(Dispatchers.IO) {
            val safe = runCatching { Ssrf.check(url).toString() }.getOrNull() ?: return@withContext null
            val (robots, path) = PoliteFetch.robotsFor(safe, DbShopStore(ShopDesk.dao(ctx)), System.currentTimeMillis())
            if (Robots.allows(robots.body, robots.status, path) != "allowed") return@withContext null
            val res = runCatching { ShopFetch.get(safe) }.getOrNull()?.takeIf { it.status in 200..299 } ?: return@withContext null
            HealthPage.readHtml(res.body, res.url.ifBlank { safe }).text
        }
        override suspend fun ask(system: String, user: String) = w.model().ask(system, user)
        override suspend fun country(town: String) = Position.country(ctx, town)
        override suspend fun listings(q: String) = Position.listings(ctx, q)
        override suspend fun coords(address: String) = Position.coords(ctx, address)?.let { it.lat to it.lon }
    }
}
