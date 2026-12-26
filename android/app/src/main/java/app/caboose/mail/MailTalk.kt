package app.caboose.mail

import app.caboose.agent.StepText
import app.caboose.folders.Conversations
import java.time.Instant
import java.time.ZoneOffset

/** What a server calls its folder of all mail and its folder of sent mail, as LIST gave them. Null for one that it does not have. */
class MailPlaces(val all: String?, val sent: String?) {
    companion object {
        /** For a server that marks no folder as the sent one (RFC 6154): the names that mail programs give it. */
        private val names = setOf("sent", "sent mail", "sent messages", "sent items", "gesendet", "gesendete elemente", "gesendete objekte", "gesendete nachrichten")
        fun of(l: List<Folder>): MailPlaces {
            fun marked(flag: String) = l.firstOrNull { f -> f.flags.split(' ').any { it.equals(flag, true) } }?.name
            return MailPlaces(marked("\\All"), marked("\\Sent") ?: l.firstOrNull { it.name.substringAfterLast('/').removePrefix("INBOX.").lowercase() in names }?.name)
        }
    }
}

/** A mail with the folder it was found in: `inbox`, `sent` or `all`. [own] when the person wrote it. */
class Placed(val folder: String, val mail: Full, val own: Boolean)

/** A mail that was asked for, and the other mails of its conversation, the oldest first. */
class MailHit(val at: Placed, val talk: List<Placed> = emptyList())

/** What a look gave. [searched] are the folders the hits are from, [followed] those the conversations were looked for in, empty when that failed. Null where a mailbox cannot say. */
class Looked(val hits: List<MailHit>, val searched: Set<String>? = null, val followed: Set<String>? = null, /** No mail has all that was asked for, and these have some of the words, see [Wider]. */ val some: Boolean = false)

/** Where to look when a search finds nothing: [words] for all of the words in any place of the mail, then [some] for the mails with the most of [any]. */
class Wider(val words: String?, val any: List<String> = emptyList(), val some: String = "")

/** One open connection of a mailbox. */
interface MailRoom {
    val own: String
    /** Whether the mailbox has the folder `all` or `sent`. */
    fun has(folder: String): Boolean
    fun uids(folder: String, criteria: String): List<Long>
    fun fetch(folder: String, uids: List<Long>): List<Full>
    fun whole(folder: String, uid: Long): Full?
    /** Those of [uids] in all mail that the server itself knows as sent, from whatever address of the person. Empty where it cannot say. */
    fun sent(uids: List<Long>): Set<Long>
}

/**
 * Mails with their conversations, so that an answer the person wrote in any mail program is seen beside the mail it answers. See "Conversations"
 * in `docs/architecture/email.md`. The cases for both phones are in `mail-talk.json`.
 */
object MailTalk {
    /** So many mails of the conversations are fetched from one folder, the newest ones. */
    private const val MOST = 15
    /** So many mails with any of the words are read, to find those with the most of them. */
    private const val SOME = 25
    /** What one mail beside the asked one shows of its own words. */
    private const val EACH = 1_000
    private const val QUOTED = "[Quoted from an earlier email, not written in this one:]"
    private val id = Regex("<[^<>\\s]+>")

    /** Only a mail that came in has been checked by the server, so one with that check in the name of the person is not theirs. */
    fun placed(own: String, folder: String, m: Full) =
        Placed(folder, m, folder == "sent" || Providers.key(m.header.from) == Providers.key(own) && came(m))
    private fun came(m: Full) = m.parsed.header("authentication-results").isBlank()

    /** [l] of [folder], each with who wrote it. The server is asked only about an unchecked mail from an address that may be another one of the person. */
    private fun placed(r: MailRoom, folder: String, l: List<Full>): List<Placed> {
        val all = l.map { placed(r.own, folder, it) }; val open = if (folder == "all") all.filter { !it.own && came(it.mail) } else emptyList()
        if (open.isEmpty()) return all
        val sent = r.sent(open.map { it.mail.header.uid })
        return all.map { if (!it.own && it.mail.header.uid in sent) Placed(folder, it.mail, true) else it }
    }

