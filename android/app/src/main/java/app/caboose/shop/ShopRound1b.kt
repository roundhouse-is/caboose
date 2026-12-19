package app.caboose.shop

import kotlinx.serialization.json.*

/** Pure rules for round 1b of Your shopping. */
object PageRead {
    data class Result(
        val title: String = "", val cents: Long = -1, val currency: String = "EUR",
        val deliveryCents: Long = -1, val listCents: Long = -1, val stated30Cents: Long = -1,
        val stated30Words: String = "", val pieces: Int = 0, val unit: String = "", val dropped: List<String> = emptyList(),
    )
    fun accept(text: String, answer: JsonObject): Result = Result()
}

object AlertRead {
    data class Result(val product: String = "", val cents: Long = -1, val currency: String = "EUR", val shop: String = "", val link: String = "", val dropped: List<String> = emptyList())
    fun accept(text: String, answer: JsonObject): Result = Result()
}

object AlertMatch {
    data class Watch(val id: String, val title: String, val url: String)
    data class Remembered(val sender: String, val title: String, val state: String, val watchId: String = "")
    data class Result(val state: String = "none", val watchId: String = "", val reason: String = "")
    fun of(read: AlertRead.Result, sender: String, subject: String, watches: List<Watch>, remembered: List<Remembered>, modelWatchId: String = "", modelScore: Double = 0.0): Result = Result()
}

object ListingRead {
    data class Seller(val kind: String = "", val since: String = "", val ratings: String = "", val sold: String = "")
    data class Pay(val way: String, val words: String)
    data class Fields(
        val title: String = "", val priceCents: Long = -1, val currency: String = "EUR", val seller: Seller = Seller(),
        val place: String = "", val ship: String = "", val pay: List<Pay> = emptyList(), val returns: String = "", val dropped: List<String> = emptyList(),
    )
    fun accept(text: String, answer: JsonObject): Fields = Fields()
}

object ListingCheck {
    data class Line(val level: String, val text: String)
    data class Result(val lines: List<Line> = emptyList())
    const val SAFE = "Collect it, see it work and pay then. Or pay inside the marketplace with its protection. Never pay from a link sent in a message."
    fun of(fields: ListingRead.Fields, today: String, knownCents: Long, marketplace: Boolean): Result = Result()
}

object Closed {
    fun isClosed(host: String): Boolean = false
}

object WatchStill {
    data class Watch(val id: String, val groupId: String = "", val title: String, val createdAt: String, val stillAt: String = "", val state: String = "on")
    data class Deal(val watchId: String, val at: String)
    data class Result(val row: Boolean = false, val watchId: String = "", val title: String = "", val why: String = "")
    fun of(watches: List<Watch>, deals: List<Deal>, today: String): Result = Result()
}
