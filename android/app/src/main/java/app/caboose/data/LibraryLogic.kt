package app.caboose.data

import app.caboose.agent.Tiles
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolStep
import app.caboose.docs.DocMessage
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

/** "Set an alarm, Used the browser, 2 images": what a chat did, from its stored tool steps and image messages. Blank when it did neither. */
fun rowSubtitle(steps: List<ToolStep>, images: Int): String {
    val did = steps.map { ToolNames.did(it.name) }.filter { it.isNotBlank() }.distinct()
    val more = if (did.size > 2) "${did.size - 2} more" else ""
    return (did.take(2) + more + (if (images > 0) "$images ${if (images == 1) "image" else "images"}" else "")).filter { it.isNotBlank() }.joinToString(", ")
}

/** One subtitle per chat that has any. */
fun subtitles(facts: List<MsgFacts>): Map<String, String> =
    facts.groupBy { it.conversationId }.mapValues { (_, rows) ->
        val steps = rows.flatMap { r -> r.toolJson?.let { runCatching { stepsJson.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty() }
        rowSubtitle(steps, rows.sumOf { if (it.kind != "image") 0 else if (it.tiles == null) 1 else Tiles.paths(it.tiles).size })
    }.filterValues { it.isNotBlank() }

/** An answer is unseen when it is newer than the last answer seen in that chat. */
fun isUnseenAnswer(answerId: Long?, seenId: Long?, floor: Long = 0L): Boolean = answerId != null && answerId > maxOf(seenId ?: 0L, floor)

/** The first non-blank line of an answer as a chat row shows it, without Markdown marks. */
fun answerLine(text: String): String {
    val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    return line.replace(Regex("[*`#>_]|(?m)^\\s*[-+]\\s+"), "").replace(Regex("\\s+"), " ").trim()
}

/** The line of [content] that has [query], for a search result. Null when no single line holds it. */
fun matchingLine(content: String, query: String): String? {
    val q = query.trim()
    if (q.isEmpty()) return null
    val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
    lines.firstOrNull { it.holds(q) }?.let { return answerLine(it) }
    val words = q.split(Regex("\\s+")).filter { it.isNotBlank() }
    return words.takeIf { it.size > 1 }?.let { terms ->
        lines.maxByOrNull { l -> terms.count { l.holds(it) } }?.takeIf { l -> terms.any { l.holds(it) } }?.let(::answerLine)
    }
}

/** The line to show of each chat, by chat. */
internal suspend fun matchingLines(hits: List<MessageHit>, query: String): Map<String, String> = sift(hits) { it.conversationId to matchingLine(it.content, query).orEmpty() }.toMap()

/** Where [query] or its words stand in [text], in order, for bolding in a search result. */
fun matchRanges(text: String, query: String): List<IntRange> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val folded = Folded.of(text)
    // A lone accent folds to nothing, which stands everywhere.
    fun all(needle: String) = Folded.of(needle).let { n -> if (n.words.isEmpty()) emptyList() else generateSequence(folded.find(n)) { folded.find(n, it.last + 1) }.toList() }
    val whole = all(q)
    if (whole.isNotEmpty()) return whole
    val found = q.split(Regex("\\s+")).filter { it.isNotBlank() }.flatMap(::all).sortedBy { it.first }
    val out = mutableListOf<IntRange>()
    for (r in found) if (out.isEmpty() || r.first > out.last().last) out += r
    return out
}

/** The chats used last, newest first. [used] records opens; [updatedAt] covers new answers in chats nobody opened. */
fun recentChats(convs: List<Conversation>, used: Map<String, Long>, limit: Int = 6): List<Conversation> =
    convs.sortedWith(compareByDescending<Conversation> { maxOf(it.updatedAt, used[it.id] ?: 0L) }.thenByDescending { it.id }).take(limit)

/** A generated image or a saved file, for the Files tab and for search. [path] is where it lives on this phone. */
data class MediaItem(val key: String, val path: String, val name: String, val mime: String, val size: Long, val createdAt: Long, val caption: String = "",
    /** The message it stands in. Blank and 0 for a file of an old backup, which belongs to no chat. */ val chat: String = "", val message: Long = 0,
    /** In words, where a file came from that is out of no chat. */ val from: String = "") {
    val isImage get() = mime.startsWith("image/")
    val isClip get() = mime.startsWith("audio/")
    /** The words of a file that was attached, as the app keeps them. */
    val isText get() = key.startsWith("d")
    val label get() = if (isImage) caption.ifBlank { if (from.isEmpty()) "Photo" else name } else name
}

/** The title of the clips that Live kept of its answers until it stopped doing so. They stay in their chats and are not listed under Files. */
const val LIVE_SOUND = "Spoken answers"

/** [folder] is where the words of attached files are. */
fun mediaItems(messages: List<Message>, files: List<StoredFile>, folder: String = "", sizeOf: (String) -> Long = { 0 }): List<MediaItem> =
    (messages.flatMap { m ->
        if (m.kind == "audio" && m.content == LIVE_SOUND && m.made == null) return@flatMap emptyList()
        if (m.kind == "audio") return@flatMap listOfNotNull(m.mediaPath?.takeIf { it.startsWith("/") }?.let { MediaItem("m${m.id}", it, m.content.lineSequence().first().take(60).ifBlank { "Clip" }, app.caboose.audio.AudioStore.mime(app.caboose.audio.AudioStore.sound(it).path), sizeOf(app.caboose.audio.AudioStore.sound(it).path), m.createdAt, m.content, m.conversationId, m.id) })
        (if (m.role == "user") DocMessage.refs(m.content).map { r -> "$folder/${r.id}".let { MediaItem("d${m.id}.${r.id}", it, r.name, "text/plain", sizeOf(it), m.createdAt, chat = m.conversationId, message = m.id) } } else emptyList()) +
        (if (m.kind != "image") emptyList() else listOfNotNull(m.mediaPath?.takeIf { it.startsWith("/") }) + Tiles.paths(m.tiles)).mapIndexed { i, p ->
            MediaItem(if (i == 0) "m${m.id}" else "m${m.id}.$i", p, p.substringAfterLast('/'), "image/*", sizeOf(p), m.createdAt, if (m.role == "user") "" else m.content, m.conversationId, m.id)
        }
    } + files.map { MediaItem("f${it.id}", it.path, it.name, it.mime, it.size, it.createdAt, from = it.source.takeUnless { s -> s == "saved" || s == "generated" }.orEmpty()) }).sortedByDescending { it.createdAt }

/** Headings by month, the newest first, once there are too many to see at a glance. One group without a heading before that. */
fun <T> byMonth(all: List<T>, many: Int = 12, at: (T) -> Long): List<Pair<String, List<T>>> {
    val l = all.sortedByDescending(at)
    val month = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.ENGLISH)
    return if (l.size <= many) listOf("" to l).filter { l.isNotEmpty() } else l.groupBy { month.format(java.util.Date(at(it))) }.toList()
}

