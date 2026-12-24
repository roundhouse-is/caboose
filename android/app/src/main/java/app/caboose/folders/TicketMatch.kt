package app.caboose.folders

/**
 * Which rides and which person a code is for. This is the one place that decides it, and it asks only what the paper of the code says itself:
 * its rides and people, in the order and with the times that it prints. What was moved, cancelled, replaced, taken out or read with doubt
 * comes after that, see [BoardingPasses]. A code that is not clear here names no train and nobody.
 */
internal object TicketMatch {
    /**
     * A ride as the paper has it. [own] is false for one that only its mail, or another file of that mail, gave: a file does not repeat it.
     * [split] is true when the paper was read as one entry for each person: then the leg has them all, and nothing says how the codes go.
     */
    class Ride(val entry: FolderEntry, val leg: Leg, val covered: Boolean, val own: Boolean, val split: Boolean = false)

    /**
     * [rides] are those that the paper prints, or may print when it is not [whole]. [mixed] is true when it has a booking of its own that is
     * no ride, and that may have a code too.
     */
    class Printed(val rides: List<Ride>, val whole: Boolean, val mixed: Boolean) {
        val paid = rides.filter { it.covered }
        /** Every ride and what it says of its people was read from the paper itself, and it has nothing else. */
        val read = whole && !mixed && rides.all { it.own && !it.split && FolderCheck.date(it.entry.value) != null }
    }

    /** All of [rides], or the one person at the place [rider] in each. Null for [rider] is everyone. */
    class Share(val rides: List<Ride>, val rider: Int? = null)

    fun printed(paper: FolderMail, state: FolderState): Printed {
        val rows = state.mails.filter { it.id == paper.id || paper.file != 0L && it.file == paper.file && it.isPaper }.map { it.id }.toSet()
        val own = rides(state, rows, true); val mixed = others(state, rows).isNotEmpty()
        if (paper.part == 0L) return Printed(own, own.isNotEmpty(), mixed)
        // `FolderPapers.fit` leaves out of a file what its mail or another file of it gave before.
        val beside = state.mails.filter { it.part == paper.part }.map { it.id }.toSet() + paper.part - rows
        val left = rides(state, beside, false).filter { b -> own.none { same(it.entry, b.entry) } }
        // Beside such a booking the paper may be for that one, so only its own words tell.
        val others = others(state, beside)
        if (own.isEmpty() && left.size == 1 && others.isEmpty() && !mixed) return Printed(left, true, false)
        val text = FolderPapers.speaker(paper, state.mails).text
        // A voucher for a room, a car, a table or an event is no ticket for the train of its mail, unless it prints when that train leaves.
        if (own.isEmpty() && mixed && left.none { stands(it, text) == true }) return Printed(emptyList(), false, true)
        // That a day is missing in the words says something only when the days that must be there are found in them.
        val day = { e: FolderEntry -> PlanCheck.dayIn(e.value, text) }
        val legible = if (own.isEmpty()) (left.map { it.entry } + others).any(day) else own.all { day(it.entry) }
        val there = left.associateWith { if (legible) stands(it, text) else null }
        return Printed((own + left.filter { there[it] != false }).sortedBy { it.entry.id }, there.values.none { it == null }, mixed)
    }

    /** The code at the place [i] of [codes], or null when it is not clear what it is for. */
    fun share(i: Int, codes: Int, paper: Printed): Share? {
        val rides = paper.paid
        if (rides.isEmpty()) return null
        if (codes == 1) return if (paper.whole) Share(rides) else null
        val people = rides.map { it.leg.people }
        if (!paper.read || people.any { it.isEmpty() }) return null
        val most = people.maxOf { it.size }
        val alike = people.map { l -> l.map { Leg.plain(it.name) } }.distinct().size == 1
        val inTime = rides.zipWithNext().all { (a, b) -> a.entry.value <= b.entry.value }
        return when {
            codes == rides.size -> if (most != codes && inTime) Share(listOf(rides[i])) else null
            codes == most && alike && people[0].none { it.name.isBlank() } -> Share(rides, i)
            else -> null
        }
    }

    /** The rides that the mails [from] gave, in the order they were read, also those that the person took out. */
    private fun rides(state: FolderState, from: Set<Long>, own: Boolean): List<Ride> {
        val out = ArrayList<Ride>()
        for (e in Leg.once(written(state, from)).sortedBy { it.id }) {
            val leg = Leg.of(e)?.takeIf { it.moves } ?: continue
            val twin = out.indexOfFirst { same(it.entry, e) }
            if (twin < 0) { out += Ride(e, leg, !leg.notCovered, own); continue }
            out[twin] = out[twin].let { r ->
                val all = (r.leg.people + leg.people).distinctBy(::person)
                val more = r.leg.people.map(::person).toSet() != leg.people.map(::person).toSet()
                Ride(r.entry, if (more) r.leg.copy(people = all) else r.leg, r.covered && !leg.notCovered, own, r.split || more)
            }
        }
        return out
    }

    /** One without a name is known by the seat. */
    private fun person(r: Rider) = Leg.plain(r.name).ifEmpty { "seat ${r.seat}" }

    /** The bookings of the mails [from] that are no ride. */
    private fun others(state: FolderState, from: Set<Long>) = written(state, from).filter { Leg.of(it)?.moves == false }

    /** The bookings that the mails [from] gave, with the times that they gave. */
    private fun written(state: FolderState, from: Set<Long>) =
        state.writtenBookings.filter { it.source == FolderEntry.MAIL && it.sourceId in from }.map { if (it.was.isEmpty() || it.value.isEmpty()) it else it.copy(value = it.was) }

    private fun same(a: FolderEntry, b: FolderEntry) = Leg.rank(a, b) > 0 && Bookings.sameStart(a.value, b.value)

    /** Whether the day and the time of [ride] stand in the words of the paper. Null when only the day does. */
    private fun stands(ride: Ride, text: String): Boolean? {
        if (!PlanCheck.dayIn(ride.entry.value, text)) return false
        return if (FolderCheck.time(ride.entry.value)?.let { FolderCheck.clock(text, it) } == true) true else null
    }
}
