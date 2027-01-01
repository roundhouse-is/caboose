package app.caboose.folders

import app.caboose.folders.FolderMail.Companion.IN
import app.caboose.folders.FolderMail.Companion.OUT
import app.caboose.folders.FolderMail.Companion.WAITS
import app.caboose.mail.Forwarded
import app.caboose.mail.Mime
import app.caboose.mail.Providers

/**
 * What a folder knows its mails by. A sender is in [senders] once the person kept a mail of theirs. [out] are the threads they took out whole.
 * [mails] are all it has of mails, by [FolderFit.same], for another folder that has the same one. [matter] is false for a folder that gathers
 * mails of many matters, such as Your bills: what stands there says nothing about where else a mail belongs.
 */
class FolderKey(val senders: Set<String>, val numbers: Set<String>, val ids: Set<String>, val out: Set<String> = emptySet(), val mails: Map<String, FolderMail> = emptyMap(), val matter: Boolean = true,
    /** The [senders] as their addresses are written, to search for: a mail server knows no other way to write one. */ val written: Set<String> = senders) {
    companion object {
        /** The key of another folder, with its mails. */
        fun other(mails: List<FolderMail>, matter: Boolean): FolderKey = of(mails).let { k -> FolderKey(k.senders, k.numbers, k.ids, k.out, mails.filter { !it.isPaper }.associateBy { FolderFit.same(it) }, matter) }
        fun of(mails: List<FolderMail>): FolderKey = mails.filter { it.place == IN && !it.isPaper }.let { l ->
            val ids = l.flatMap { FolderFit.ids(it) }.toSet()
            val nonOwn = l.filter { !it.own }
            FolderKey(nonOwn.flatMap { FolderFit.senders(it) }.toSet(), l.map { it.number }.filter { it.isNotEmpty() }.toSet(), ids,
                mails.filter { it.place == OUT && it.byPerson }.flatMap { FolderFit.ids(it) }.toSet() - ids, written = nonOwn.flatMap { FolderFit.writtenAll(it) }.toSet())
        }
    }
}

/** Decides what belongs to a folder. The first rule that fits decides, as in the table of docs/architecture/folders.md. */
object FolderFit {
    /** Why a mail waits. The page has the words for each. */
    /** A booking of the same place on other days than the trip: [why] is this, then the question for the person. */
    const val OTHER = "other:"
    /** A waiting mail collapsed behind a representative row of the same sender and reason. */
    const val GROUPED = "grouped:"
    const val FAILED = "failed"; const val SENDER = "sender"; const val NUMBER = "number"; const val TWO = "two"; const val UNSURE = "unsure"

    private val shared = Providers.table.flatMap { it.domains }.toSet() + Providers.microsoftDomains +
        setOf("gmx.de", "gmx.net", "gmx.at", "gmx.ch", "gmx.com", "web.de", "t-online.de", "freenet.de", "aol.com", "mail.com", "proton.me", "protonmail.com", "pm.me", "posteo.de", "mailbox.org",
            "tutanota.com", "zoho.com", "yandex.com", "mail.ru", "orange.fr", "free.fr", "laposte.net", "libero.it", "qq.com", "163.com", "naver.com", "yahoo.co.uk", "yahoo.de", "yahoo.fr", "hotmail.co.uk", "hotmail.de", "hotmail.fr")

    /** The domain, or the whole address where anybody can have one at that domain. */
    fun sender(address: String): String = named(address, Providers::key)
    /** All sender keys for [m]: the sender (or forwarder) first, and the original sender of a forward second. */
    fun senders(m: FolderMail): List<String> {
        val first = sender(m.sender)
        val orig = if (m.isPaper) null else Forwarded.read(m.subject, m.text).sender.takeIf { it.isNotEmpty() }?.let(::sender)
        return listOfNotNull(first.takeIf { it.isNotEmpty() }, orig?.takeIf { it.isNotEmpty() && it != first })
    }
    /** The same to search for: an address with dots is found by one with dots. One with a `+` part is one of a person who also writes without it. */
    fun written(address: String): Set<String> { val a = named(address) { it.trim().lowercase() }
        return if ('+' !in a || named(address, Providers::key) == a) setOf(a) else setOf(a, a.substringBefore('+') + a.substring(a.lastIndexOf('@'))) }
    /** Searchable sender addresses for [m]: the sender (or forwarder) and, for a forward, the original sender too. */
    fun writtenAll(m: FolderMail): Set<String> {
        val orig = if (m.isPaper) "" else Forwarded.read(m.subject, m.text).sender
        return written(m.sender) + if (orig.isNotEmpty()) written(orig) else emptySet()
    }
    private fun named(address: String, whole: (String) -> String): String = Mime.domain(address).let { if (it.isEmpty() || it in shared) whole(address) else it }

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

    private val gap = Regex("[^\\p{L}\\p{N}]+")
    private fun words(s: String) = s.lowercase().split(gap).filter { it.isNotEmpty() }

