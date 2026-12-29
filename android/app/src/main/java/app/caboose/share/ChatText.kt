package app.caboose.share

import app.caboose.agent.AnswerTag
import app.caboose.agent.ChartData
import app.caboose.agent.Tiles
import app.caboose.agent.UiShow
import app.caboose.cards.CardsAside
import app.caboose.computer.ComputerAsServer
import app.caboose.data.Message
import app.caboose.documents.DocCard
import app.caboose.ui.Block
import app.caboose.ui.Quote
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline
import app.caboose.ui.shownUrl
import app.caboose.ui.splitDocs

/**
 * One thing that was said, as it leaves the app. [markdown] is false for what a person typed, which is never read as Markdown.
 * [model] names who answered. [pictures] are files on this phone.
 */
internal data class Said(val you: Boolean, val text: String, val quote: String = "", val model: String = "", val added: Boolean = false, val note: String = "", val pictures: List<String> = emptyList(), val markdown: Boolean = !you)

/** What an answer or a chat looks like outside the app: plain words, or Markdown. The rows of a card that the app drew go along as lines. Tool steps, other cards, notes to memory, faults and the content of attachments stay out. */
internal object ChatText {
    private fun count(n: Int, what: String) = if (n == 1) "1 $what" else "$n ${what}s"

    fun of(messages: List<Message>, look: CardsAside.Look = CardsAside.Look()): List<Said> = buildList {
        var photos = 0
        messages.forEachIndexed { i, m -> when {
            // A message with several photos is one row for each, and the last one carries the words.
            m.role == "user" && m.kind == "image" && m.content.isBlank() && messages.getOrNull(i + 1)?.role == "user" -> photos++
            m.role == "user" -> {
                val (typed, files) = splitDocs(m.content)
                val (quote, words) = Quote.split(typed)
                if (m.kind == "image") photos++
                val with = listOfNotNull(photos.takeIf { it > 0 }?.let { count(it, "photo") }, files.size.takeIf { it > 0 }?.let { count(it, "file") })
                add(Said(true, words.trim(), quote, note = if (with.isEmpty()) "" else "Sent with ${with.joinToString(" and ")}."))
                photos = 0
            }
            m.role == "assistant" && m.kind == "image" -> {
                val files = if (m.tiles != null) Tiles.paths(m.tiles) else listOfNotNull(m.mediaPath?.takeIf { it.startsWith("/") })
                if (files.isNotEmpty()) add(Said(false, "", model = m.model.orEmpty(), note = (if (files.size == 1) "Picture: " else "${files.size} pictures: ") + m.content.trim(), pictures = files))
            }
            m.role == "assistant" && m.kind == "text" && m.content.isNotBlank() -> add(answer(m, look))
            // Its text is not in the chat, so only the name goes along.
            m.kind == DocCard.KIND -> DocCard.of(m)?.let { c ->
                val note = "Document: " + c.name
                if (lastOrNull()?.you == false) last().let { set(lastIndex, it.copy(note = listOf(it.note, note).filter(String::isNotEmpty).joinToString(" "))) } else add(Said(false, "", note = note))
            }
            // A chart belongs to the answer above it. Outside the app it is its table.
            m.kind == "ui" -> ((UiShow.load(m.content) as? UiShow.Loaded.Shown)?.card as? UiShow.Chart)?.let { c ->
                val t = ChartData.markdown(c)
                if (lastOrNull()?.you == false) last().let { set(lastIndex, it.copy(text = (it.text + "\n\n" + t).trim())) } else add(Said(false, t))
            }
        } }
    }

    /** [m] with the rows of its cards under it. [md] is false where nothing reads Markdown. */
    fun words(m: Message, look: CardsAside.Look, md: Boolean = true): String =
        listOf(if (md) m.content.trim() else plain(m.content.trim()), CardsAside.lines(m, look).let { if (md) CardsAside.markdown(it) else it }).filter { it.isNotBlank() }.joinToString("\n\n")

    fun answer(m: Message, look: CardsAside.Look = CardsAside.Look()) = Said(false, words(m, look), model = listOf(m.model, AnswerTag.model(m.mediaPath)).firstOrNull { !it.isNullOrBlank() && !ComputerAsServer.row(it) }.orEmpty(), added = AnswerTag.added(m.mediaPath) != null)

    /** Who said it, for a heading. */
    fun who(s: Said): String = if (s.you) "You" else (if (s.added) "Another answer" else "Caboose") + if (s.model.isBlank()) "" else " (${s.model})"

    fun markdown(title: String, all: List<Said>): String = "# ${title.replace('\n', ' ')}\n\n" + all.joinToString("\n\n") { s ->
        listOf("**${who(s)}**", s.quote.takeIf { it.isNotEmpty() }?.lines()?.joinToString("\n") { "> $it" }.orEmpty(), s.text, s.note.takeIf { it.isNotEmpty() }?.let { "*${it.replace("*", "")}*" }.orEmpty())
            .filter { it.isNotBlank() }.joinToString("\n\n")
    } + "\n"

