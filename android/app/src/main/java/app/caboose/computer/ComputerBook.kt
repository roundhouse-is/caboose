package app.caboose.computer

import kotlinx.serialization.Serializable

/** Since when something is so, on a clock that may be wrong for a moment. */
@Serializable
data class Since(
    val at: Long,
    /** Where the clock stood before it went back. When it is there again, it was right, and the time counts from here. */
    val before: Long? = null,
    /** The last look that found the time over, and how many did, each a day after the one before. */
    val over: Long? = null,
    val looks: Int = 0,
) {
    /** Null when [span] is over. Three looks on different days have to find that, so one jump of the clock ends nothing. */
    fun look(span: Long, now: Long): Since? = when {
        at > now -> Since(now, maxOf(at, before ?: at))
        now - (before?.takeIf { it <= now } ?: at) < span -> Since(at, before)
        over == null || over > now -> copy(over = now, looks = 1)
        now - over < DAY -> this
        looks < 2 -> copy(over = now, looks = looks + 1)
        else -> null
    }

    companion object { const val DAY = 24 * 60 * 60L }
}

/** What the phone remembers of one computer. Never print it: the state names files, folders and people. Times are seconds since 1970. */
data class KnownComputer(
    val id: String,
    /** Of this pairing alone. What still comes over the line of an earlier one has another, see [ComputerStore.change]. */
    val pairing: String,
    /** Null until somebody there gave it one. */
    val name: String? = null,
    /** What the computer said last about this phone. */
    val access: ComputerStanding = ComputerStanding.In,
    val state: ComputerState? = null,
    /** The highest number of news that was shown or written down. */
    val shown: Long = 0,
    /** The works whose end is not whole on this phone yet, by the number of that news. */
    val ends: Map<Long, OpenEnd> = emptyMap(),
    /** The ends that were never found, by the same number. One stays until a page has said so and its news cannot come again. */
    val gaveUp: Map<Long, GivenUp> = emptyMap(),
    /** The computer has confirmed `seen` up to here. */
    val confirmed: Long = 0,
    /** When it was last heard. */
    val contact: Long = 0,
    /** Set when its last word was a goodbye. */
    val goodbye: Goodbye? = null,
    /** Since when it could not be checked, see [ComputerNotVerified]. Null when it was at the last look. */
    val unchecked: Long? = null,
    /** When it said its [state]. A greeting moves [contact] alone. */
    val stateAt: Long = 0,
    /** Where it is found from now on, in its own words. Null as long as it has not said it. Nothing dials them yet. */
    val ways: List<String>? = null,
    /** The services to which the person said yes, by their ids. No question goes to another one that is not at home, see [WhoAnswers]. */
    val services: Set<ComputerId> = emptySet(),
    /** Those whose quiet line the person has had. That is no yes. */
    val told: Set<ComputerId> = emptySet(),
    /** What it said last that it can. Kept over a restart, because the tools of a chat depend on it before the computer has answered. */
    val can: List<String> = emptyList(),
    /** The jobs that a service added there did when it said its [state] last. Null when it has not since the app can keep that. See [PhoneLacks.shared]. */
    val shares: Set<String>? = null,
    /** Where the person signed in there, null until it has said that since the app started. */
    val sites: List<ComputerSignIn>? = null,
) {
    /**
     * The live line goes on after it, and it is the only number that the computer may get as `seen`: with it the computer forgets the files that
     * did not work, so it stays before each end that is not whole here, until that is given up. It is sent at each connection until it is
     * [confirmed].
     */
    val seen: Long get() = ends.keys.minOrNull()?.let { minOf(shown, it - 1) } ?: shown

    enum class Goodbye { Closed, Uninstalled }
}

/** The end of a work that is not whole on this phone. */
@Serializable
data class OpenEnd(val work: ComputerId, /** Since the computer answered first that it has neither the work nor its list. */ val unknown: Since? = null)

@Serializable
data class GivenUp(val work: ComputerId, /** A page has said so. */ val told: Boolean = false)