    /**
     * True for a sender who is a person of their own: an address where anybody can have one, or one such as ada@lovelace.example of Ada
     * Lovelace. A person writes about everything, so their address says far less than that of a company.
     */
    fun person(m: FolderMail): Boolean {
        val key = sender(m.sender)
        if ('@' in key) return true
        val host = words(key.substringBeforeLast('.').substringAfterLast('.')); val name = words(m.senderName) - host.toSet()
        return host.isNotEmpty() && words(m.senderName).containsAll(host) && words(m.sender.substringBefore('@')).any { it in name }
    }

    private fun rank(m: FolderMail) = when (m.fits) { "yes" -> 2; "unsure" -> 1; else -> 0 }

    /**
     * Where [m] goes when [others] know its sender too, or null when none of them could have it. The person is asked once, in the folder that
     * it fits better. In the other one it is out with the reason [TWO], and comes back when the first no longer has it.
     */
    private fun two(m: FolderMail, others: List<FolderKey>): Pair<String, String>? {
        val froms = senders(m)
        val also = others.filter { o -> froms.any { it in o.senders } }; val there = also.map { it.mails[same(m)] }
        if (there.all { it != null && it.place == OUT && (it.byPerson || it.fits == "no") }) return null
        val asked = m.fits.isNotEmpty() && also.filter { it.matter }.mapNotNull { it.mails[same(m)] }.any { o ->
            if (o.place == IN) o.byPerson || rank(m) < 2 else o.place == WAITS && rank(o) >= rank(m)
        }
        return (if (asked) OUT else WAITS) to TWO
    }

    /** True when [m] has no subject and no words of its own, so nobody can say what it is about. */
    fun wordless(m: FolderMail) = Conversations.title(m.subject).isEmpty() && FolderRead.fresh(m.text).isBlank()

    /**
     * True when a no of the model would otherwise discard [m] without a question, though another folder has its sender, the number of the folder
     * [here] is in it, a [person] names a number, or a company sender stands in [here].
     */
    fun doubt(m: FolderMail, here: FolderKey, others: List<FolderKey>): Boolean {
        val froms = senders(m)
        return others.any { o -> froms.any { it in o.senders } } || here.numbers.any { has(m, it) } ||
            m.number.isNotEmpty() && person(m) || !person(m) && froms.any { it in here.senders }
    }

    /** True for a mail that no rule has settled: it waits, or another folder asks about it. */
    fun open(m: FolderMail) = !m.byPerson && (m.place == WAITS || m.place == OUT && m.why == TWO)

    /** Where [m] goes for the folder [here], and why when it waits. [others] are the other open folders. */
    fun place(m: FolderMail, here: FolderKey, others: List<FolderKey> = emptyList()): Pair<String, String> {
        val numbered = here.numbers.any { has(m, it) }; val thread = ids(m).any { it in here.ids }; val froms = senders(m)
        return when {
            !thread && ids(m).any { it in here.out } -> OUT to ""
            m.own -> (if (numbered || thread) IN else OUT) to ""
            m.failed -> WAITS to FAILED
            froms.none { it in here.senders } -> WAITS to SENDER
            numbered || thread -> if ((m.fits == "no" || m.fits == "unsure") && !person(m)) WAITS to UNSURE else IN to ""
            others.any { o -> o.numbers.any { has(m, it) } } -> OUT to ""
            m.number.isNotEmpty() && !(m.fits == "no" && person(m)) -> two(m, others)?.takeIf { it.first == OUT } ?: (WAITS to NUMBER)
            m.newsletter || m.fits == "no" -> OUT to ""
            else -> two(m, others) ?: if (m.fits == "yes") IN to "" else WAITS to UNSURE
        }
    }

    /** The sender most of the fitting mails are from, with the number most of those name. Null when nothing fits for sure. */
    fun start(mails: List<FolderMail>): FolderKey? {
        val fit = mails.filter { it.fits == "yes" && !it.own && !it.failed && !it.newsletter }
        val group = fit.groupBy { sender(it.sender) }.values.maxWithOrNull(compareBy<List<FolderMail>>({ it.size }, { l -> l.count { it.number.isNotEmpty() } }).thenByDescending { l -> l.minOf { it.at } }) ?: return null
        val number = group.filter { it.number.isNotEmpty() }.groupBy { it.number }.values.maxWithOrNull(compareBy<List<FolderMail>> { it.size }.thenBy { l -> l.maxOf { it.at } })?.first()?.number
        return FolderKey(group.flatMap { senders(it) }.toSet(), setOfNotNull(number), emptySet(), written = group.flatMap { writtenAll(it) }.toSet())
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
        m.place == OUT -> m.why != TWO
        // A reply of the person's own is inside by its conversation or its number, so it belongs.
        m.own && m.place == IN -> false
        here == null -> m.fits != "yes" && m.fits != "unsure"
        senders(m).any { it in here.senders } || here.numbers.any { has(m, it) } -> false
        else -> m.failed || m.newsletter || (m.fits != "yes" && m.fits != "unsure")
    }
}
