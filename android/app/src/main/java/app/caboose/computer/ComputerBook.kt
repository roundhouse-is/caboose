package app.caboose.computer

/** What the phone remembers of one computer. Never print it: the state names files, folders and people. Times are seconds since 1970. */
data class KnownComputer(
    val id: String,
    /** Null until somebody there gave it one. */
    val name: String? = null,
    /** What the computer said last about this phone. */
    val access: ComputerStanding = ComputerStanding.In,
    val state: ComputerState? = null,
    /** The highest number of news that was shown or written down. */
    val shown: Long = 0,
    /** The works whose end is not whole on this phone yet, by the number of that news. */
    val ends: Map<Long, ComputerId> = emptyMap(),
    /** When it was last heard. */
    val contact: Long = 0,
    /** Set when its last word was a goodbye. */
    val goodbye: Goodbye? = null,
) {
    /**
     * The live line goes on after it, and it is the only number that the computer may get as `seen`: with it the computer forgets the files that
     * did not work, so it stays before each end that is not whole here.
     */
    val seen: Long get() = ends.keys.minOrNull()?.let { minOf(shown, it - 1) } ?: shown

    enum class Goodbye { Closed, Uninstalled }
}

/**
 * The computers of this phone, and what each message of theirs changes. It keeps nothing by itself. The iPhone app has the same rules, held
 * by `computer/book.json`. A computer that is not in the book was disconnected: a late message does not bring it back.
 */
data class ComputerBook(val computers: List<KnownComputer> = emptyList()) {
    /** [news] is what the person has not seen yet. */
    data class Heard(val book: ComputerBook, val news: ComputerNumbered? = null)

    operator fun get(id: String) = computers.firstOrNull { it.id == id }

    /** After the yes at the computer, and only then. Connected again means a new phone to the computer, so nothing of before counts. */
    fun connected(hello: ComputerHello, now: Long): ComputerBook =
        if (hello.standing != ComputerStanding.In) this
        else ComputerBook(computers.filter { it.id != hello.computer } + KnownComputer(hello.computer, hello.name, contact = now))

    fun without(id: String) = ComputerBook(computers.filter { it.id != id })

    /** It answers, so it is not closed any more. */
    fun hears(hello: ComputerHello, now: Long) = change(hello.computer) {
        it.copy(name = hello.name, access = hello.standing, contact = now, goodbye = null)
    }

    fun hears(id: String, live: ComputerLive, now: Long): Heard {
        val book = change(id) { known ->
            val c = known.copy(contact = now)
            when (live) {
                // Only a phone that is in gets a state, so this also puts it back.
                is ComputerLive.State -> c.copy(name = live.content.computer.name, access = ComputerStanding.In, state = live.content, goodbye = null)
                is ComputerLive.Standing -> c.copy(access = live.content)
                is ComputerLive.Goodbye -> c.copy(goodbye = if (live.content.removed) KnownComputer.Goodbye.Uninstalled else KnownComputer.Goodbye.Closed)
                // A work that got further comes alone, without a new state.
                is ComputerLive.Work -> c.copy(state = c.state?.let { s -> s.copy(works = s.works.map { if (it.work == live.content.work) live.content else it }) })
                is ComputerLive.News -> (live.content.news as? ComputerNews.WorkEnded)?.takeIf { live.content.n > known.shown }
                    ?.let { c.copy(ends = c.ends + (live.content.n to it.content.work)) } ?: c
                is ComputerLive.Turn -> c
            }
        }
        val news = (live as? ComputerLive.News)?.content
        return Heard(book, news?.takeIf { n -> this[id]?.let { n.n > it.shown || n.n in it.ends } == true })
    }

    /** News up to this number were shown or written down. It never goes back, also when two come in the wrong order. */
    fun shown(id: String, news: Long) = change(id) { it.copy(shown = maxOf(it.shown, news)) }

    /** Everything that the computer has of the end of this work is on the phone, see [WorkEnds]. */
    fun stored(id: String, work: ComputerId) = change(id) { c -> c.copy(ends = c.ends.filterValues { it != work }) }

    private fun change(id: String, f: (KnownComputer) -> KnownComputer) = ComputerBook(computers.map { if (it.id == id) f(it) else it })
}
