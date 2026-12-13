package app.caboose.data

import app.caboose.agent.Tiles
import app.caboose.agent.ToolStep
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.util.Calendar

/** Escapes % and _ so a typed search is matched literally by the LIKE in [ChatDao.searchConversationIds]. */
fun likeEscape(q: String) = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

/** The History group a chat sits under. Pinned chats come first, under their own heading. */
fun historyGroup(updatedAt: Long, pinned: Boolean, now: Long = System.currentTimeMillis()): String {
    if (pinned) return "Pinned"
    val n = Calendar.getInstance().apply { timeInMillis = now }; val c = Calendar.getInstance().apply { timeInMillis = updatedAt }
    return when {
        n.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR) && n.get(Calendar.YEAR) == c.get(Calendar.YEAR) -> "Today"
        now - updatedAt < 7 * 86_400_000L -> "This week"
        else -> "Earlier"
    }
}

private val stepsJson = Json { ignoreUnknownKeys = true }

/** "Web search, Calendar · 3 tools, 2 images": what a chat did, from its stored tool steps and image messages. Blank when it did neither. */
fun rowSubtitle(steps: List<ToolStep>, images: Int): String {
    val names = steps.map { it.name }.filter { it.isNotBlank() }.distinct()
    val shown = names.take(2).joinToString(", ") + if (names.size > 2) " +${names.size - 2}" else ""
    val counts = listOfNotNull(
        if (steps.isNotEmpty()) "${steps.size} ${if (steps.size == 1) "tool" else "tools"}" else null,
        if (images > 0) "$images ${if (images == 1) "image" else "images"}" else null,
    ).joinToString(", ")
    return listOf(shown, counts).filter { it.isNotBlank() }.joinToString(" · ")
}

/** One subtitle per chat that has any. */
fun subtitles(facts: List<MsgFacts>): Map<String, String> =
    facts.groupBy { it.conversationId }.mapValues { (_, rows) ->
        val steps = rows.flatMap { r -> r.toolJson?.let { runCatching { stepsJson.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty() }
        rowSubtitle(steps, rows.sumOf { if (it.kind != "image") 0 else if (it.tiles == null) 1 else Tiles.paths(it.tiles).size })
    }.filterValues { it.isNotBlank() }

/** A generated image or a saved file, for the Files tab and for search. [path] is where it lives on this phone. */
data class MediaItem(val key: String, val path: String, val name: String, val mime: String, val size: Long, val createdAt: Long, val caption: String = "") {
    val isImage get() = mime.startsWith("image/")
}

fun mediaItems(images: List<Message>, files: List<StoredFile>, sizeOf: (String) -> Long = { 0 }): List<MediaItem> =
    (images.flatMap { m ->
        (listOfNotNull(m.mediaPath) + Tiles.paths(m.tiles)).mapIndexed { i, p ->
            MediaItem(if (i == 0) "m${m.id}" else "m${m.id}.$i", p, p.substringAfterLast('/'), "image/*", sizeOf(p), m.createdAt, m.content)
        }
    } + files.map { MediaItem("f${it.id}", it.path, it.name, it.mime, it.size, it.createdAt) }).sortedByDescending { it.createdAt }

data class SearchResults(val chats: List<Conversation>, val memories: List<Memory>, val media: List<MediaItem>) {
    val isEmpty get() = chats.isEmpty() && memories.isEmpty() && media.isEmpty()
}

/** 0 when [text] does not match. A match at the start of the text or of a word beats a match in the middle. */
internal fun matchScore(text: String, q: String): Int {
    val i = text.indexOf(q, ignoreCase = true)
    return when {
        i < 0 -> 0
        text.equals(q, ignoreCase = true) -> 100
        i == 0 -> 40
        !text[i - 1].isLetterOrDigit() -> 30
        else -> 20
    }
}

/**
 * One search over chats, memory and media. A chat ranks by its title first, then by a hit in its messages
 * ([messageHits], ids from the database); pinned items get a small lift; newer wins a tie.
 */
fun search(query: String, chats: List<Conversation>, messageHits: Set<String>, memories: List<Memory>, media: List<MediaItem>): SearchResults {
    val q = query.trim()
    if (q.length < 2) return SearchResults(chats, memories, media)
    val c = chats.map { it to (matchScore(it.title, q) * 10 + (if (it.id in messageHits) 5 else 0)).let { s -> if (s > 0) s + (if (it.pinned) 3 else 0) else 0 } }
        .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Conversation, Int>> { it.second }.thenByDescending { it.first.updatedAt }).map { it.first }
    val m = memories.map { it to matchScore(it.text, q).let { s -> if (s > 0 && it.pinned) s + 3 else s } }
        .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Memory, Int>> { it.second }.thenByDescending { it.first.createdAt }).map { it.first }
    val f = media.map { it to maxOf(matchScore(it.name, q), matchScore(it.caption, q) / 2) }
        .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<MediaItem, Int>> { it.second }.thenByDescending { it.first.createdAt }).map { it.first }
    return SearchResults(c, m, f)
}