    fun plain(title: String, all: List<Said>): String = title + "\n\n" + all.joinToString("\n\n\n") { s ->
        listOf(who(s) + ":", s.quote.takeIf { it.isNotEmpty() }?.lines()?.joinToString("\n") { "> $it" }.orEmpty(), if (s.markdown) plain(s.text) else s.text, s.note).filter { it.isNotBlank() }.joinToString("\n")
    } + "\n"

    /** Markdown without its marks, for a message or a mail. Code keeps its lines, a table becomes one line for each row, and a link shows its address. */
    fun plain(md: String): String {
        val out = StringBuilder()
        var last: Block? = null
        for (b in parseBlocks(md)) {
            if (last != null) out.append(if (last is Block.Bullet && b is Block.Bullet) "\n" else "\n\n")
            when (b) {
                is Block.Code -> out.append(b.text)
                is Block.Heading -> out.append(line(b.text))
                is Block.Para -> out.append(line(b.text))
                is Block.Bullet -> out.append("  ".repeat(b.depth)).append(b.mark).append(' ').append(line(b.text))
                is Block.Quote -> out.append(b.text.lines().joinToString("\n") { "> " + line(it) })
                is Block.Table -> out.append((listOf(b.cols) + b.rows).joinToString("\n") { r -> r.joinToString(" | ") { line(it).replace('\n', ' ') } })
                is Block.Note -> out.append(b.mark).append(' ').append(line(b.text))
                is Block.Picture -> out.append(if (b.src.startsWith("http")) line("[${b.alt}](${b.src})") else line(b.alt))
                Block.Rule -> out.append("---")
            }
            last = b
        }
        return out.toString()
    }

    private fun line(s: String) = parseInline(s).fold(mutableListOf<Pair<String, String?>>()) { l, r ->
        // One link can be several pieces, such as a bold word in it.
        if (r.url != null && l.lastOrNull()?.second == r.url) l[l.lastIndex] = l.last().first + r.text to r.url else l += r.text to r.url
        l
    }.joinToString("") { (t, url) -> if (url == null) t else if (bare(t, url)) url else "$t ($url)" }

    /** A link that stands as its own address. */
    fun bare(text: String, url: String) = text == url || text == shownUrl(url)

    /**
     * The links of [texts] that hide their address behind words, once each, for the end of a page that nobody can tap. None when all of
     * them are pictures from the web, whose place in the text is a link already.
     */
    fun links(texts: List<String>): List<Pair<String, String>> {
        val all = texts.flatMap(::parseBlocks); val words = hidden(all.filter { it !is Block.Picture })
        return if (words.isEmpty()) emptyList() else hidden(all)
    }
    private fun hidden(all: List<Block>): List<Pair<String, String>> = all.flatMap { b ->
        when (b) {
            is Block.Heading -> listOf(b.text); is Block.Para -> listOf(b.text); is Block.Bullet -> listOf(b.text); is Block.Quote -> listOf(b.text)
            is Block.Table -> b.cols + b.rows.flatten()
            is Block.Note -> listOf(b.text); is Block.Picture -> listOf("[${b.alt.ifBlank { "Picture" }}](${b.src})")
            is Block.Code, Block.Rule -> emptyList()
        }
    }.flatMap { parseInline(it) }.mapNotNull { r -> r.url?.takeIf { !bare(r.text, it) }?.let { r.text to it } }.distinctBy { it.second }

    private val BAD = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+")
    /** A name every file system takes. It comes from the first heading of an answer, else from the chat, else it is [or]. */
    fun fileName(chat: String, answer: String? = null, or: String = "Caboose answer"): String {
        val head = answer?.let { a -> parseBlocks(a).firstOrNull { it is Block.Heading }?.let { h -> parseInline((h as Block.Heading).text).joinToString("") { it.text } } }
        val n = (head ?: chat.takeIf { it != "New chat" } ?: "").replace(BAD, " ").replace(Regex("\\s+"), " ").trim(' ', '.', '…')
        val short = n.codePoints().limit(60).collect({ StringBuilder() }, { b, c -> b.appendCodePoint(c) }, { a, b -> a.append(b) }).toString().trim(' ', '.')
        return short.ifBlank { or }
    }
}

/** How wide each column of a table is on paper, in points: as wide as its text where that fits, never narrower than its longest word. Null when it cannot fit. */
internal fun fitColumns(natural: List<Float>, least: List<Float>, room: Float): List<Float>? {
    if (natural.sum() <= room) return natural
    val min = natural.indices.map { minOf(natural[it], least[it]) }
    if (min.sum() > room) return null
    val want = natural.indices.map { natural[it] - min[it] }
    val share = (room - min.sum()) / want.sum()
    return min.indices.map { min[it] + want[it] * share }
}
