package app.caboose.shop

import androidx.room.*
import app.caboose.folders.Folder
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** One page of Your shopping or one order inside it. */
@Serializable @Entity(tableName = "shop_pages", indices = [Index("parentId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class ShopPage(
    @PrimaryKey val folderId: Long,
    val role: String,
    val parentId: Long = 0,
    val number: String = "",
    val shop: String = "",
    val findAsked: Int = 0,
    val paused: Boolean = false,
    val receivedAt: Long = 0,
    val keepingAt: Long = 0,
    val foundAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val trackId: Long = 0,
    @ColumnInfo(defaultValue = "0") val missingAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val lateAt: Long = 0,
    /** [ORDER], [FOOD] or [RIDE]: what [Spend.of] or the person made of the purchase. */
    @ColumnInfo(defaultValue = "order") val kind: String = ORDER,
    /** Who set [kind]: blank for code, [BY_PERSON], [BY_PARCEL] when a carrier's mail moved it, [BY_KEPT] after Undo of the re-sort. */
    @ColumnInfo(defaultValue = "") val kindBy: String = "",
    @ColumnInfo(defaultValue = "0") val kindAt: Long = 0,
    /** The mail domain of the purchase's first mail, so the person's word follows its sender. */
    @ColumnInfo(defaultValue = "") val sender: String = "",
    /** On the shopping page: when the orders kept before food and rides were sorted once. */
    @ColumnInfo(defaultValue = "0") val sortedAt: Long = 0,
    /** The hash of the file the person gave for a receipt, kept after its reading so the same file is one receipt. */
    @ColumnInfo(defaultValue = "") val receiptKey: String = "",
) {
    val spend: Boolean get() = kind == FOOD || kind == RIDE
    companion object {
        const val SHOPPING = "shopping"
        const val ORDER = "order"
        const val FOOD = "food"
        const val RIDE = "ride"
        const val BY_PERSON = "person"
        const val BY_PARCEL = "parcel"
        const val BY_KEPT = "kept"
        const val ASK_NOT = 0
        const val ASK_YES = 1
        const val ASK_NO = 2
    }
}

/**
 * What the person watches: a product or a kind of thing. Its pages are the [ShopWatch] rows that name it in `groupId`, and a gift idea
 * names it in `watchId`. It can stand here before its first page.
 */
@Serializable @Entity(tableName = "price_watches", indices = [Index("folderId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class PriceWatch(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long,
    val name: String,
    /** The words that go to the web search. Blank: nothing is searched. */
    val words: String = "",
    /** The page of a link of the person, when the watch began with one. */
    val link: String = "",
    val targetCents: Long = -1,
    /** The currency the person named with [targetCents]. Pages in another one are not compared with it. */
    val targetCurrency: String = "EUR",
    /** [WatchRules.ONE], [WatchRules.EACH], or blank while nobody answered. */
    val kind: String = "",
    val state: String = ShopWatch.ON,
    val createdAt: Long,
    /** Looks for more shops by itself. False for a link and for a watch from before, until the person asks for it. */
    val more: Boolean = true,
    /** The day of the next look, as 2027-01-09. */
    val nextDay: String = "",
    /** How many looks in a row found nothing. */
    val empty: Int = 0,
    /** The last look that a web search answered. */
    val lookedAt: Long = 0,
    /** How the last look ended: blank, [WatchRules.STOPPED], [WatchRules.NOTHING], [WatchRules.SILENT], [WatchRules.BROAD], or why the page of [link] cannot be read. */
    val fault: String = "",
    /** Pages read by the last look. */
    val read: Int = 0,
    val stillAt: Long = 0,
    /** The order of something bought before, whose price for each piece is compared. */
    val orderId: Long = 0,
    val unit: String = "",
)

/** One shop page of a [PriceWatch]. */
@Serializable @Entity(tableName = "shop_watches", indices = [Index("folderId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class ShopWatch(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long,
    val url: String,
    val host: String,
    val title: String,
    val currency: String = "EUR",
    /** Only in rows and backups from before [PriceWatch], as is [stillAt]. */
    val markCents: Long = -1,
    val state: String = ON,
    val createdAt: Long,
    val checkedAt: Long = 0,
    val etag: String = "",
    val modified: String = "",
    val fault: String = "",
    val faultSince: Long = 0,
    /** The [PriceWatch] it belongs to. */
    @ColumnInfo(defaultValue = "0") val groupId: Long = 0,
    @ColumnInfo(defaultValue = "0") val stillAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val orderId: Long = 0,
    @ColumnInfo(defaultValue = "1") val pieces: Int = 1,
    @ColumnInfo(defaultValue = "") val unit: String = "",
    /** The page or the person said how many pieces are in a pack. */
    @ColumnInfo(defaultValue = "0") val piecesKnown: Boolean = false,
    /** When a later look found it. 0: it is there from the start, or the person added it. */
    @ColumnInfo(defaultValue = "0") val foundAt: Long = 0,
    /** What the person named and the page does not state, like Size not checked. */
    @ColumnInfo(defaultValue = "") val note: String = "",
    /** 1: the page may sell a used one, because the person asked for one or gave such a page. 0: only a new one. -1: from before, so the next check tells. */
    @ColumnInfo(defaultValue = "-1") val takesUsed: Int = -1,
) {
    companion object {
        const val ON = "on"
        const val STOPPED = "stopped"
        const val BOUGHT = "bought"
        /** The person took it out. It never comes back by itself. */
        const val OUT = "out"
        /** Found, but not sure that it fits. It waits for the person and is not checked. */
        const val DOUBT = "doubt"
        const val ROBOTS = "robots"
        const val NOPRICE = "noprice"
        /** A list of offers, so no price on it is that of one product. */
        const val MANY = "many"
        /** The page sells a used one now, and nobody asked for one. */
        const val USED = "used"
        const val ANSWERED = "answered"
        const val SERVER = "server"
        /** The page says the item or listing is no longer offered. */
        const val GONE = "gone"
    }
}

@Serializable @Entity(tableName = "shop_prices", indices = [Index("watchId")],
    foreignKeys = [ForeignKey(entity = ShopWatch::class, parentColumns = ["id"], childColumns = ["watchId"], onDelete = ForeignKey.CASCADE)])
data class ShopPrice(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val watchId: Long,
    val at: Long,
    val cents: Long,
    val deliveryCents: Long = -1,
    val listCents: Long = -1,
    val currency: String = "EUR",
    val source: String = PAGE,
    @ColumnInfo(defaultValue = "-1") val stated30Cents: Long = -1,
    @ColumnInfo(defaultValue = "") val ref: String = "",
    /** The shop said that it is sold out. */
    @ColumnInfo(defaultValue = "0") val sold: Boolean = false,
) {
    companion object { const val PAGE = "page"; const val SAME = "same"; const val PERSON = "person"; const val MODEL = "model"; const val MAIL = "mail"
        /** Read in Caboose's browser, as the person's own visit, because the plain read was refused. */
        const val BROWSER = "browser"
        /** What a shop's data says of an item that is sold out for now. */
        const val OUT = "OutOfStock" }
}

@Serializable @Entity(tableName = "shop_deals", indices = [Index("watchId")],
    foreignKeys = [ForeignKey(entity = ShopWatch::class, parentColumns = ["id"], childColumns = ["watchId"], onDelete = ForeignKey.CASCADE)])
data class ShopDeal(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val watchId: Long,
    val priceId: Long,
    val cents: Long,
    val at: Long,
    val toldAt: Long = 0,
    val lookedAt: Long = 0,
    val laterUntil: Long = 0,
    val gone: Boolean = false,
    val verdict: String = MARK,
    /** The price without delivery of the lowest check before this one, or -1. */
    @ColumnInfo(defaultValue = "-1") val lowCents: Long = -1,
) {
    companion object { const val MARK = "mark"; const val LOWEST = "lowest"; const val PIECE = "piece" }
}

@Serializable @Entity(tableName = "shop_robots")
data class ShopRobots(
    @PrimaryKey val host: String,
    val status: Int,
    val at: Long,
    val body: String,
)

/** A price alert mail matched to a watch, or waiting to be asked about. */
@Serializable @Entity(tableName = "shop_alerts", indices = [Index("watchId")])
data class ShopAlert(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val watchId: Long = 0,
    val mailKey: String,
    val sender: String,
    val title: String,
    val currency: String = "EUR",
    val state: String = ASKED,
    val cents: Long,
    val at: Long,
) {
    companion object { const val ASKED = "asked"; const val YES = "yes"; const val NO = "no" }
}

/** One gift list row: an idea, a skip for one occasion and year, or a stop for good. */
@Serializable @Entity(tableName = "shop_gifts", indices = [Index("folderId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class ShopGift(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long,
    val occasion: String,
    val title: String,
    val day: String,
    val eventKey: String,
    val person: String,
    val idea: String,
    val price: String,
    val link: String,
    val state: String = IDEA,
    @ColumnInfo(defaultValue = "0") val watchId: Long = 0,
    val createdAt: Long,
    /** What a look in shops found and which product was bought: a [GiftLook] as JSON, the same on both phones, so a locked backup carries it. */
    @ColumnInfo(defaultValue = "") val look: String = "",
) {
    companion object {
        const val BIRTHDAY = "birthday"
        const val CHRISTMAS = "christmas"
        const val OTHER = "other"
        const val IDEA = "idea"
        const val BOUGHT = "bought"
        const val GIVEN = "given"
        const val SKIP = "skip"
        /** Never again for this event, whatever the year: `day` is blank. */
        const val STOP = "stop"
    }
}

@Serializable
class ShopCopy(
    val pages: List<ShopPage> = emptyList(),
    val watches: List<ShopWatch> = emptyList(),
    val prices: List<ShopPrice> = emptyList(),
    val deals: List<ShopDeal> = emptyList(),
    val robots: List<ShopRobots> = emptyList(),
    val alerts: List<ShopAlert> = emptyList(),
    val gifts: List<ShopGift> = emptyList(),
    val waiting: List<WaitingItem> = emptyList(),
    val priceWatches: List<PriceWatch> = emptyList(),
)

@Dao
interface ShopDao {
    @Query("SELECT f.* FROM folders f JOIN shop_pages p ON p.folderId = f.id WHERE p.role = 'shopping' AND f.state != 'removed' ORDER BY f.id DESC LIMIT 1")
    fun shoppingFlow(): Flow<Folder?>
    @Query("SELECT f.* FROM folders f JOIN shop_pages p ON p.folderId = f.id WHERE p.role = 'shopping' AND f.state != 'removed' ORDER BY f.id DESC LIMIT 1")
    suspend fun shoppingOnce(): Folder?
    @Query("SELECT folderId FROM shop_pages WHERE role = 'shopping'") fun shoppingFolderIds(): Flow<List<Long>>
    @Query("SELECT parentId FROM shop_pages WHERE role = 'order' AND kind = 'order'") fun orderParents(): Flow<List<Long>>
    @Query("SELECT p.* FROM shop_pages p JOIN folders f ON f.id = p.folderId WHERE p.role = 'order' AND p.kind = 'order' AND p.parentId = :parentId AND f.state != 'removed' ORDER BY f.createdAt DESC")
    fun ordersFlow(parentId: Long): Flow<List<ShopPage>>
    @Query("SELECT p.* FROM shop_pages p JOIN folders f ON f.id = p.folderId WHERE p.role = 'order' AND p.kind != 'order' AND f.state != 'removed' ORDER BY f.createdAt DESC")
    fun spendFlow(): Flow<List<ShopPage>>
    @Query("SELECT p.* FROM shop_pages p JOIN folders f ON f.id = p.folderId WHERE p.role = 'order' AND p.kindBy = 'person' AND p.sender = :sender AND f.state != 'removed'")
    suspend fun wordsOnce(sender: String): List<ShopPage>
    @Query("UPDATE shop_pages SET kind = :kind, kindBy = :by, kindAt = :at WHERE folderId = :folderId") suspend fun setKind(folderId: Long, kind: String, by: String, at: Long)
    @Query("UPDATE shop_pages SET sortedAt = :at WHERE folderId = :folderId") suspend fun setSortedAt(folderId: Long, at: Long)
    @Query("UPDATE shop_pages SET sender = :sender WHERE folderId = :folderId") suspend fun setSender(folderId: Long, sender: String)
    @Query("SELECT p.* FROM shop_pages p JOIN folders f ON f.id = p.folderId WHERE p.role = 'order' AND p.parentId = :parentId AND f.state != 'removed' ORDER BY f.createdAt DESC")
    suspend fun ordersOnce(parentId: Long): List<ShopPage>
    /** Orders that are parcels: food and rides never reach Your turn, notices or the widget. */
    @Query("SELECT p.* FROM shop_pages p JOIN folders f ON f.id = p.folderId WHERE p.role = 'order' AND p.kind = 'order' AND f.state != 'removed' AND (p.number != '' OR p.parentId != 0)")
    suspend fun parcelPagesOnce(): List<ShopPage>
    @Query("SELECT p.* FROM shop_pages p JOIN folders f ON f.id = p.folderId WHERE p.role = 'order' AND f.state != 'removed'")
    suspend fun keptPagesOnce(): List<ShopPage>
    @Query("SELECT * FROM shop_pages WHERE folderId = :folderId") fun pageFlow(folderId: Long): Flow<ShopPage?>
    @Query("SELECT * FROM shop_pages WHERE folderId = :folderId") suspend fun page(folderId: Long): ShopPage?
    @Query("SELECT * FROM shop_pages WHERE role = 'order' AND receiptKey = :key LIMIT 1") suspend fun pageByReceiptKey(key: String): ShopPage?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putPage(p: ShopPage)
    @Query("UPDATE shop_pages SET findAsked = :v WHERE folderId = :folderId") suspend fun setFindAsked(folderId: Long, v: Int)
    @Query("UPDATE shop_pages SET paused = :paused WHERE folderId = :folderId") suspend fun setPaused(folderId: Long, paused: Boolean)
    @Query("UPDATE shop_pages SET receivedAt = :at, missingAt = 0, lateAt = 0 WHERE folderId = :folderId") suspend fun setReceivedAt(folderId: Long, at: Long)
    @Query("UPDATE shop_pages SET keepingAt = :at WHERE folderId = :folderId") suspend fun setKeepingAt(folderId: Long, at: Long)
    @Query("UPDATE shop_pages SET foundAt = :at WHERE folderId = :folderId") suspend fun setFoundAt(folderId: Long, at: Long)
    @Query("UPDATE shop_pages SET trackId = :trackId WHERE folderId = :folderId") suspend fun setTrackId(folderId: Long, trackId: Long)
    @Query("UPDATE shop_pages SET missingAt = :at WHERE folderId = :folderId") suspend fun setMissingAt(folderId: Long, at: Long)
    @Query("UPDATE shop_pages SET lateAt = :at WHERE folderId = :folderId") suspend fun setLateAt(folderId: Long, at: Long)
    @Query("UPDATE shop_pages SET receivedAt = :received, missingAt = :missing, lateAt = :late WHERE folderId = :folderId") suspend fun setArrival(folderId: Long, received: Long, missing: Long, late: Long)
    @Query("UPDATE shop_pages SET receivedAt = :at, missingAt = 0, lateAt = 0 WHERE folderId = :folderId") suspend fun setReceived(folderId: Long, at: Long)
    @Query("UPDATE shop_pages SET number = :number, shop = :shop, parentId = :parentId WHERE folderId = :folderId") suspend fun setOrder(folderId: Long, number: String, shop: String, parentId: Long)
    @Query("UPDATE shop_pages SET receiptKey = :key WHERE folderId = :folderId") suspend fun setReceiptKey(folderId: Long, key: String)

    @Query("SELECT * FROM shop_watches WHERE state = 'on' AND groupId IN (SELECT id FROM price_watches WHERE state = 'on') ORDER BY createdAt, id") suspend fun watched(): List<ShopWatch>
    @Query("SELECT * FROM shop_watches WHERE state = 'on' AND groupId IN (SELECT id FROM price_watches WHERE state = 'on') ORDER BY createdAt, id") fun watchedFlow(): Flow<List<ShopWatch>>
    @Query("SELECT * FROM shop_watches WHERE folderId = :folderId ORDER BY createdAt DESC") suspend fun watchesOnce(folderId: Long): List<ShopWatch>
    @Query("SELECT * FROM shop_watches ORDER BY createdAt DESC") suspend fun allWatchesOnce(): List<ShopWatch>
    @Query("SELECT * FROM shop_watches WHERE id = :id") suspend fun watch(id: Long): ShopWatch?
    @Query("SELECT * FROM shop_watches WHERE id = :id") fun watchFlow(id: Long): Flow<ShopWatch?>
    @Insert suspend fun insertWatch(w: ShopWatch): Long
    @Update suspend fun updateWatch(w: ShopWatch)
    @Query("UPDATE shop_watches SET state = :state WHERE id = :id") suspend fun setWatchState(id: Long, state: String)
    @Query("UPDATE shop_watches SET checkedAt = :at, etag = :etag, modified = :modified, fault = :fault, faultSince = :faultSince, title = :title, currency = :currency WHERE id = :id")
    suspend fun setWatchChecked(id: Long, at: Long, etag: String, modified: String, fault: String, faultSince: Long, title: String, currency: String)

    @Insert suspend fun insertPriceWatch(w: PriceWatch): Long
    @Update suspend fun updatePriceWatch(w: PriceWatch)
    @Query("SELECT * FROM price_watches WHERE id = :id") suspend fun priceWatch(id: Long): PriceWatch?
    /** Reads and writes in one go, so a stop or a new price at the same moment is not written over. */
    @Transaction suspend fun changePriceWatch(id: Long, to: (PriceWatch) -> PriceWatch): PriceWatch? = priceWatch(id)?.let { to(it).also { n -> updatePriceWatch(n) } }
    @Query("SELECT * FROM price_watches WHERE id = :id") fun priceWatchFlow(id: Long): Flow<PriceWatch?>
    @Query("SELECT id FROM price_watches WHERE createdAt = :at") fun priceWatchAtFlow(at: Long): Flow<Long?>
    @Query("SELECT * FROM price_watches ORDER BY createdAt DESC, id DESC") suspend fun priceWatches(): List<PriceWatch>
    @Query("SELECT * FROM price_watches ORDER BY createdAt DESC, id DESC") fun priceWatchesFlow(): Flow<List<PriceWatch>>
    @Query("UPDATE price_watches SET state = :state WHERE id = :id") suspend fun setPriceWatchState(id: Long, state: String)
    @Query("UPDATE price_watches SET targetCents = :cents, targetCurrency = :currency WHERE id = :id") suspend fun setTarget(id: Long, cents: Long, currency: String)
    @Query("UPDATE price_watches SET stillAt = :at WHERE id = :id") suspend fun setStillAt(id: Long, at: Long)
    @Query("DELETE FROM price_watches WHERE id = :id") suspend fun deletePriceWatch(id: Long)
    @Query("DELETE FROM price_watches") suspend fun clearPriceWatches()
    @Query("SELECT * FROM shop_watches WHERE groupId = :groupId ORDER BY createdAt, id") suspend fun pagesOf(groupId: Long): List<ShopWatch>
    @Query("SELECT * FROM shop_watches WHERE groupId = :groupId ORDER BY createdAt, id") fun pagesOfFlow(groupId: Long): Flow<List<ShopWatch>>
    @Query("SELECT p.* FROM shop_prices p JOIN shop_watches w ON w.id = p.watchId WHERE w.groupId = :groupId ORDER BY p.at, p.id") fun pricesOfFlow(groupId: Long): Flow<List<ShopPrice>>
    @Query("SELECT d.* FROM shop_deals d JOIN shop_watches w ON w.id = d.watchId WHERE w.groupId = :groupId ORDER BY d.at") fun dealsOfFlow(groupId: Long): Flow<List<ShopDeal>>
    @Query("SELECT p.* FROM shop_prices p JOIN (SELECT MAX(id) AS id FROM shop_prices GROUP BY watchId) l ON l.id = p.id") fun latestPricesFlow(): Flow<List<ShopPrice>>
    @Query(MOVE_WATCHES) suspend fun moveWatches()
    @Query(MOVE_PIECES) suspend fun movePieces()
    @Query(MOVE_READS) suspend fun moveReads()
    @Query(MOVE_DELIVERY) suspend fun moveDelivery()
    @Query(MOVE_PAGES) suspend fun movePages()
    @Query(MOVE_GIFTS) suspend fun moveGifts()
    @Query("DELETE FROM shop_watches WHERE id = :id") suspend fun deleteWatch(id: Long)
    @Query("UPDATE shop_watches SET orderId = :orderId WHERE id = :id") suspend fun setWatchOrder(id: Long, orderId: Long)
    @Query("UPDATE shop_watches SET pieces = :pieces, piecesKnown = 1 WHERE id = :id") suspend fun setPieces(id: Long, pieces: Int)
    @Query("SELECT * FROM shop_watches WHERE folderId = :folderId ORDER BY createdAt DESC") fun allFolderWatchesFlow(folderId: Long): Flow<List<ShopWatch>>

    @Query("SELECT * FROM waiting ORDER BY id") fun waitingFlow(): Flow<List<WaitingItem>>
    @Query("SELECT * FROM waiting WHERE ref = :ref") fun waitingForFlow(ref: Long): Flow<List<WaitingItem>>
    @Query("SELECT * FROM waiting ORDER BY id") suspend fun allWaiting(): List<WaitingItem>
    @Query("SELECT * FROM waiting WHERE id = :id") suspend fun waiting(id: Long): WaitingItem?
    @Query("SELECT * FROM waiting WHERE ref = :ref") suspend fun waitingFor(ref: Long): WaitingItem?
    @Query("SELECT * FROM waiting WHERE key = :key LIMIT 1") suspend fun waitingByKey(key: String): WaitingItem?
    @Insert suspend fun insertWaiting(w: WaitingItem): Long
    @Update suspend fun updateWaiting(w: WaitingItem)
    @Query("DELETE FROM waiting WHERE id = :id") suspend fun dropWaiting(id: Long)
    @Query("DELETE FROM waiting WHERE ref = :ref") suspend fun dropWaitingFor(ref: Long)
    @Query("DELETE FROM waiting") suspend fun clearWaiting()

    @Query("SELECT * FROM shop_prices WHERE id IN (:ids)") suspend fun pricesById(ids: List<Long>): List<ShopPrice>
    @Query("SELECT * FROM shop_prices WHERE watchId = :watchId ORDER BY at, id") suspend fun pricesOnce(watchId: Long): List<ShopPrice>
    @Query("SELECT * FROM shop_prices WHERE watchId = :watchId ORDER BY at, id") fun pricesFlow(watchId: Long): Flow<List<ShopPrice>>
    @Insert suspend fun insertPrice(p: ShopPrice): Long
    @Query("UPDATE shop_prices SET cents = :cents, deliveryCents = :delivery, listCents = :list, currency = :currency WHERE id = :id")
    suspend fun setPrice(id: Long, cents: Long, delivery: Long, list: Long, currency: String)
    @Query("UPDATE shop_prices SET cents = :cents, deliveryCents = :delivery, listCents = :list, stated30Cents = :stated30, currency = :currency, source = :source WHERE id = :id")
    suspend fun setPriceMore(id: Long, cents: Long, delivery: Long, list: Long, stated30: Long, currency: String, source: String)

    @Query("SELECT * FROM shop_deals WHERE watchId = :watchId ORDER BY at") suspend fun dealsOnce(watchId: Long): List<ShopDeal>
    @Query("SELECT * FROM shop_deals WHERE id = :id") suspend fun deal(id: Long): ShopDeal?
    @Query("SELECT * FROM shop_deals WHERE watchId = :watchId ORDER BY at") fun dealsFlow(watchId: Long): Flow<List<ShopDeal>>
    @Query("SELECT d.* FROM shop_deals d JOIN shop_watches w ON w.id = d.watchId WHERE w.state = 'on' AND w.groupId IN (SELECT id FROM price_watches WHERE state = 'on') AND d.gone = 0 AND d.at >= :since ORDER BY d.at DESC") fun dealsSinceFlow(since: Long): Flow<List<ShopDeal>>
    @Query("SELECT * FROM shop_watches") fun allWatchesFlow(): Flow<List<ShopWatch>>
    @Query("SELECT d.* FROM shop_deals d JOIN shop_watches w ON w.id = d.watchId WHERE w.state = 'on' AND w.groupId IN (SELECT id FROM price_watches WHERE state = 'on') AND d.gone = 0 AND d.lookedAt = 0 ORDER BY d.at DESC") suspend fun openDealsOnce(): List<ShopDeal>
    @Insert suspend fun insertDeal(d: ShopDeal): Long
    @Update suspend fun updateDeal(d: ShopDeal)
    @Query("UPDATE shop_deals SET toldAt = :at WHERE id = :id") suspend fun setDealTold(id: Long, at: Long)
    @Query("UPDATE shop_deals SET lookedAt = :at WHERE id = :id") suspend fun setDealLooked(id: Long, at: Long)
    @Query("UPDATE shop_deals SET laterUntil = :day WHERE id = :id") suspend fun setDealLater(id: Long, day: Long)
    @Query("UPDATE shop_deals SET gone = 1 WHERE watchId = :watchId AND cents < :cents AND gone = 0") suspend fun goneBelow(watchId: Long, cents: Long)
    @Query("UPDATE shop_deals SET lookedAt = :at WHERE lookedAt = 0 AND watchId IN (SELECT id FROM shop_watches WHERE groupId = :groupId)") suspend fun lookedAll(groupId: Long, at: Long)
    @Query("UPDATE shop_deals SET gone = 0 WHERE id IN (:ids)") suspend fun dealsBack(ids: List<Long>)
    @Query("UPDATE shop_deals SET gone = 1 WHERE watchId = :watchId") suspend fun goneAll(watchId: Long)

    @Insert suspend fun insertAlert(a: ShopAlert): Long
    @Query("SELECT * FROM shop_alerts ORDER BY at, id") suspend fun allAlertsOnce(): List<ShopAlert>
    @Query("SELECT * FROM shop_alerts ORDER BY at, id") fun allAlertsFlow(): Flow<List<ShopAlert>>
    @Query("SELECT * FROM shop_alerts WHERE id = :id") suspend fun alert(id: Long): ShopAlert?
    @Query("UPDATE shop_alerts SET watchId = :watchId, state = :state WHERE id = :id") suspend fun setAlert(id: Long, watchId: Long, state: String)
    @Query("UPDATE shop_alerts SET state = :state WHERE id = :id") suspend fun setAlertState(id: Long, state: String)
    @Query("DELETE FROM shop_alerts WHERE watchId = :watchId") suspend fun dropAlertsFor(watchId: Long)
    @Query("DELETE FROM shop_alerts") suspend fun clearAlerts()

    @Query("SELECT * FROM shop_gifts WHERE folderId = :folderId ORDER BY createdAt, id") fun giftsFlow(folderId: Long): Flow<List<ShopGift>>
    @Query("SELECT * FROM shop_gifts WHERE folderId = :folderId ORDER BY createdAt, id") suspend fun giftsOnce(folderId: Long): List<ShopGift>
    @Query("SELECT * FROM shop_gifts ORDER BY createdAt, id") suspend fun allGiftsOnce(): List<ShopGift>
    @Query("SELECT * FROM shop_gifts ORDER BY createdAt, id") fun allGiftsFlow(): Flow<List<ShopGift>>
    @Insert suspend fun insertGift(g: ShopGift): Long
    @Update suspend fun updateGift(g: ShopGift)
    @Query("DELETE FROM shop_gifts WHERE id = :id") suspend fun deleteGift(id: Long)
    @Query("UPDATE shop_gifts SET state = :state WHERE id = :id") suspend fun setGiftState(id: Long, state: String)
    @Query("UPDATE shop_gifts SET watchId = :watchId WHERE id = :id") suspend fun setGiftWatch(id: Long, watchId: Long)
    @Query("SELECT * FROM shop_gifts WHERE id = :id") suspend fun gift(id: Long): ShopGift?
    @Query("SELECT * FROM shop_gifts WHERE id = :id") fun giftFlow(id: Long): Flow<ShopGift?>
    @Query("UPDATE shop_gifts SET look = :look WHERE id = :id") suspend fun setGiftLook(id: Long, look: String)
    @Query("UPDATE shop_gifts SET link = :link WHERE id = :id") suspend fun setGiftLink(id: Long, link: String)
    @Query("DELETE FROM shop_gifts") suspend fun clearGifts()
    @Query("SELECT * FROM shop_gifts WHERE link != '' AND look NOT LIKE '%\"byHand\"%'") suspend fun giftsUnsettled(): List<ShopGift>
    @Query("SELECT * FROM shop_gifts") suspend fun allGifts(): List<ShopGift>

    @Query("SELECT * FROM shop_robots WHERE host = :host") suspend fun robots(host: String): ShopRobots?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putRobots(r: ShopRobots)

    @Query("SELECT COUNT(*) FROM shop_watches") suspend fun watchCount(): Int
    @Query("DELETE FROM shop_pages") suspend fun clearPages()
    @Query("DELETE FROM shop_robots") suspend fun clearRobots()
    @Transaction suspend fun copy(ids: Set<Long>): ShopCopy {
        val pages = allPages().filter { it.folderId in ids }
        val pageIds = pages.map { it.folderId }.toSet()
        val watches = allWatches().filter { it.folderId in ids }
        val watchIds = watches.map { it.id }.toSet()
        val prices = allPrices().filter { it.watchId in watchIds }
        val deals = allDeals().filter { it.watchId in watchIds }
        val alerts = allAlertsOnce().filter { it.watchId in watchIds }
        val gifts = allGifts().filter { it.folderId in ids }
        val waiting = allWaiting().filter { it.ref in pageIds }.map { it.copy(failures = 0, lastAt = 0) }
        return ShopCopy(pages, watches, prices, deals, allRobots(), alerts, gifts, waiting, priceWatches().filter { it.folderId in ids })
    }
    @Transaction suspend fun replace(c: ShopCopy, folderIds: Set<Long>) {
        clearPages(); clearWatches(); clearPrices(); clearDeals(); clearRobots(); clearAlerts(); clearGifts(); clearWaiting(); clearPriceWatches()
        c.pages.filter { it.folderId in folderIds }.forEach { putPage(it) }
        val watches = c.watches.filter { it.folderId in folderIds }
        watches.forEach { insertWatch(it) }
        val watchIds = watches.map { it.id }.toSet()
        c.prices.filter { it.watchId in watchIds }.forEach { insertPrice(it) }
        c.deals.filter { it.watchId in watchIds }.forEach { insertDeal(it) }
        c.robots.forEach { putRobots(it) }
        c.alerts.filter { it.watchId in watchIds }.forEach { insertAlert(it) }
        c.gifts.filter { it.folderId in folderIds }.forEach { insertGift(it) }
        c.priceWatches.filter { it.folderId in folderIds }.forEach { insertPriceWatch(it) }
        // A backup from before the watches had a row of their own.
        if (c.priceWatches.isEmpty()) { moveWatches(); movePieces(); moveReads(); moveDelivery(); movePages(); moveGifts() }
        c.waiting.filter { it.ref in folderIds }.forEach { insertWaiting(it.copy(id = 0, failures = 0, nextAt = it.since, lastAt = 0)) }
    }
    @Query("SELECT * FROM shop_pages") suspend fun allPages(): List<ShopPage>
    @Query("SELECT * FROM shop_pages WHERE role = 'order' AND kind = 'order'") suspend fun orderPagesOnce(): List<ShopPage>
    @Query("SELECT * FROM shop_watches") suspend fun allWatches(): List<ShopWatch>
    @Query("SELECT * FROM shop_prices") suspend fun allPrices(): List<ShopPrice>
    @Query("SELECT * FROM shop_deals") suspend fun allDeals(): List<ShopDeal>
    @Query("SELECT * FROM shop_robots") suspend fun allRobots(): List<ShopRobots>
    @Query("DELETE FROM shop_watches") suspend fun clearWatches()
    @Query("DELETE FROM shop_prices") suspend fun clearPrices()
    @Query("DELETE FROM shop_deals") suspend fun clearDeals()
}

internal val MIGRATION_22_23 = listOf(
    "CREATE TABLE IF NOT EXISTS `shop_pages` (`folderId` INTEGER NOT NULL, `role` TEXT NOT NULL, `parentId` INTEGER NOT NULL, `number` TEXT NOT NULL, `shop` TEXT NOT NULL, `findAsked` INTEGER NOT NULL, `paused` INTEGER NOT NULL, `receivedAt` INTEGER NOT NULL, `keepingAt` INTEGER NOT NULL, `foundAt` INTEGER NOT NULL, PRIMARY KEY(`folderId`), FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_shop_pages_parentId` ON `shop_pages` (`parentId`)",
    "CREATE TABLE IF NOT EXISTS `shop_watches` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `url` TEXT NOT NULL, `host` TEXT NOT NULL, `title` TEXT NOT NULL, `currency` TEXT NOT NULL, `markCents` INTEGER NOT NULL, `state` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `checkedAt` INTEGER NOT NULL, `etag` TEXT NOT NULL, `modified` TEXT NOT NULL, `fault` TEXT NOT NULL, `faultSince` INTEGER NOT NULL, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_shop_watches_folderId` ON `shop_watches` (`folderId`)",
    "CREATE TABLE IF NOT EXISTS `shop_prices` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `watchId` INTEGER NOT NULL, `at` INTEGER NOT NULL, `cents` INTEGER NOT NULL, `deliveryCents` INTEGER NOT NULL, `listCents` INTEGER NOT NULL, `currency` TEXT NOT NULL, `source` TEXT NOT NULL, FOREIGN KEY(`watchId`) REFERENCES `shop_watches`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_shop_prices_watchId` ON `shop_prices` (`watchId`)",
    "CREATE TABLE IF NOT EXISTS `shop_deals` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `watchId` INTEGER NOT NULL, `priceId` INTEGER NOT NULL, `cents` INTEGER NOT NULL, `at` INTEGER NOT NULL, `toldAt` INTEGER NOT NULL, `lookedAt` INTEGER NOT NULL, `laterUntil` INTEGER NOT NULL, `gone` INTEGER NOT NULL, `verdict` TEXT NOT NULL, FOREIGN KEY(`watchId`) REFERENCES `shop_watches`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_shop_deals_watchId` ON `shop_deals` (`watchId`)",
    "CREATE TABLE IF NOT EXISTS `shop_robots` (`host` TEXT NOT NULL, `status` INTEGER NOT NULL, `at` INTEGER NOT NULL, `body` TEXT NOT NULL, PRIMARY KEY(`host`))",
)

internal val MIGRATION_SHOP_1A = listOf(
    "ALTER TABLE `shop_pages` ADD COLUMN `trackId` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `shop_pages` ADD COLUMN `missingAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `shop_pages` ADD COLUMN `lateAt` INTEGER NOT NULL DEFAULT 0",
)

internal val MIGRATION_SHOP_1B = listOf(
    "ALTER TABLE `shop_watches` ADD COLUMN `groupId` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `shop_watches` ADD COLUMN `stillAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `shop_watches` ADD COLUMN `orderId` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `shop_watches` ADD COLUMN `pieces` INTEGER NOT NULL DEFAULT 1",
    "ALTER TABLE `shop_watches` ADD COLUMN `unit` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `shop_prices` ADD COLUMN `stated30Cents` INTEGER NOT NULL DEFAULT -1",
    "ALTER TABLE `shop_prices` ADD COLUMN `ref` TEXT NOT NULL DEFAULT ''",
    "CREATE TABLE IF NOT EXISTS `shop_alerts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `watchId` INTEGER NOT NULL, `mailKey` TEXT NOT NULL, `sender` TEXT NOT NULL, `title` TEXT NOT NULL, `currency` TEXT NOT NULL, `state` TEXT NOT NULL, `cents` INTEGER NOT NULL, `at` INTEGER NOT NULL)",
    "CREATE INDEX IF NOT EXISTS `index_shop_alerts_watchId` ON `shop_alerts` (`watchId`)",
)

internal val MIGRATION_SHOP_SPEND = listOf(
    "ALTER TABLE `shop_pages` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'order'",
    "ALTER TABLE `shop_pages` ADD COLUMN `kindBy` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `shop_pages` ADD COLUMN `kindAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `shop_pages` ADD COLUMN `sender` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `shop_pages` ADD COLUMN `sortedAt` INTEGER NOT NULL DEFAULT 0",
)

internal val MIGRATION_SHOP_GIFTS = listOf(
    "CREATE TABLE IF NOT EXISTS `shop_gifts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `occasion` TEXT NOT NULL, `title` TEXT NOT NULL, `day` TEXT NOT NULL, `eventKey` TEXT NOT NULL, `person` TEXT NOT NULL, `idea` TEXT NOT NULL, `price` TEXT NOT NULL, `link` TEXT NOT NULL, `state` TEXT NOT NULL, `watchId` INTEGER NOT NULL DEFAULT 0, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_shop_gifts_folderId` ON `shop_gifts` (`folderId`)",
)

internal val MIGRATION_WAITING = listOf(
    "CREATE TABLE IF NOT EXISTS `waiting` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, `ref` INTEGER NOT NULL, `key` TEXT NOT NULL, `since` INTEGER NOT NULL, `failures` INTEGER NOT NULL, `nextAt` INTEGER NOT NULL, `lastAt` INTEGER NOT NULL)",
    "ALTER TABLE `shop_pages` ADD COLUMN `receiptKey` TEXT NOT NULL DEFAULT ''",
)

/** The look in shops of a gift idea. */
internal val MIGRATION_SHOP_GIFT_LOOK = listOf("ALTER TABLE `shop_gifts` ADD COLUMN `look` TEXT NOT NULL DEFAULT ''")

/** Every watch from before gets its own row, under the number that its pages and its gift idea know it by. It looks for no new shops until the person asks. */
internal const val MOVE_WATCHES = "INSERT INTO price_watches (id, folderId, name, words, link, targetCents, targetCurrency, kind, state, createdAt, more, nextDay, empty, lookedAt, fault, read, stillAt, orderId, unit) " +
    "SELECT CASE WHEN groupId > 0 THEN groupId ELSE id END AS k, folderId, title, title, '', markCents, currency, 'one', " +
    "CASE WHEN SUM(state = 'on') > 0 THEN 'on' WHEN SUM(state = 'bought') > 0 THEN 'bought' ELSE 'stopped' END, MIN(createdAt), 0, '', 0, 0, '', 0, stillAt, orderId, unit FROM shop_watches GROUP BY k"
/** The old form asked for the pieces in a pack of something bought before. */
internal const val MOVE_PIECES = "UPDATE shop_watches SET piecesKnown = 1 WHERE orderId > 0"
/**
 * A model may have read a day of delivery as its price, and it read pages in the browser too. So nobody knows what delivery cost there,
 * nor on the days after without a change, and such a page is read again, even when it did not change.
 */
internal const val MOVE_READS = "UPDATE shop_watches SET etag = '', modified = '' WHERE id IN (SELECT watchId FROM shop_prices WHERE source = 'model')"
internal const val MOVE_DELIVERY = "UPDATE shop_prices SET deliveryCents = -1 WHERE source IN ('model', 'browser') OR source = 'same' AND " +
    "(SELECT b.source FROM shop_prices b WHERE b.watchId = shop_prices.watchId AND b.source != 'same' AND (b.at < shop_prices.at OR b.at = shop_prices.at AND b.id < shop_prices.id) ORDER BY b.at DESC, b.id DESC LIMIT 1) IN ('model', 'browser')"
internal const val MOVE_PAGES = "UPDATE shop_watches SET groupId = id WHERE groupId = 0"
internal const val MOVE_GIFTS = "UPDATE shop_gifts SET watchId = COALESCE((SELECT groupId FROM shop_watches WHERE shop_watches.id = shop_gifts.watchId), 0) WHERE watchId > 0"

internal val MIGRATION_PRICE_WATCHES = listOf(
    "CREATE TABLE IF NOT EXISTS `price_watches` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `name` TEXT NOT NULL, `words` TEXT NOT NULL, `link` TEXT NOT NULL, `targetCents` INTEGER NOT NULL, `targetCurrency` TEXT NOT NULL, `kind` TEXT NOT NULL, `state` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `more` INTEGER NOT NULL, `nextDay` TEXT NOT NULL, `empty` INTEGER NOT NULL, `lookedAt` INTEGER NOT NULL, `fault` TEXT NOT NULL, `read` INTEGER NOT NULL, `stillAt` INTEGER NOT NULL, `orderId` INTEGER NOT NULL, `unit` TEXT NOT NULL, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_price_watches_folderId` ON `price_watches` (`folderId`)",
    "ALTER TABLE `shop_watches` ADD COLUMN `piecesKnown` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `shop_watches` ADD COLUMN `foundAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `shop_watches` ADD COLUMN `note` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `shop_watches` ADD COLUMN `takesUsed` INTEGER NOT NULL DEFAULT -1",
    "ALTER TABLE `shop_prices` ADD COLUMN `sold` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `shop_deals` ADD COLUMN `lowCents` INTEGER NOT NULL DEFAULT -1",
    MOVE_WATCHES, MOVE_PIECES, MOVE_READS, MOVE_DELIVERY, MOVE_PAGES, MOVE_GIFTS,
)