data class SearchResults(val chats: List<Conversation>, val memories: List<Memory>, val media: List<MediaItem>) {
    val isEmpty get() = chats.isEmpty() && memories.isEmpty() && media.isEmpty()
}

/** Of [near], the nearest first, the few to show below what the words found. [all] are the keys there are, [found] those shown already. */
fun similar(near: List<String>, all: Collection<String>, found: Collection<String>): List<String> = near.filter { it in all && it !in found }.take(2)

/** 0 when [text] does not match. A match at the start of the text or of a word beats a match in the middle. */
internal fun matchScore(text: String, q: String): Int {
    val t = Folded.of(text); val n = Folded.of(q); val i = t.find(n)?.first ?: -1
    return when {
        i < 0 -> 0
        t.words == n.words -> 100
        i == 0 -> 40
        !text[i - 1].isLetterOrDigit() -> 30
        else -> 20
    }
}

/** The documents among [hits], those with the words in their name first, then the newest. */
fun searchDocuments(query: String, all: List<DocItem>, hits: List<DocHit>): List<Pair<DocItem, String>> {
    val q = query.trim(); val near = hits.associate { it.id to it.near }
    return all.filter { it.id in near }.map { it to (near[it.id].orEmpty().takeIf { _ -> matchScore(it.name, q) == 0 && matchScore(it.about, q) == 0 }?.let(::around)).orEmpty() }
        .sortedWith(compareByDescending<Pair<DocItem, String>> { matchScore(it.first.name, q) }.thenByDescending { it.first.updatedAt })
}
/** A piece from the middle of a text as one line of whole words, without signs of Markdown and the data of a chart. */
internal fun around(piece: String): String {
    val words = piece.replace(Regex("```chart.*?(```|$)", RegexOption.DOT_MATCHES_ALL), "").takeIf { "\": " !in it }.orEmpty()
    val l = words.replace(Regex("[*`#|_]|(?m)^\\s*[-+>]\\s"), "").replace(Regex("\\s+"), " ")
    return (l.substringAfter(' ', l).substringBeforeLast(' ')).trim().let { if (it.isEmpty()) "" else "…$it…" }
}

/**
 * One search over chats, memory and media. A chat ranks by its title first, then by a hit in its messages
 * ([messageHits], ids from the database); pinned items get a small lift; newer wins a tie.
 */
