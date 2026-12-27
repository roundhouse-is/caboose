package app.caboose.folders

import app.caboose.folders.FolderMail.Companion.IN
import app.caboose.folders.FolderMail.Companion.OUT
import app.caboose.folders.FolderMail.Companion.WAITS
import app.caboose.mail.Mime
import app.caboose.mail.Providers

/** What a folder knows its mails by. A sender is in [senders] once the person kept a mail of theirs. [out] are the threads they took out whole. */
class FolderKey(val senders: Set<String>, val numbers: Set<String>, val ids: Set<String>, val out: Set<String> = emptySet()) {
    companion object {
        fun of(mails: List<FolderMail>): FolderKey = mails.filter { it.place == IN && !it.isPaper }.let { l ->
            val ids = l.flatMap { FolderFit.ids(it) }.toSet()
            FolderKey(l.filter { !it.own }.map { FolderFit.sender(it.sender) }.toSet(), l.map { it.number }.filter { it.isNotEmpty() }.toSet(), ids,
                mails.filter { it.place == OUT && it.byPerson }.flatMap { FolderFit.ids(it) }.toSet() - ids)
        }
    }
}

/** Decides what belongs to a folder. The first rule that fits decides, as in the table of docs/architecture/folders.md. */
object FolderFit {
    /** Why a mail waits. The page has the words for each. */
    /** A booking of the same place on other days than the trip: [why] is this, then the question for the person. */
    const val OTHER = "other:"
    const val FAILED = "failed"; const val SENDER = "sender"; const val NUMBER = "number"; const val TWO = "two"; const val UNSURE = "unsure"

    private val shared = Providers.table.flatMap { it.domains }.toSet() + Providers.microsoftDomains +
        setOf("gmx.de", "gmx.net", "gmx.at", "gmx.ch", "gmx.com", "web.de", "t-online.de", "freenet.de", "aol.com", "mail.com", "proton.me", "protonmail.com", "pm.me", "posteo.de", "mailbox.org",
            "tutanota.com", "zoho.com", "yandex.com", "mail.ru", "orange.fr", "free.fr", "laposte.net", "libero.it", "qq.com", "163.com", "naver.com", "yahoo.co.uk", "yahoo.de", "yahoo.fr", "hotmail.co.uk", "hotmail.de", "hotmail.fr")

    /** The domain, or the whole address where anybody can have one at that domain. */
    fun sender(address: String): String = Mime.domain(address).let { if (it.isEmpty() || it in shared) Providers.key(address) else it }

    fun ids(m: FolderMail): List<String> = (m.refs.split(' ') + m.messageId).filter { it.isNotBlank() }

    /** The check of the person's own provider, which stands above any that came with the mail. Only a fail says something: a pass can be forged. */
    fun failed(results: String): Boolean {
        fun said(what: String) = Regex("(?i)\\b$what\\s*=\\s*(\\w+)").findAll(results).map { it.groupValues[1].lowercase() }.toList()
        val policy = said("dmarc")
        if ("fail" in policy) return true
        if (policy.any { it == "pass" || it == "bestguesspass" }) return false
        val rest = said("dkim") + said("spf")
        return "fail" in rest && "pass" !in rest
    }

    /** True for a [number] that can be looked for in mails of any age. A year or a short number stands in mails about anything. */
    fun far(number: String) = number.count(Char::isLetterOrDigit) >= 5

    fun has(m: FolderMail, number: String) = FolderCheck.has(m.subject, number) || FolderCheck.has(m.text, number)

