package app.caboose.shop

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.calendar.CalendarAccess
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.People
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

/** Gift lists, occasions and steps kept on the phone. */
object GiftDesk {
    val calendarSheet = MutableStateFlow(false)
    /** The folder whose **Add** asked for a gift idea. */
    val addIdea = MutableStateFlow<Long?>(null)
    val startIdea = MutableStateFlow<GiftTarget?>(null)
    /** The idea whose own page is open. */
    val giftOpen = MutableStateFlow<Long?>(null)
    /** An idea just taken out on its page, for the Undo in Your shopping. */
    val takenOut = MutableStateFlow<GiftLooks.Did?>(null)

    fun dao(ctx: Context) = ShopDesk.dao(ctx)

    suspend fun calendarList(ctx: Context): List<GiftCalendarInfo> {
        ShopBuild.giftCalendars(ctx)?.let { return it }
        if (!CalendarAccess.has(ctx)) return emptyList()
        return withContext(Dispatchers.IO) { GiftCalendar.calendars(ctx) }
    }

    suspend fun rows(ctx: Context): List<GiftDays.Row> {
        val s = Prefs.get(ctx).value
        if (!s.shopGifts) return emptyList()
        val picked = s.giftCalendars.map { it.toString() }.toSet()
        val events = ShopBuild.giftEvents(ctx) ?: if (picked.isEmpty() || !CalendarAccess.has(ctx)) emptyList() else withContext(Dispatchers.IO) { GiftCalendar.events(ctx, s.giftCalendars) }
        val states = dao(ctx).allGiftsOnce().map { GiftDays.State(it.eventKey, it.occasion, it.title, it.day, it.person, it.state) }
        val people = book(ctx)?.birthdays.orEmpty().map { GiftDays.Known(GiftDays.key(it), it.name, "${it.day}") }
        return GiftDays.rows(events, picked, states, LocalDate.now().toString(), people)
    }
    /** Your people, or null when nobody is kept. */
    private suspend fun book(ctx: Context): People.Book? { val dao = AppDb.get(ctx).folders()
        return dao.keptOnce().firstOrNull { it.isPeople }?.let { People.Book(dao.entriesOnce(it.id), LocalDate.now()) }
    }

    private suspend fun resolve(ctx: Context, folderId: Long, raw: GiftTarget, forWhom: String): GiftTarget {
        if (raw.title.isNotBlank()) return raw
        val who = forWhom.trim()
        val rows = dao(ctx).giftsOnce(folderId).filter { it.state != ShopGift.SKIP && it.idea.isNotBlank() }
        val endOfYear = who.equals("Christmas", true) || who.equals(GiftDays.END_TITLE, true)
        val match = if (who.isNotEmpty()) rows.firstOrNull { it.title.equals(who, true) || it.person.equals(who, true) || (it.occasion == ShopGift.CHRISTMAS && endOfYear) } else null
        if (match != null) return GiftTarget(match.occasion, match.title, match.day, match.eventKey, match.person)
        if (endOfYear) return GiftTarget(ShopGift.CHRISTMAS, GiftDays.END_TITLE, "", GiftDays.END_KEY, "")
        val title = who.ifBlank { GiftPage.LIST }
        return GiftTarget(ShopGift.OTHER, title, "", "", title)
    }

