package app.caboose.audio

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Reads a text of any length aloud, in parts the speech model can take. */
object ReadAloud {
    /** Speech for a part is made in one request, so a shorter one is heard sooner. */
    const val PART = 1_500

    fun plain(text: String): String = text.replace(Regex("[*`#>]"), "").trim()

    /** Cuts at the last paragraph, sentence or word that fits. Nothing is left out. */
    fun parts(text: String, max: Int = PART): List<String> {
        val out = mutableListOf<String>()
        var rest = text.trim()
        while (rest.length > max) {
            val head = rest.substring(0, max)
            val at = listOf(head.lastIndexOf("\n\n"), Regex("[.!?…][\"')\\]]*\\s").findAll(head).lastOrNull()?.range?.last ?: -1).firstOrNull { it >= max / 3 }
                ?: head.lastIndexOfAny(charArrayOf(' ', '\n')).takeIf { it > 0 } ?: -1
            // A run with no space in it is cut where it is, but never through a surrogate pair.
            val cut = if (at > 0) at + 1 else if (head.last().isHighSurrogate()) max - 1 else max
            out += rest.substring(0, cut).trim(); rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out.filter { it.isNotEmpty() }
    }

    /** Makes the next part while one plays, so there is no gap. Cancelling stops both. */
    suspend fun <T> run(parts: List<String>, make: suspend (String) -> T, play: suspend (T) -> Unit) = coroutineScope {
        var next = parts.firstOrNull()?.let { async { make(it) } }
        parts.indices.forEach { i ->
            val now = next!!.await()
            next = parts.getOrNull(i + 1)?.let { async { make(it) } }
            play(now)
        }
    }
}