    /** Where [m] goes for the folder [here], and why when it waits. [others] are the other open folders. */
    fun place(m: FolderMail, here: FolderKey, others: List<FolderKey> = emptyList()): Pair<String, String> {
        val numbered = here.numbers.any { has(m, it) }; val thread = ids(m).any { it in here.ids }; val from = sender(m.sender)
        return when {
            !thread && ids(m).any { it in here.out } -> OUT to ""
            m.own -> (if (numbered || thread) IN else OUT) to ""
            m.failed -> WAITS to FAILED
            from !in here.senders -> WAITS to SENDER
            numbered || thread -> IN to ""
            others.any { o -> o.numbers.any { has(m, it) } } -> OUT to ""
            m.number.isNotEmpty() -> WAITS to NUMBER
            m.newsletter -> OUT to ""
            others.any { from in it.senders } -> WAITS to TWO
            m.fits == "yes" -> IN to ""
            m.fits == "no" -> OUT to ""
            else -> WAITS to UNSURE
        }
    }

    /** The sender most of the fitting mails are from, with the number most of those name. Null when nothing fits for sure. */
    fun start(mails: List<FolderMail>): FolderKey? {
        val fit = mails.filter { it.fits == "yes" && !it.own && !it.failed && !it.newsletter }
        val group = fit.groupBy { sender(it.sender) }.values.maxWithOrNull(compareBy<List<FolderMail>>({ it.size }, { l -> l.count { it.number.isNotEmpty() } }).thenByDescending { l -> l.minOf { it.at } }) ?: return null
        val number = group.filter { it.number.isNotEmpty() }.groupBy { it.number }.values.maxWithOrNull(compareBy<List<FolderMail>> { it.size }.thenBy { l -> l.maxOf { it.at } })?.first()?.number
        return FolderKey(setOf(sender(group.first().sender)), setOfNotNull(number), emptySet())
    }

    /**
     * Places all [mails] that the person has not decided on. A mail can bring in the rest of its thread, so it goes on until nothing
     * moves, and the order of [mails] does not matter.
     */
    fun settle(mails: List<FolderMail>, start: FolderKey, others: List<FolderKey> = emptyList()): List<FolderMail> {
        var now = mails.map { if (it.byPerson) it else it.copy(place = WAITS, why = "") }
        while (true) {
            val key = FolderKey.of(now).let { k -> FolderKey(start.senders + k.senders, start.numbers + k.numbers, start.ids + k.ids, start.out + k.out - k.ids) }
            val next = now.map { m -> if (m.byPerson) m else place(m, key, others).let { (p, w) -> m.copy(place = p, why = w) } }
            if (next == now) return now
            now = next
        }
    }

    /**
     * True when the mails that were [found] for a new folder are about the matter that the folder with the mails [old] has already. Their
     * numbers say it. Where one side has none, most of the mails have to be the same. The names say nothing: a second repair may have the same one.
     */
    fun twin(found: List<FolderMail>, old: List<FolderMail>): Boolean {
        fun core(l: List<FolderMail>) = l.filter { it.place == IN }.ifEmpty { l.filter { it.place == WAITS } }
        val new = core(found); val kept = core(old)
        val a = FolderKey.of(found).numbers; val b = FolderKey.of(old).numbers
        if (a.isNotEmpty() && b.isNotEmpty()) return a.any { x -> b.any { it.equals(x, true) } }
        val known = kept.map { same(it) }.toSet()
        return new.isNotEmpty() && new.count { same(it) in known } * 2 > new.size
    }

    /** What makes two copies one mail. */
    fun same(m: FolderMail): String = if (m.isPaper) "paper:${m.id}" else m.messageId.ifBlank { "${m.account}:${m.uid}:${m.at}" }

    /** True for a mail that a search found and that has nothing to do with the folder, so the person is not asked about it. */
    fun stray(m: FolderMail, here: FolderKey?): Boolean = when {
        m.place == OUT -> true
        // A reply of the person's own is inside by its conversation or its number, so it belongs.
        m.own && m.place == IN -> false
        here == null -> m.fits != "yes" && m.fits != "unsure"
        sender(m.sender) in here.senders || here.numbers.any { has(m, it) } -> false
        else -> m.failed || m.newsletter || (m.fits != "yes" && m.fits != "unsure")
    }
}