    /** One of each mail. A list or a copy to oneself brings an own mail back into the inbox, and there the one of the sent folder counts. */
    private fun once(l: List<Placed>): List<Placed> { val own = l.filter { it.own }.associateBy(::key); return l.map { own[key(it)] ?: it }.distinctBy(::key) }

    /** [l] with the mails that came from another connected mailbox of the person, when the provider of this one found them to be from there. */
    fun mine(l: Looked, here: Linked, boxes: List<Linked>): Looked {
        val others = boxes.filter { it.id != here.id }.mapTo(HashSet()) { Providers.key(it.address) }; if (others.isEmpty()) return l
        fun of(p: Placed) = if (!p.own && Providers.key(p.mail.header.from) in others && Relay.proven(p.mail.parsed.trace, listOf(p.mail.header.domain), here.address, here.provider)) Placed(p.folder, p.mail, true) else p
        return Looked(l.hits.map { h -> MailHit(of(h.at), h.talk.map(::of)) }, l.searched, l.followed, l.some)
    }

    fun look(r: MailRoom, criteria: String, limit: Int, all: Boolean, wider: Wider? = null): Looked {
        val where = if (all && r.has("all")) listOf("all") else listOfNotNull("inbox", "sent".takeIf(r::has))
        fun hits(criteria: String, limit: Int) = once(where.flatMap { f -> placed(r, f, r.fetch(f, r.uids(f, criteria).takeLast(limit))) }.sortedByDescending { it.mail.header.dateMs }).take(limit)
        val hits = hits(criteria, limit).ifEmpty { wider?.words?.let { hits(it, limit) }.orEmpty() }
        if (hits.isNotEmpty() || wider == null || wider.any.isEmpty()) return follow(r, hits, where.toSet())
        val some = hits(wider.some, SOME); val most = some.maxOfOrNull { count(MailHit(it), wider.any) }
        return follow(r, some.filter { count(MailHit(it), wider.any) == most }.take(limit), where.toSet()).let { Looked(it.hits, it.searched, it.followed, some.isNotEmpty()) }
    }

    /** How many of [words] the found mail has, in its head or its text. */
    fun count(h: MailHit, words: List<String>): Int = h.at.mail.let { m -> "${m.header.from} ${m.parsed.header("from")} ${m.parsed.header("to")} ${m.header.subject} ${m.parsed.text}" }.let { t -> words.count { t.contains(it, true) } }

    fun read(r: MailRoom, folder: String, uid: Long): Looked? = r.whole(folder, uid)?.let { follow(r, placed(r, folder, listOf(it)), null) }

    /**
     * What the person wrote in the conversations of [ids], from all mail or else from sent mail, the newest ones. [known] are the ids of those that
     * need not come again. Empty for a mailbox that has neither folder.
     */
    fun answers(r: MailRoom, ids: List<String>, known: List<String>): List<Placed> {
        val folder = listOf("all", "sent").firstOrNull(r::has) ?: return emptyList(); val named = ids.filter { i -> id.matches(i) && i.all { it.code < 128 } }.ifEmpty { return emptyList() }
        val rest = known.filter { i -> i.all { it.code < 128 } }.joinToString("") { "NOT HEADER Message-ID ${ImapSearch.quote(it)} " }
        val talk = rest + ImapSearch.talk(named)
        val uids = (if (folder == "sent") r.uids(folder, talk) else (r.uids(folder, "FROM ${ImapSearch.quote(r.own)} $talk") + r.sent(r.uids(folder, talk))).distinct().sorted()).takeLast(MOST)
        return if (uids.isEmpty()) emptyList() else placed(r, folder, r.fetch(folder, uids).filter { !it.header.draft }).filter { it.own }
    }

    private fun key(p: Placed) = p.mail.header.messageId.trim().lowercase().ifEmpty { "${p.folder} ${p.mail.header.uid}" }

