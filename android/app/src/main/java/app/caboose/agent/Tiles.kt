package app.caboose.agent

import app.caboose.net.Json
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** One picture of a request for several. state: making | ready | failed. */
@Serializable
data class Tile(val state: String = MAKING, val path: String = "", val why: String = "") {
    companion object { const val MAKING = "making"; const val READY = "ready"; const val FAILED = "failed" }
}

/**
 * Several takes of one prompt, kept in `Message.tiles` of one image message. Each take is its own request for one
 * image, so a take arrives when it is done, can fail alone and can be retried alone, on any image model.
 */
object Tiles {
    const val MAX = 4

    fun start(n: Int) = List(n.coerceIn(1, MAX)) { Tile() }
    fun encode(t: List<Tile>): String = Json.encodeToString(t)
    fun decode(s: String?): List<Tile> = s?.let { runCatching { Json.decodeFromString<List<Tile>>(it) }.getOrNull() }.orEmpty()
    fun paths(s: String?): List<String> = decode(s).filter { it.state == Tile.READY && it.path.isNotBlank() }.map { it.path }

    /** A take still marked as being made when nothing is making it was cut off, by Stop or by the app closing. */
    fun settle(t: List<Tile>): List<Tile> = t.map { if (it.state == Tile.MAKING) Tile(Tile.FAILED, why = "Stopped.") else it }

    /** The reason to show when not one take arrived, or null when at least one did. */
    fun failure(t: List<Tile>): String? = if (t.isNotEmpty() && t.all { it.state == Tile.FAILED }) t.first().why.ifBlank { "Could not draw that." } else null

    fun label(i: Int, n: Int) = "MAKING ${i + 1} OF $n"
    fun cost(n: Int): String? = if (n > 1) "$n images. Costs about $n times as much as one." else null

    /** Marks a prompt sent in Image mode, so Try again draws the same number again instead of asking the chat model. */
    fun ref(n: Int) = "mode:image:$n"
    fun countOf(ref: String?): Int? = ref?.takeIf { it.startsWith("mode:image:") }?.removePrefix("mode:image:")?.toIntOrNull()?.coerceIn(1, MAX)
}
