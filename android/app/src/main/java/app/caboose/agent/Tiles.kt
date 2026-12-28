package app.caboose.agent

import app.caboose.data.Message
import app.caboose.net.Json
import app.caboose.net.RhModel
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** One picture of a request for several. state: making | ready | failed | deleted. */
@Serializable
data class Tile(val state: String = MAKING, val path: String = "", val why: String = "", val seed: Long? = null) {
    companion object { const val MAKING = "making"; const val READY = "ready"; const val FAILED = "failed"; const val DELETED = "deleted" }
}

/** What to draw. With a [source] it is an edit of that picture, [with] others that are only used for it, and [made] holds the instruction. */
data class Redraw(val prompt: String, val model: String, val n: Int, val made: Made = Made(), val source: Source? = null, val with: List<Source> = emptyList())

/**
 * Several takes of one prompt, kept in `Message.tiles` of one image message. Each take is its own request for one
 * image, so a take arrives when it is done, can fail alone and can be retried alone, on any image model.
 */
object Tiles {
    const val MAX = 4

    fun start(n: Int) = List(n.coerceIn(1, MAX)) { Tile() }
    fun encode(t: List<Tile>): String = Json.encodeToString(t)
    fun decode(s: String?): List<Tile> = s?.let { runCatching { Json.decodeFromString<List<Tile>>(it) }.getOrNull() }.orEmpty()
    /** False for a list this version cannot read, so nothing may be concluded from it. */
    fun readable(s: String?): Boolean = s.isNullOrBlank() || runCatching { Json.decodeFromString<List<Tile>>(s) }.isSuccess
    fun paths(s: String?): List<String> = decode(s).filter { it.state == Tile.READY && it.path.isNotBlank() }.map { it.path }

    /** A take still marked as being made when nothing is making it was cut off, by Stop or by the app closing. */
    fun settle(t: List<Tile>): List<Tile> = t.map { if (it.state == Tile.MAKING) Tile(Tile.FAILED, why = "Stopped.", seed = it.seed) else it }

    /** The reason to show when not one take arrived, or null when at least one did. */
    fun failure(t: List<Tile>): String? = if (t.isNotEmpty() && t.all { it.state == Tile.FAILED }) t.first().why.ifBlank { "Could not draw that." } else null

    /** The same prompt, model and number. A model the server no longer lists gives way to [current]. Null for anything but a drawn image. */
    fun again(m: Message, models: List<RhModel>, current: String): Redraw? {
        if (m.role != "assistant" || m.kind != "image" || m.content.isBlank()) return null
        val model = m.model?.takeIf { id -> models.isEmpty() || models.any { it.id == id } } ?: current
        // A new seed, or it would be the same picture. How it was made and from what still holds.
        return Redraw(m.content, model, decode(m.tiles).size.coerceIn(1, MAX), (ImageChange.decode(m.made) ?: Made()).copy(seed = null, unsure = false))
    }

    fun label(i: Int, n: Int) = "MAKING ${i + 1} OF $n"
    fun spoken(n: Int) = if (n == 1) "1 image" else "$n images"

    /** Marks a prompt sent with Make a picture, so Try again draws the same number again instead of asking the chat model. */
    fun ref(n: Int) = "mode:image:$n"
    fun countOf(ref: String?): Int? = ref?.takeIf { it.startsWith("mode:image:") }?.removePrefix("mode:image:")?.substringBefore(':')?.toIntOrNull()?.coerceIn(1, MAX)
}