/** A computer that this phone has met and that is not connected yet. Nothing may be sent to it but the pairing. */
data class MetComputer(
    val id: String,
    val pairing: String,
    /** The person said on this phone that the words match, or the phone read the key from the screen. */
    val yesHere: Boolean,
    val yesThere: Boolean = false,
    val name: String? = null,
    /**
     * This phone is connected to this computer already, under another key of the phone: each pairing brings a new one, and the entry stays one.
     * A stranger under the same id never gets this far, see [ComputerStore.meets].
     */
    val replaces: Boolean = false,
)

/**
 * The computers of this phone, and what each message of theirs changes. It keeps nothing by itself. The iPhone app has the same rules, held
 * by `computer/book.json`. The line that a message came over says which computer it is, never the message. A computer that is not
 * in the book was disconnected: a late message does not bring it back.
 */
data class ComputerBook(val computers: List<KnownComputer> = emptyList(), val met: List<MetComputer> = emptyList()) {
    /** [news] is what the person has not seen yet and what is still so, see [ContractRules.isStillNews]. */
    data class Heard(val book: ComputerBook, val news: ComputerNumbered? = null)

    operator fun get(id: String) = computers.firstOrNull { it.id == id }

    /** The computer took the code. After a [typed] one the phone does not know whose key it got, so the person has to compare the words. */
    fun meets(id: ComputerId, pairing: String, typed: Boolean, sameKey: Boolean = false) =
        if (RequestId.fits(id)) unmet(id).let { it.copy(met = it.met + MetComputer(id, pairing, yesHere = !typed, replaces = this[id] != null && !sameKey)) } else this

    /** "They match" on this phone. */
    fun theyMatch(id: ComputerId, pairing: String, now: Long) = joined(id, pairing, now) { it.copy(yesHere = true) }

    /** The answer to the pairing. Anything but a yes or a wait there ends it. */
    fun connected(line: ComputerId, pairing: String, hello: ComputerHello, now: Long): ComputerBook = when {
        hello.computer != line || met.none { it.id == line && it.pairing == pairing } -> this
        hello.standing == ComputerStanding.In -> joined(line, pairing, now) { it.copy(yesThere = true, name = hello.name) }
        hello.standing == ComputerStanding.Waiting -> this
        else -> unmet(line)
    }

    /** The words do not match, or the person gave up. One that was connected before stays. */
    fun unmet(id: ComputerId) = copy(met = met.filter { it.id != id })

    /** Both sides have to say yes, in any order. Connected again means a new phone to the computer, so nothing of before counts. */
    private fun joined(id: ComputerId, pairing: String, now: Long, f: (MetComputer) -> MetComputer): ComputerBook {
        val new = f(met.firstOrNull { it.id == id && it.pairing == pairing } ?: return this)
        return if (new.yesHere && new.yesThere) unmet(id).copy(computers = computers.filter { it.id != id } + KnownComputer(id, pairing, new.name, contact = now))
            else copy(met = met.map { if (it.id == id) new else it })
    }

    fun without(id: String) = unmet(id).copy(computers = computers.filter { it.id != id })

    /** It answers, so it is not closed any more. One that calls itself something else than the computer of this line is not listened to. */
    fun hears(line: ComputerId, hello: ComputerHello, now: Long) = if (hello.computer != line) this else change(line) {
        it.copy(name = hello.name, access = hello.standing, contact = now, goodbye = null, unchecked = null)
    }

    /** The time of the first look stays, unless the clock went back behind it. */
    fun notChecked(id: ComputerId, now: Long) = change(id) { it.copy(unchecked = minOf(it.unchecked ?: now, now)) }

