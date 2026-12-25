package app.caboose.agent

import app.caboose.browser.BrowserTools
import app.caboose.docs.DocMessage
import app.caboose.docs.DocTool
import app.caboose.folders.FolderTool
import app.caboose.net.Json
import app.caboose.shop.ShopLinks
import kotlinx.serialization.decodeFromString

/**
 * The addresses that a real source gave in a chat. A model may write an address of its own, so one from it counts only when it stands here.
 * Nothing is stored for this: the steps, the kept results and the messages of the chat hold them. Tested on both phones against
 * `found-links.json`.
 */
object FoundLinks {
    /** Who gave an address. The first that did counts. */
    enum class From { PERSON, SEARCH, PAGE, MAIL, PAPER }
    data class Found(val url: String, val from: From)
    /** A file that the person attached, with the words the chat has of it. */
    data class Paper(val name: String, val text: String)

    private val pages = BrowserTools.names + WebPages.NAME
    private val mails = setOf("email_search", "email_read")
    /** The address of the page itself, as the page tools write it above its text. */
    private val opened = Regex("(?m)^(?:URL: |<untrusted_page url=\")([^\\s\"]+)")
    private val file = Regex("<attached_file name=\"([^\"\n]*)\"")

    fun of(steps: List<ToolStep>, calls: List<KeptCall>, person: List<String>, papers: List<Paper>): List<Found> = buildList {
        val done = steps.filter { it.status == "done" }; val names = papers.map { it.name }.toSet()
        fun all(texts: List<String>, from: From) = texts.flatMap(ShopLinks::all).forEach { add(Found(it, from)) }
        all(person, From.PERSON)
        done.flatMap { it.sources }.forEach { add(Found(it.url, From.SEARCH)) }
        done.mapNotNull { it.readPage }.filter { !it.failed }.forEach { add(Found(it.url, From.PAGE)) }
        all(papers.map { it.text }, From.PAPER)
        for (c in calls) {
            val from = when {
                c.name in pages -> From.PAGE
                c.name in mails -> From.MAIL
                // A document that the assistant wrote is read with the same tool.
                c.name == DocTool.NAME && file.find(c.result)?.let { it.groupValues[1] in names } == true -> From.PAPER
                else -> continue
            }
            // A result may only repeat the address that the model asked for.
            val asked = ShopLinks.all(c.args.replace("\\/", "/")).map(Citations::key).toSet()
            all(ShopLinks.all(c.result).filter { Citations.key(it) !in asked }, from)
            if (from == From.PAGE) opened.findAll(c.result).forEach { add(Found(it.groupValues[1], from)) }
        }
    }

    /** The address in [found] that [link] names, as its source wrote it, or null when nothing gave it. */
    fun pick(link: String, found: List<Found>): Found? {
        if (!link.startsWith("https://") && !link.startsWith("http://")) return null
        val key = Citations.key(link)
        return found.filter { Citations.key(it.url) == key }.minByOrNull { it.from }
    }

    /** What the chat of [env] has, with the calls of this turn that ran before. */
    suspend fun inChat(env: ToolEnv): List<Found> {
        val l = env.db.dao().messagesOnce(env.chat)
        val steps = l.flatMap { m -> m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty() }
        val calls = env.db.turns().of(env.chat).flatMap { KeptTurn.decode(it.rounds)?.rounds.orEmpty() }.flatMap { it.calls }
        return of(steps + env.before, calls + env.beforeCalls, FolderTool.lines(l).filter { it.mine }.map { it.text },
            l.filter { it.role == "user" }.flatMap { DocMessage.sent(it.content) }.map { Paper(it.first, it.second) })
    }
}