    private fun follow(r: MailRoom, seeds: List<Placed>, searched: Set<String>?): Looked {
        // The folder that is open already goes first.
        val where = if (r.has("all")) listOf("all") else listOfNotNull("sent".takeIf(r::has), "inbox")
        // What was found is worth more than nothing, so a fault here is said and not thrown.
        val found = try { others(r, seeds, where) } catch (e: Exception) { return Looked(seeds.map { MailHit(it) }, searched, emptySet()) }
        val shown = seeds.mapTo(HashSet(), ::key); val all = once(seeds + found)
        return Looked(seeds.map { s -> MailHit(s, talk(s, all).filter { shown.add(key(it)) }) }, searched, where.toSet())
    }

    private fun others(r: MailRoom, seeds: List<Placed>, where: List<String>): List<Placed> {
        val ids = seeds.flatMap { s -> ids(s.mail.header).let { listOfNotNull(it.firstOrNull(), it.lastOrNull()) } }.distinct()
        val subjects = seeds.filter { !it.own && !it.mail.header.listHeader }.map { s -> Conversations.subject(s.mail.header.subject) to s.mail.header.dateMs }
            .filter { it.first.length > 2 && it.second > 0 }.groupBy({ it.first }, { it.second }).map { (s, at) -> s to Instant.ofEpochMilli(at.min()).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1).toString() }
        return where.flatMap { f ->
            val words = if (f == "inbox") emptyList() else subjects
            if (ids.isEmpty() && words.isEmpty()) return@flatMap emptyList()
            fun ask(w: List<Pair<String, String>>) = r.uids(f, ImapSearch.talk(ids, w, if (f == "all") r.own else ""))
            // A server need not know the letters of a subject.
            val uids = try { ask(words) } catch (e: MailException) { if (e.fault != Fault.NoSearch || ids.isEmpty() || words.isEmpty()) throw e; ask(emptyList()) }
            val had = seeds.filter { it.folder == f }.mapTo(HashSet()) { it.mail.header.uid }
            uids.filter { it !in had }.takeLast(MOST).let { l -> if (l.isEmpty()) emptyList() else placed(r, f, r.fetch(f, l).filter { !it.header.draft }) }
        }
    }

    /** The ids a mail names, the first of its conversation first and its own last. */
    private fun ids(h: Header): List<String> = (id.findAll(h.references) + id.findAll(h.inReplyTo) + id.findAll(h.messageId)).map { it.value }.distinct().toList()

    /** The mails of [all] in the conversation of [seed], without it, the oldest first. */
    private fun talk(seed: Placed, all: List<Placed>): List<Placed> {
        val h = seed.mail.header; val subject = Conversations.subject(h.subject).lowercase()
        val from = setOf(Mime.domain(h.from), Mime.domain(Mime.firstAddress(seed.mail.parsed.header("reply-to")).second)) - ""
        // An answer whose program names no mail: a reply by its subject, to who wrote, and later.
        fun loose(p: Placed) = p.own && !seed.own && ids(p.mail.header).size < 2 && Conversations.replied(p.mail.header.subject) && Conversations.subject(p.mail.header.subject).lowercase() == subject &&
            p.mail.header.dateMs >= h.dateMs && from.any { "@$it" in p.mail.to.lowercase() }
        val known = ids(h).mapTo(HashSet()) { it.lowercase() }; val out = LinkedHashMap<String, Placed>()
        do {
            val more = all.filter { p -> key(p) !in out && key(p) != key(seed) && (ids(p.mail.header).any { it.lowercase() in known } || loose(p)) }
            more.forEach { p -> out[key(p)] = p; ids(p.mail.header).forEach { known += it.lowercase() } }
        } while (more.isNotEmpty())
        return out.values.sortedBy { it.mail.header.dateMs }
    }

    // ---- What the model reads ----

    /** The words of a mail, and set apart from them those that it repeats of [earlier] ones. */
    fun words(m: Full, earlier: List<Full> = emptyList()): String = MailBody.split(MailText.clean(m.parsed.text), earlier.map { MailText.clean(it.parsed.text) })
        .let { if (it.quoted.isEmpty()) it.own else "${it.own}\n\n$QUOTED\n${it.quoted}" }

    /** What a hit shows: around the words that were searched for, and marked when those stand only in what it repeats. */
    fun snippet(m: Full, asked: List<String>, most: Int): String {
        val s = MailBody.split(MailText.clean(m.parsed.text)); if (s.quoted.isEmpty()) return MailText.around(s.own, asked, most)
        fun has(t: String) = asked.any { it.isNotBlank() && t.contains(it.trim(), true) }
        return if (has(s.own) || !has(s.quoted)) MailText.around(s.own, asked, most) else MailText.around(s.own, emptyList(), most / 2) + "\n$QUOTED\n" + MailText.around(s.quoted, asked, most / 2)
    }

    /** What stands under the mails of [hits], for each of them in its order, as many of [wrap] as fit in [room], and how many are left out. The person's own go first, then the newest. */
    fun under(hits: List<MailHit>, room: Int, wrap: (Int, Placed, String) -> String): Pair<List<String>, List<Placed>> {
        val all = hits.flatMapIndexed { i, h -> h.talk.map { i to it } }.sortedWith(compareByDescending<Pair<Int, Placed>> { it.second.own }.thenByDescending { it.second.mail.header.dateMs })
        var left = room; val out = HashMap<Placed, String>(); val not = ArrayList<Placed>()
        for ((i, p) in all) {
            val own = MailBody.split(MailText.clean(p.mail.parsed.text), (hits[i].talk + hits[i].at).filter { it !== p && it.mail.header.dateMs <= p.mail.header.dateMs }.map { MailText.clean(it.mail.parsed.text) }).own
            val s = "\n" + wrap(i, p, if (own.length <= EACH) own else own.take(EACH).trimEnd() + "\n" + MailText.CUT)
            if (s.length <= left) { left -= s.length; out[p] = s } else not += p
        }
        return hits.map { h -> h.talk.mapNotNull { out[it] }.joinToString("") } to not
    }

    /** The folders of a search, so that "nothing found" is never more than was looked at. */
    fun where(searched: Set<String>): String = when {
        "all" in searched -> "Looked in all mail."
        "sent" in searched -> "Looked in the inbox and sent mail, not in other folders."
        else -> "Looked in the inbox only, not in sent mail or other folders."
    }

    private const val MARKS = "wrote=\"you\" is an email the user wrote, wrote=\"they\" one that others wrote. What an email offers or asks is agreed only when a later one says so."
    /** Above the hits of a search. */
    fun note(hits: List<MailHit>, followed: Boolean, left: List<Placed>): String = listOfNotNull(
        "Right under a hit stand the other emails of its conversation, oldest first.".takeIf { hits.any { it.talk.isNotEmpty() } },
        MARKS.takeIf { hits.any { it.talk.isNotEmpty() || it.at.own } },
        left(left).takeIf { left.isNotEmpty() }?.let { "$it email_read of the hit shows its conversation." },
        FAILED.takeIf { !followed },
    ).joinToString(" ")
    private const val FAILED = "The rest of the conversation could not be looked up, so the user may have answered."
    private fun left(l: List<Placed>) = "Not shown for lack of room: ${l.size} more, ${l.count { it.own }} of them by the user."

    /** Between a mail that was read and the others of its conversation, or in place of them. [only] is the mailbox that was looked in, when there are more. */
    fun others(hit: MailHit, followed: Set<String>, left: List<Placed>, only: String = ""): String = about(hit, followed, left) +
        if (only.isEmpty() || followed.isEmpty() || hit.at.own || hit.talk.any { it.own }) "" else " Only the mailbox $only was looked at, and the user may have answered from another one."
    private fun about(hit: MailHit, followed: Set<String>, left: List<Placed>): String = when {
        followed.isEmpty() -> FAILED
        hit.talk.isEmpty() -> "No other email of this conversation is in " + (if ("all" in followed) "all mail." else if ("sent" in followed) "the inbox or sent mail. Other folders were not looked at." else "the inbox. $NO_SENT")
        else -> listOfNotNull("The other emails of this conversation, oldest first. $MARKS", left(left).takeIf { left.isNotEmpty() }, NO_SENT.takeIf { "all" !in followed && "sent" !in followed }).joinToString(" ")
    }
    private const val NO_SENT = "Sent mail was not looked at, so the user may have answered."

    /** [s] as a line that a person does not read under a step. */
    fun line(s: String) = if (s.isEmpty()) "" else StepText.forModel(s)
}