fun search(query: String, chats: List<Conversation>, messageHits: Set<String>, memories: List<Memory>, media: List<MediaItem>, folderNames: Map<String, String> = emptyMap()): SearchResults {
    val q = query.trim()
    if (q.length < 2) return SearchResults(chats, memories, media)
    val c = chats.map { it to (maxOf(matchScore(it.title, q) * 10, matchScore(folderNames[it.id].orEmpty(), q) * 8) + (if (it.id in messageHits) 5 else 0)).let { s -> if (s > 0) s + (if (it.pinned) 3 else 0) else 0 } }
        .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Conversation, Int>> { it.second }.thenByDescending { it.first.updatedAt }).map { it.first }
    val m = memories.map { it to matchScore(it.text, q).let { s -> if (s > 0 && it.pinned) s + 3 else s } }
        .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Memory, Int>> { it.second }.thenByDescending { it.first.createdAt }).map { it.first }
    val f = media.map { it to maxOf(matchScore(it.name, q), matchScore(it.caption, q) / 2) }
        .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<MediaItem, Int>> { it.second }.thenByDescending { it.first.createdAt }).map { it.first }
    return SearchResults(c, m, f)
}

/** The line under a file that says where it came from. The chat's title is left out when it only repeats the name or the line above it. */
fun libraryFrom(chat: String, name: String, about: String, whenText: String): String {
    fun same(a: String, b: String) = a.isNotBlank() && b.isNotBlank() && (a.contains(b, true) || b.contains(a, true))
    val c = chat.trim()
    return listOf(if (same(c, name.trim()) || same(c, about.trim())) "" else c, whenText).filter { it.isNotEmpty() }.joinToString(", ")
}

/** One result in the one search. [name] is its title, [line] the matching words in a chat or file, [folder] the folder a chat belongs to. */
data class FoundHit(
    val id: String,
    val name: String,
    val line: String = "",
    val folder: String = "",
    val at: Long = 0L,
    /** Inside a locked folder, so only its own name may match. */
    val locked: Boolean = false,
    val closed: Boolean = false,
    /** Found when others were on the screen already, so it goes below them. */
    val late: Boolean = false,
)

/** Everything one search looks through, before the groups are made. */
data class FoundHits(
    val folders: List<FoundHit> = emptyList(),
    /** Those of Your people who are not put away. The line has who is close to them. */
    val people: List<FoundHit> = emptyList(),
    val chats: List<FoundHit> = emptyList(),
    val files: List<FoundHit> = emptyList(),
    val memory: List<FoundHit> = emptyList(),
    val similar: List<FoundHit> = emptyList(),
)

/** A group of search results, in the order both apps show them. [rows] holds at most three; [count] is the whole number. */
data class FoundGroup(val key: String, val title: String, val rows: List<FoundHit>, val count: Int, val all: List<FoundHit> = rows)

/** The one search: Folders, Your people, Chats, Files, About me, More results, Similar. Three rows per group, then Show all. */
object Found {
    const val SHOWN = 3

    private fun Fold(string: String, query: String) = string.holds(query)

    fun groups(query: String, hits: FoundHits): List<FoundGroup> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        fun hit(h: FoundHit) = h.name.holds(q) || h.line.holds(q)
        val folders = hits.folders.filter { Fold(it.name, q) }.sortedBy { it.name.lowercase() }
        val people = hits.people.filter(::hit).sortedBy { it.name.lowercase() }
        fun first(h: FoundHit) = !h.late || Fold(h.name, q) || Fold(h.folder, q)
        // One that is there by its name keeps the line it has: another could be longer.
        val allChats = hits.chats.map { if (it.late && first(it)) it.copy(line = "") else it }.filter { !it.locked && (Fold(it.name, q) || Fold(it.line, q) || (it.folder.isNotBlank() && Fold(it.folder, q))) }
            .sortedWith(compareByDescending<FoundHit> { it.at }.thenBy { it.id })
        val allFiles = hits.files.filter { !it.locked && hit(it) }.sortedWith(compareByDescending<FoundHit> { it.at }.thenBy { it.id })
        val memory = hits.memory.filter { !it.locked && Fold(it.name, q) }.sortedWith(compareByDescending<FoundHit> { it.at }.thenBy { it.id })
        // Alone they are in their own place, as nothing stood there before them.
        val alone = folders.isEmpty() && people.isEmpty() && memory.isEmpty() && (allChats + allFiles).none(::first)
        val (chats, lateChats) = allChats.partition { alone || first(it) }
        val (files, lateFiles) = allFiles.partition { alone || first(it) }
        val similar = hits.similar
        fun group(key: String, label: String, all: List<FoundHit>, withCount: Boolean = true): FoundGroup? =
            all.takeIf { it.isNotEmpty() }?.let { FoundGroup(key, if (withCount) "$label \u00b7 ${it.size}" else label, it.take(SHOWN), it.size, it) }
        return listOfNotNull(
            group("folders", "Folders", folders),
            group("people", app.caboose.folders.People.NAME, people),
            group("chats", "Chats", chats),
            group("files", "Files", files),
            group("memory", "About me", memory),
            group("more", "More results", lateChats + lateFiles),
            group("similar", "Similar", similar, withCount = false),
        )
    }
}
