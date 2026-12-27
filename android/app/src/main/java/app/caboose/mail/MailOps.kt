package app.caboose.mail

import app.caboose.agent.StepText
import app.caboose.docs.DocTool
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

/** One message as a backend returns it: headers, the recipients line and the parsed text. */
class Full(val header: Header, val to: String, val parsed: Parsed, /** The files that can be opened, in the order of the mail. */ val files: List<MailFile> = emptyList())

/** The numbers of mails, each with the time it came. [inboxOnly] when the mailbox has no folder with all mails. */
class MailsFound(val mails: List<Pair<Long, Long>>, val inboxOnly: Boolean = false)

/** What one kept pass found, how far it got, and anything that stopped it after some steps finished. */
data class ReadResult(val mails: List<Full>, val cursor: ReadPlan.Cursor, val error: Throwable? = null, val timedOut: Boolean = false,
                      /** More mails fit than were asked for. */ val more: Boolean = false)

/** A live mailbox session. Blocking calls; the caller runs them off the main thread. */
interface MailBackend {
    /** The account's own address, lower case. */
    val own: String
    /** Newest first, at most [limit]. [folder] is `inbox`, `sent` or `all`. Text is cut short. */
    fun list(folder: String, criteria: String, limit: Int): List<Full>
    fun get(folder: String, uid: Long): Full?
    /** A search for a chat: the inbox and the sent mail, or with [all] all mail. Each hit has the rest of its conversation.
     * When nothing has the words where they were looked for, [wider] looks for them in any place of the mail. */
    fun look(criteria: String, limit: Int, all: Boolean, wider: Wider? = null): Looked = (if (all) "all" else "inbox").let { f -> Looked(list(f, criteria, limit).ifEmpty { wider?.words?.let { list(f, it, limit) }.orEmpty() }.map { MailHit(MailTalk.placed(own, f, it)) }) }
    /** One mail with the rest of its conversation. */
    fun talk(folder: String, uid: Long): Looked? = get(folder, uid)?.let { Looked(listOf(MailHit(MailTalk.placed(own, folder, it)))) }
    /** What the person wrote in the conversations of [ids], but the mails [known], see [MailTalk.answers]. */
    fun answers(ids: List<String>, known: List<String>): List<Placed> = emptyList()
    /** Saves the attachment that [pick] chooses from those of the message. What [pick] throws is the answer, and nothing is fetched. */
    fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile)
    fun saveDraft(raw: ByteArray)
    fun send(to: List<String>, raw: ByteArray)
    /** Stays the same for as long as no mail comes into all mail, sent ones included. Blank when the server cannot say. */
    fun mark(): String = ""
    /** Messages that name [messageId] in In-Reply-To or References. */
    fun replies(messageId: String): List<Header>
    /** What [criteria] finds in all mail and when each came, the newest first. The time is 0 where it was not asked for with [dates]. */
    fun found(criteria: String, dates: Boolean): MailsFound = MailsFound(list("all", criteria, 5_000).map { it.header.uid to it.header.dateMs }.sortedByDescending { it.first })
    /** Those of [found] with their header and the names of their files, without the text. */
    fun heads(uids: List<Long>): List<Full> = uids.mapNotNull { get("all", it) }
    /** Holds one connection for the calls of [get], [file], [found] and [heads] until [close], so that many mails are one sign-in. */
    fun keepOpen(): MailBackend = this
    fun close() {}
}

/**
 * Reads the matches in kept steps and calls [onStep] as each step finishes. A backend without a server reads through [list] once and keeps
 * its finished result; the live IMAP backend keeps one connection for the whole pass.
 */