    /** [byHand]: the person typed the link themselves. */
    suspend fun addIdea(ctx: Context, target: GiftTarget, forWhom: String, idea: String, price: String, link: String, byHand: Boolean = false): Long {
        val folder = ShopOrders.ensureShopping(ctx)
        val t = resolve(ctx, folder, target, forWhom)
        val clean = idea.trim()
        val safeLink = link.trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }.orEmpty()
        return dao(ctx).insertGift(ShopGift(folderId = folder, occasion = t.occasion.ifBlank { ShopGift.OTHER }, title = t.title, day = t.day, eventKey = t.eventKey,
            person = t.person, idea = clean, price = price.trim(), link = safeLink, state = ShopGift.IDEA, createdAt = System.currentTimeMillis(),
            look = if (safeLink.isNotEmpty()) GiftLook(byHand = byHand).encode() else ""))
    }

    suspend fun addByHand(ctx: Context, who: String, idea: String, price: String, link: String): Long = addIdea(ctx, GiftTarget(), who, idea, price, link, byHand = true)

    /** Says for ideas from before who gave their link. Each is worked out once and holds it from then on, and the cards are read only when there is one. */
    suspend fun settle(ctx: Context) {
        val old = dao(ctx).giftsUnsettled().filter { GiftLook.of(it.look).byHand == null }
        if (old.isEmpty()) return
        // The iPhone app writes the kind in another way, and a backup brings it here.
        val cards = listOf(ShopIdeasNote.KIND, "shopIdeas").flatMap { AppDb.get(ctx).dao().ofKind(it) }.flatMap { ShopIdeasNote.of(it.content)?.ideas.orEmpty() }
        for (g in old) GiftLooks.tell(ctx, g.id, g.link, GiftPage.typedBefore(g.id.toString(), g.idea, g.link, cards))
    }

    suspend fun skip(ctx: Context, target: GiftTarget): Long? {
        val folder = ShopOrders.ensureShopping(ctx)
        val rows = dao(ctx).giftsOnce(folder)
        if (rows.any { it.state == ShopGift.SKIP && it.eventKey == target.eventKey && it.day == target.day }) return null
        return dao(ctx).insertGift(ShopGift(folderId = folder, occasion = target.occasion, title = target.title, day = target.day, eventKey = target.eventKey,
            person = target.person, idea = "", price = "", link = "", state = ShopGift.SKIP, createdAt = System.currentTimeMillis()))
    }

    /** Stops an occasion for good, kept with the gift lists so a locked backup carries it. Returns the row for Undo, or null when it is stopped already. */
    suspend fun stop(ctx: Context, target: GiftTarget): Long? {
        if (target.eventKey.isBlank()) return null
        val folder = ShopOrders.ensureShopping(ctx)
        if (dao(ctx).allGiftsOnce().any { it.state == ShopGift.STOP && it.eventKey == target.eventKey }) return null
        val who = GiftStop.person(target.title)
        return dao(ctx).insertGift(ShopGift(folderId = folder, occasion = target.occasion, title = target.title, day = "", eventKey = target.eventKey,
            person = who, idea = "", price = "", link = "", state = ShopGift.STOP, createdAt = System.currentTimeMillis()))
    }

    /** The occasions stopped for good, for **Remind me again** in Settings. */
    fun stopped(ctx: Context) = dao(ctx).allGiftsFlow().map { all -> all.filter { it.state == ShopGift.STOP }.sortedBy { GiftStop.of(it.occasion, it.title).listed.lowercase() } }

    suspend fun remindAgain(ctx: Context, id: Long) { dao(ctx).deleteGift(id) }

    suspend fun tailFor(ctx: Context, target: GiftTarget): String {
        val name = GiftIdeas.whom(target); val at = book(ctx)?.named(name, name)
        // What somebody close to them likes stands on the page of the person, so it is not taken for theirs.
        val likes = at?.sure?.takeIf { at.close == null }?.likes.orEmpty().map { it.words }
        return GiftIdeas.tail(target, ShopDesk.shopping(ctx)?.let { dao(ctx).giftsOnce(it.id) }.orEmpty(), likes)
    }
}

/** The gift occasion a chat was opened for, so its ideas card knows where Keep puts an idea. */
object GiftChats {
    private const val PREFS = "shop_gift_chats"
    private val map = MapSerializer(String.serializer(), GiftTarget.serializer())
    private fun read(ctx: Context): Map<String, GiftTarget> = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString("chats", "").orEmpty().let { raw -> if (raw.isBlank()) emptyMap() else runCatching { Json.decodeFromString(map, raw) }.getOrDefault(emptyMap()) }
    private fun write(ctx: Context, all: Map<String, GiftTarget>) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("chats", Json.encodeToString(map, all)).apply()
    fun mark(ctx: Context, chat: String, target: GiftTarget) { if (chat.isNotBlank()) write(ctx, read(ctx) + (chat to target)) }
    fun of(ctx: Context, chat: String?): GiftTarget? = chat?.let { read(ctx)[it] }
    fun forget(ctx: Context, chat: String) { write(ctx, read(ctx) - chat) }
}

/** The gift list and earlier ideas at the tail of the first message of a gift ideas chat. */
object GiftTail {
    private const val PREFS = "shop_gift_tail"
    private val map = MapSerializer(String.serializer(), String.serializer())
    private fun read(ctx: Context): Map<String, String> = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString("pending", "").orEmpty().let { raw -> if (raw.isBlank()) emptyMap() else runCatching { Json.decodeFromString(map, raw) }.getOrDefault(emptyMap()) }
    private fun write(ctx: Context, all: Map<String, String>) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("pending", Json.encodeToString(map, all)).apply()
    fun mark(ctx: Context, chat: String, tail: String) { if (chat.isNotBlank() && tail.isNotBlank()) write(ctx, read(ctx) + (chat to tail)) }
    fun consume(ctx: Context, chat: String): String {
        val all = read(ctx).toMutableMap()
        val tail = all.remove(chat) ?: return ""
        write(ctx, all)
        return tail
    }
}