    fun hears(id: String, live: ComputerLive, now: Long): Heard {
        val book = change(id) { known ->
            val c = known.copy(contact = now)
            when (live) {
                // Only a phone that is in gets a state, so this also puts it back.
                is ComputerLive.State -> c.copy(name = live.content.computer.name, access = ComputerStanding.In, state = live.content, can = live.content.can, shares = PhoneLacks.shared(live.content), stateAt = now, goodbye = null, ends = c.ends.sees(live.content.works), ways = live.content.ways?.filter { w -> WAYS.any(w::startsWith) } ?: c.ways)
                is ComputerLive.Standing -> c.copy(access = live.content)
                is ComputerLive.Goodbye -> c.copy(goodbye = if (live.content.removed) KnownComputer.Goodbye.Uninstalled else KnownComputer.Goodbye.Closed)
                // A work that got further comes alone, without a new state.
                is ComputerLive.Work -> c.copy(ends = c.ends.sees(listOf(live.content)), state = c.state?.let { s -> s.copy(works = s.works.map { if (it.work == live.content.work) live.content else it }) })
                is ComputerLive.News -> (live.content.news as? ComputerNews.WorkEnded)?.takeIf { live.content.n > known.shown && live.content.n !in known.ends && live.content.n !in known.gaveUp }
                    ?.let { c.copy(ends = c.ends + (live.content.n to OpenEnd(it.content.work))) } ?: c
                is ComputerLive.Turn -> c
            }
        }
        val news = (live as? ComputerLive.News)?.content
        return Heard(book, news?.takeIf { n -> this[id]?.let { (n.n > it.shown || n.n in it.ends) && ContractRules.isStillNews(n, it.state) } == true })
    }

    /** A work that began over a call. The live line changes only those that are there. */
    fun has(id: String, work: ComputerWork) = change(id) { c -> c.copy(state = c.state?.let { s -> s.copy(works = if (s.works.any { it.work == work.work }) s.works.map { if (it.work == work.work) work else it } else listOf(work) + s.works) }) }

    fun signedIn(id: String, sites: List<ComputerSignIn>) = change(id) { it.copy(sites = sites) }

    /** News up to this number were shown or written down. It never goes back, also when two come in the wrong order. */
    fun shown(id: String, news: Long) = change(id) { it.copy(shown = maxOf(it.shown, news)).tidy() }

    /** The name of this service was shown, and the person went on. */
    fun sees(id: String, service: ComputerId) = change(id) { it.copy(services = it.services + service) }
    fun hasRead(id: String, service: ComputerId) = change(id) { it.copy(told = it.told + service) }

    /** The computer took this `seen`. */
    fun confirmed(id: String, seen: Long) = change(id) { it.copy(confirmed = maxOf(it.confirmed, seen)) }

    /** Everything that the computer has of the end of this work is on the phone, see [WorkEnds]. */
    fun stored(id: String, work: ComputerId) = change(id) { c -> c.copy(ends = c.ends.filterValues { it.work != work }) }

    /**
     * The computer answered that it has neither the work nor its list. It keeps an end for 7 days, so from 8 days after the first such answer the
     * phone gives up: the end holds back nothing any more, and a page says that it is not known.
     */
    fun missing(id: String, work: ComputerId, now: Long) = change(id) { c ->
        val looked = c.ends.filterValues { it.work == work }.mapValues { (_, end) -> (end.unknown ?: Since(now)).look(8 * Since.DAY, now) }
        val over = looked.filterValues { it == null }.keys
        c.copy(ends = c.ends.filterKeys { it !in over }.mapValues { (n, end) -> looked[n]?.let { end.copy(unknown = it) } ?: end }, gaveUp = c.gaveUp + over.associateWith { GivenUp(work) })
    }

    /** A page has said that the end of this work is not known. */
    fun told(id: String, work: ComputerId) = change(id) { c -> c.copy(gaveUp = c.gaveUp.mapValues { (_, g) -> if (g.work == work) g.copy(told = true) else g }).tidy() }

    private fun KnownComputer.tidy() = copy(gaveUp = gaveUp.filterNot { (n, g) -> g.told && n <= shown })
    private fun Map<Long, OpenEnd>.sees(works: List<ComputerWork>) = mapValues { (_, end) -> if (works.any { it.work == end.work }) OpenEnd(end.work) else end }

    private fun change(id: String, f: (KnownComputer) -> KnownComputer) = copy(computers = computers.map { if (it.id == id) f(it) else it })

    private companion object { val WAYS = listOf("direct:", "iroh://") }
}