fun MailBackend.collect(criteria: List<String>, limit: Int, cursor: ReadPlan.Cursor? = null, since: String = "",
                        plan: ReadPlan = ReadPlan(), readListHeaders: Boolean = false, onStep: (List<Full>, ReadPlan.Cursor) -> Unit = { _, _ -> }): ReadResult {
    if (this is ImapBackend) return runPass(criteria, limit, cursor, since, plan, readListHeaders, onStep)
    val lists = criteria.map { list("all", it, limit) }; val got = lists.flatten().sortedByDescending { it.header.dateMs }
    val start = ReadPlan.start(since, 0, got.map { it.header.uid })
    val done = ReadPlan.done(start, got.map { it.header.uid })
    if (got.isNotEmpty()) onStep(got, done)
    return ReadResult(got, done, more = lists.any { it.size >= limit })
}

class MailToolException(message: String) : Exception(message)

/** The six mail tools, free of Android so the rules around them can be tested. */
class MailOps(
    /** Every account on the phone, also one that cannot be used now. */
    private val accounts: () -> List<Linked>,
    private val secrets: MailSecrets = MailSecrets.shared,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Opens the mail app on a mailto address. Returns the second argument when it did, else what still has to happen. */
    private val openMailApp: suspend (String, String) -> String = { _, done -> done },
    private val judge: () -> Judge = { NoJudge },
    private val pause: suspend (Long) -> Unit = { delay(it) },
    /** Told of a code found, so the app can show it to the user. Not part of the tool result. */
    private val onCode: (CodeCard) -> Unit = {},
) {
    object NoJudge : Judge {
        override val hasDecision = false
        override val hasSmall = false
        override suspend fun decide(condition: String, wrapped: String): app.caboose.net.Scored = app.caboose.net.Scored.Missing
        override suspend fun small(condition: String, wrapped: String): app.caboose.net.Word? = null
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.bool(k: String) = this[k]?.jsonPrimitive?.let { it.booleanOrNull ?: (it.contentOrNull == "true") } ?: false
    private fun JsonObject.int(k: String, d: Int) = this[k]?.jsonPrimitive?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() } ?: d

    private fun view(id: MsgId, f: Full, body: String): MailView {
        val h = f.header
        return MailView(id.toString(), (if (h.fromName.isNotBlank()) h.fromName + " " else "") + "<" + h.from + ">", h.subject, if (h.dateMs > 0) java.time.Instant.ofEpochMilli(h.dateMs).toString() else "", body)
    }

    /** The mailbox named beside a result, only when there is another one it could be. */
    private fun tag(l: Linked, all: List<Linked>) = if (all.size > 1) l.address else ""

    /** Said with every result that does not cover all the accounts, so that "nothing found" is never more than was looked at. */
    private fun gaps(out: List<Linked>, missed: List<Pair<Linked, String>>): String =
        (out.map { "${it.name} (${it.trouble})" } + missed.map { "${it.first.name} (${it.second})" }).let { if (it.isEmpty()) "" else "Not searched: ${it.joinToString(", ")}.\n" }

    // ---- email.search ----

    data class SearchResult(val text: String, val found: Int, val gaps: String = "", val searched: List<String> = emptyList(), val card: app.caboose.cards.FactCard? = null)

    suspend fun search(a: JsonObject): String = searchResult(a).text

    /**
     * [room] is for the letters of the whole result: the hits go first, and then their conversations. With [loose] a search that finds nothing
     * looks once more for mails with any of its words, and says so. The days and the marks that were asked for always hold.
     */
    suspend fun searchResult(a: JsonObject, room: Int = 3_000, loose: Boolean = true): SearchResult {
        val split = ImapSearch.words(a.str("subject"), a.str("text"))
        val (criteria, wider) = try {
            fun of(subject: String, text: String, words: List<String>) = ImapSearch.build(a.str("from"), a.str("to"), subject, text, a.str("after"), a.str("before"), a.bool("unread"), a.bool("has_attachment"), words)
            of(a.str("subject"), a.str("text"), emptyList()) to Wider(if (split.isEmpty()) null else of("", "", split), if (loose) any(a) else emptyList(),
                ImapSearch.build(after = a.str("after"), before = a.str("before"), unread = a.bool("unread"), attachment = a.bool("has_attachment"), any = any(a)))
        } catch (e: java.time.format.DateTimeParseException) { throw MailToolException("Dates look like 2026-12-19.") }
        val all = a.bool("all")
        val limit = a.int("limit", 10).coerceIn(1, 10)
        val boxes = accounts()
        val pick = MailRoute.readable(boxes, a.str("account"), "Read and search") { it.read }
        val fan = Fan.out(pick.use) { it.open().look(criteria, limit, all, wider) }
        val gaps = gaps(pick.out, fan.missed)
        val searched = fan.got.map { it.first.name }; val got = fan.got.map { (l, r) -> l to MailTalk.mine(r, l, boxes) }
        // A mail with only some of the words counts when no mailbox has a better one.
        val some = if (got.any { !it.second.some && it.second.hits.isNotEmpty() }) emptyList() else if (got.any { it.second.some }) wider.any else emptyList()
        val most = if (some.isEmpty()) 0 else got.flatMap { it.second.hits }.maxOf { MailTalk.count(it, some) }
        val hits = got.filter { it.second.some == some.isNotEmpty() }.flatMap { (l, found) -> found.hits.map { l to it } }.filter { some.isEmpty() || MailTalk.count(it.second, some) == most }
            .let { h -> if (fan.got.size > 1) h.sortedByDescending { it.second.at.mail.header.dateMs }.take(limit) else h }
        val reach = fan.got.mapNotNull { (l, r) -> r.searched?.let { l.name to MailTalk.where(it) } }.groupBy({ it.second }, { it.first })
        val where = (if (boxes.size > 1) " Searched ${fan.got.joinToString(", ") { it.first.name }}." else "") + reach.entries.joinToString("") { (s, l) -> if (reach.size > 1) " ${l.joinToString(", ")}: $s" else " $s" }
        if (hits.isEmpty()) return SearchResult(gaps + "No messages found.$where" + StepText.forModel(narrowed(a) + OTHER_WORDS), 0, gaps, searched)
        val shown = hits.flatMap { (_, h) -> listOf(h.at) + h.talk }
        shown.forEach { MailTaint.note(it.mail.parsed.text) }
        fun one(l: Linked, p: Placed, body: String, attrs: Map<String, String>) = p.mail.let { f ->
            MailText.wrap(view(MsgId(l.id, p.folder, f.header.uid), f, body), body, MailText.suspicious(f.header.subject, f.parsed.text), attrs = attrs, account = tag(l, boxes))
        }
        val texts = hits.map { (l, h) -> one(l, h.at, MailTalk.snippet(h.at.mail, listOf(a.str("text"), a.str("subject")) + split + some, SNIPPET),
            mapOf("unread" to h.at.mail.header.unread.toString()) + (if (h.at.own) wrote(h.at) else emptyMap()) + (if (h.at.mail.header.draft) mapOf("draft" to "true") else emptyMap())) }
        val (under, left) = MailTalk.under(hits.map { it.second }, room - texts.sumOf { it.length + 1 } - HEAD) { i, p, body -> one(hits[i].first, p, body, wrote(p)) }
        val note = if (shown.any { MailText.suspicious(it.mail.header.subject, it.mail.parsed.text) }) MailText.ACTS_SOME + "\n" else ""
        val talk = MailTalk.line(MailTalk.note(hits.map { it.second }, fan.got.none { it.second.followed?.isEmpty() == true }, left))
        return SearchResult(gaps + note + "Found ${hits.size}. Newest first.$where$talk${if (some.isEmpty()) "" else " No email has all that was asked for. These have some of the words, anywhere in the email: ${some.joinToString(", ")}."}\n" + texts.indices.joinToString("\n") { texts[it] + under[it] },
            hits.size, gaps, searched, MailFound.card(hits.map { (l, h) -> MsgId(l.id, h.at.folder, h.at.mail.header.uid).toString() to h.at.mail.header }))
    }

    /** The words that a mail can have some of. One word in any place of the mail was looked for already, unless it was a name. */
    private fun any(a: JsonObject): List<String> {
        val people = listOf(a.str("from"), a.str("to")).filter { it.isNotBlank() }
        val words = ImapSearch.split((people + a.str("subject") + a.str("text")).joinToString(" ")).filter { it.length > 2 }
        return if (words.size > 1 || people.isNotEmpty()) words else emptyList()
    }

    /** The filters of a search that found nothing and that the model can leave out. */
    private fun narrowed(a: JsonObject) = (listOf("after", "before").filter { a.str(it).isNotBlank() } + listOf("unread", "has_attachment").filter { a.bool(it) })
        .let { if (it.isEmpty()) "" else "Leave out ${it.joinToString(", ")} to look at more emails. " }

    private fun wrote(p: Placed) = mapOf("wrote" to if (p.own) "you" else "they")

    // ---- email.read ----

    /** With "pages" one part of a long mail, in as many letters as there is [room] for. */
    fun read(a: JsonObject, room: Int = 3_000): String {
        val boxes = accounts()
        val (id, l) = MsgId.parse(a.str("id"), boxes)
        val got = MailRoute.usable(l, "Read and search") { it.read }.open().talk(id.folder, id.uid)?.let { MailTalk.mine(it, l, boxes) } ?: throw MailToolException("That message is not in the mailbox any more.")
        val hit = got.hits[0]; val f = hit.at.mail
        (listOf(hit.at) + hit.talk).forEach { MailTaint.note(it.mail.parsed.text) }
        var left = room / 4
        val hosts = f.parsed.links.mapNotNull { l -> runCatching { java.net.URI(l) }.getOrNull()?.let { (it.host ?: return@let null) + (it.path ?: "") } }.distinct().take(20).takeWhile { left -= it.length + 3; left >= 0 }
        val extra = buildString {
            append("to: ").append(MailText.header(f.to)).append('\n')
            if (hosts.isNotEmpty()) append("links:\n").append(hosts.joinToString("\n") { "- $it" }).append('\n')
            OrderMail.block(f.parsed.text).takeIf { it.isNotEmpty() }?.let { append(it).append('\n') }
            Tracking.links(f.parsed.text, f.parsed.links).takeIf { it.isNotEmpty() }?.let { links ->
                append("tracking:\n").append(links.joinToString("\n") { "- ${it.carrier} ${it.number}: ${it.url}" }).append('\n')
            }
            if (f.files.isNotEmpty()) append("attachments:\n").append(f.files.mapIndexed { i, x -> "- ${i + 1}: ${MailText.header(x.name)} (${MailFiles.size(x.bytes)})" }.joinToString("\n"))
            else if (f.parsed.attachments.isNotEmpty()) append("attachments:\n").append(f.parsed.attachments.joinToString("\n") { "- ${it.name}" })
        }
        val sus = MailText.suspicious(f.header.subject, f.parsed.text)
        fun whole(body: String, extra: String) = (if (sus) MailText.ACTS_ONE + "\n" else "") + MailText.wrap(view(id, f, body), body, sus, extra, if (hit.at.own) wrote(hit.at) else emptyMap(), tag(l, boxes))
        val text = MailTalk.words(f, hit.talk.filter { it.mail.header.dateMs <= f.header.dateMs }.map { it.mail }); val frame = whole("", extra).length + if (got.followed == null) 0 else HEAD
        // The conversation has what a short mail leaves, and beside a long one a third, so that its parts are the same each time.
        val free = room - frame - MailText.clean(text).length
        val keeps = if (hit.talk.isEmpty()) 0 else maxOf(room / 3, free)
        val parts = MailText.parts(text, room, if (free >= room / 3) frame else frame + keeps)
        val (under, not) = MailTalk.under(listOf(hit), keeps) { _, p, body ->
            MailText.wrap(view(MsgId(l.id, p.folder, p.mail.header.uid), p.mail, body), body, MailText.suspicious(p.mail.header.subject, p.mail.parsed.text), attrs = wrote(p), account = tag(l, boxes))
        }
        val talk = got.followed?.let { MailTalk.line(MailTalk.others(hit, it, not, if (boxes.size > 1) l.name else "")) }.orEmpty() + under[0]
        if (parts.size == 1) return whole(parts[0], extra) + talk
        val n = a.str("pages").let { p -> if (p.isBlank()) 1 else DocTool.pages(p, parts.size).firstOrNull() ?: throw MailToolException("This email has ${parts.size} parts.") }
        // The facts of a mail come with its first part, and again only when that one is read again.
        return if (n == parts.size) whole(parts[n - 1], "") + StepText.forModel("This is part $n of $n, the end of the email.")
            else whole(parts[n - 1] + "\n" + MailText.CUT, if (n == 1) extra else "") + StepText.forModel("This is part $n of ${parts.size} of a long email. For the next one call email_read with pages ${n + 1}.") + if (n == 1) talk else ""
    }

    /** The message of a call and its mailbox, when that one may be read. */
    fun place(a: JsonObject): Pair<MsgId, Linked> = MsgId.parse(a.str("id"), accounts()).also { MailRoute.usable(it.second, "Read and search") { p -> p.read } }

    // ---- email.verification_code ----

    suspend fun code(a: JsonObject): String {
        val within = a.int("within_s", Codes.DEFAULT_WITHIN_S).coerceIn(1, 600)
        val wait = a.int("wait_s", 0).coerceIn(0, 60)
        val hint = a.str("sender_hint")
        val deadline = clock() + wait * 1000L
        val boxes = accounts()
        val pick = MailRoute.readable(boxes, a.str("account"), "Read and search") { it.read }
        var use = pick.use
        val late = ArrayList<Pair<Linked, String>>()
        while (true) {
            val now = clock()
            val fan = Fan.out(use) { l -> l.open().list("inbox", "SINCE " + ImapSearch.date(java.time.Instant.ofEpochMilli(now - within * 1000L).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()), 10) }
            val mail = fan.got.flatMap { (l, found) -> found.map { CodeMail(it.header.domain, it.header.subject, it.parsed.text, it.header.dateMs, it.parsed.links, l.id) } }
            when (val r = Codes.find(mail, now, within, hint)) {
                is CodeResult.Found -> {
                    val ref = secrets.put(r.value, r.kind, r.account)
                    if (r.kind == "code") onCode(CodeCard(ref, r.value, r.fromDomain, r.ageS, clock(), r.account))
                    return buildJsonObject {
                        put("status", "found"); put("kind", r.kind); put("from_domain", r.fromDomain); put("age_s", r.ageS); put("ref", ref)
                        if (boxes.size > 1) put("account", boxes.first { it.id == r.account }.name)
                        if (r.kind == "code") put("digits", r.value.length)
                        put("use", if (r.kind == "code") "Pass \"${MailSecrets.PREFIX}$ref\" as the text of browser_type. The code is not shown to you." else "Pass \"${MailSecrets.PREFIX}$ref\" as the url of browser_open.")
                    }.toString()
                }
                CodeResult.Ambiguous -> return """{"status":"ambiguous","use":"More than one code matches. Ask the user which one."}"""
                CodeResult.None -> {}
            }
            // One that hung once would hold up every look at the others.
            fan.missed.filter { it.second == Fan.LATE }.let { m -> late += m; use = use - m.map { it.first }.toSet() }
            if (clock() >= deadline) return buildJsonObject {
                put("status", "none"); gaps(pick.out, (late + fan.missed).distinctBy { it.first.id }).trim().let { if (it.isNotEmpty()) put("note", it) }
            }.toString()
            pause(5_000)
        }
    }

    // ---- email.draft and email.send ----

    private fun compose(a: JsonObject, b: MailBackend, boxes: List<Linked>): Triple<List<String>, ByteArray, String> {
        val to = MailBuilder.recipients(a.str("to"))
        val replyId = a.str("reply_to_id")
        val inReplyTo = if (replyId.isBlank()) "" else MsgId.parse(replyId, boxes).first.let { b.get(it.folder, it.uid)?.header?.messageId.orEmpty() }
        val id = MailBuilder.messageId(b.own)
        return Triple(to, MailBuilder.build(b.own, to, a.str("subject"), a.str("body"), id, clock(), inReplyTo, inReplyTo), id)
    }

    suspend fun draft(a: JsonObject): String {
        val boxes = accounts()
        val from = MailRoute.sender(a, boxes, send = false)
        if (a.str("mode") == "drafts") {
            val b = from.open()
            val (_, raw, _) = compose(a, b, boxes)
            b.saveDraft(raw)
            from.store.log(clock(), "Mail", "Draft saved")
            return buildJsonObject { put("ok", true); put("where", "drafts"); if (boxes.size > 1) put("account", from.name) }.toString()
        }
        val to = MailBuilder.recipients(a.str("to"))
        if (a.str("body").length > MailBuilder.MAX_BODY) throw MailToolException("The message is longer than ${MailBuilder.MAX_BODY} characters.")
        val check = if (boxes.size > 1) " The mail app picks the sender, so they should check that it is ${from.name}." else ""
        val done = """{"ok":true,"where":"mail app","note":"The user still has to tap Send there.$check"}"""
        return openMailApp(MailBuilder.mailto(to, a.str("subject"), a.str("body")), done)
    }

    fun send(a: JsonObject): String {
        val boxes = accounts()
        val from = MailRoute.sender(a, boxes, send = true)
        val b = from.open()
        val (to, raw, id) = compose(a, b, boxes)
        try { b.send(to, raw) } catch (e: MailException) {
            if (e.fault != Fault.Unsure) throw e
            from.store.log(clock(), "Mail", "No answer, may have gone out")
            throw MailException(Fault.Unsure, "${e.message} Do not send it again until the user says that it is not there.")
        }
        from.store.log(clock(), "Mail", "Sent")
        return buildJsonObject { put("sent", true); put("message_id", id); if (boxes.size > 1) put("account", from.name) }.toString()
    }

    // ---- email.watch ----

    /** Two accounts may hold copies of one rule, so an id must be free in all of them. */
    private fun freeId(prefix: String, boxes: List<Linked>): String {
        val used = boxes.flatMap { l -> l.store.value.let { p -> p.rules.map { it.id } + p.reminders.map { it.id } } }.toSet()
        return generateSequence(clock() % 100000) { (it + 1) % 100000 }.map { "$prefix$it" }.first { it !in used }
    }

    suspend fun watch(a: JsonObject): String {
        val boxes = accounts()
        val rule = a["rule"] as? JsonObject
        val want = a.str("account").ifBlank { rule?.str("account").orEmpty() }
        val named = MailRoute.named(boxes, want)
        when (a.str("action")) {
            "list" -> {
                fun at(l: Linked) = if (boxes.size > 1) " in ${l.name}" else ""
                return named.flatMap { l ->
                    l.store.value.rules.map { "rule ${it.id}${at(l)}: ${it.label} (${Rules.sentence(it)})" } + l.store.value.reminders.map { "reminder ${it.id}${at(l)}: ${it.label.ifBlank { "No reply" }}" }
                }.joinToString("\n").ifBlank { "No rules and no reminders." }
            }
            "remove" -> {
                val id = rule?.str("id") ?: a["rule"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val had = named.filter { l -> l.store.value.let { p -> p.rules.any { it.id == id } || p.reminders.any { it.id == id } } }
                if (had.isEmpty()) throw MailToolException("There is no rule or reminder with that id.")
                had.forEach { l -> l.store.update { it.copy(rules = it.rules.filter { r -> r.id != id }, reminders = it.reminders.filter { r -> r.id != id }, retries = it.retries.filter { r -> r.ruleId != id }) } }
                return "Removed $id."
            }
            "add" -> {
                val r = rule ?: throw MailToolException("Give the rule as an object.")
                if (r.str("remind_message_id").isNotBlank()) return remind(r, boxes, named, want)
                val on = MailRoute.readable(boxes, want, "Watching for new mail") { it.watch }
                val use = on.use.filter { it.store.value.rules.size < MAX_RULES }.ifEmpty { throw MailToolException("There are already $MAX_RULES rules.") }
                val new = Rules.asked(r, freeId("r", boxes))
                if (!Rules.hasPredicate(new)) throw MailToolException("A rule needs at least one thing to look for.")
                val dry = dryRun(new, use, boxes)
                use.forEach { l -> l.store.update { it.copy(rules = it.rules + new) } }
                val where = if (boxes.size > 1) " It watches ${use.joinToString(", ") { it.name }}." else ""
                val full = (on.use - use.toSet()).let { f -> if (f.isEmpty()) "" else " Not added to ${f.joinToString(", ") { it.name }}: there are already $MAX_RULES rules." }
                return "Added rule ${new.id}: ${Rules.sentence(new)}.$where$full\nDry run on the last 20 messages. Nothing was sent and nobody was notified.\n$dry"
            }
            else -> throw MailToolException("Action is add, list or remove.")
        }
    }

    private fun remind(r: JsonObject, boxes: List<Linked>, named: List<Linked>, want: String): String {
        val person = r.str("person")
        if (!MailBuilder.validAddress(person)) throw MailToolException("Give the person's address.")
        val days = Rules.days(r)
        val ref = r.str("remind_message_id").trim()
        // A Message-ID is the same everywhere and does not say which mailbox the thread is in.
        val full = '@' in ref
        val parsed = if (full) null else MsgId.parse(ref, boxes)
        val l = parsed?.second ?: named.singleOrNull() ?: throw MailToolException("There are several mail accounts. Give account the address that the mail was sent from: ${named.joinToString(", ") { it.name }}.")
        if (want.isNotBlank() && named.none { it.id == l.id }) throw MailToolException("That message is in ${l.name}. Leave out account.")
        MailRoute.usable(l, "Watching for new mail") { it.watch }
        // The model knows found mail only by its short id, which no server can search for.
        val thread = if (parsed == null) ref.take(200) else {
            val m = l.open().get(parsed.first.folder, parsed.first.uid) ?: throw MailToolException("That message is not in the mailbox any more.")
            m.header.messageId.ifBlank { throw MailToolException("That message has no Message-ID, so a reply to it cannot be found.") }
        }
        val rem = Reminder(freeId("m", boxes), thread, person.lowercase(), clock() + days * 86_400_000L, "No reply from ${person.substringBefore('@')} yet")
        l.store.update { it.copy(reminders = it.reminders + rem) }
        return "Reminder ${rem.id} set for $days days${if (boxes.size > 1) " in ${l.name}" else ""}. Only the thread reference and the address are kept."
    }

    private suspend fun dryRun(rule: WatchRule, use: List<Linked>, boxes: List<Linked>): String {
        val fan = Fan.out(use) { it.open().list("inbox", "ALL", 20) }
        val last = fan.got.flatMap { (l, found) -> found.map { l to it } }.let { h -> if (fan.got.size > 1) h.sortedByDescending { it.second.header.dateMs }.take(20) else h }
        val j = judge()
        val lines = ArrayList<String>()
        for ((l, f) in last) {
            val v = view(MsgId(l.id, "inbox", f.header.uid), f, "")
            val out = Rules.evaluate(rule, f.header, { MailText.wrap(v, f.parsed.text.take(1500)) }, j)
            val tag = when (out) { RuleOutcome.Match -> "TELL ME"; RuleOutcome.NoMatch -> "NO MATCH"; RuleOutcome.NeedsModel -> "NEEDS A MODEL"; RuleOutcome.Late -> "LATE" }
            lines += "$tag: " + MailText.wrap(v, "", account = tag(l, boxes))
        }
        return gaps(emptyList(), fan.missed) + lines.joinToString("\n").ifBlank { "The inbox is empty." }
    }

    companion object {
        /** What a hit shows of its text, around the words searched for: about two lines of a mail app's list. */
        const val SNIPPET = 300
        /** Letters that are kept free for what stands around the mails of a conversation. */
        private const val HEAD = 500
        private const val OTHER_WORDS = "The mail may say it in other words: try the name of the person or place, another word for it, or only after and before without words."
        const val MAX_RULES = 10
    }
}
