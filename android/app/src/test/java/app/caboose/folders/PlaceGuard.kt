package app.caboose.folders

import app.caboose.calendar.MomentCard
import org.junit.Assert.assertTrue

/**
 * What [first] and the other mails about it give as the place stands on [card], also when [first] itself gives none: the house or company
 * of each, and the address or else the name. An address that a mail names for the return of a car goes first.
 */
internal fun assertNamesThePlace(id: String, trip: FolderTrip, first: Moment, card: MomentCard.Card) {
    val mails = trip.moments().filter { it.stop.entry.id in card.sources && it.role == first.role }
    val lines = listOf(card.title, card.way, card.companyShown, card.placeShown, card.address).map(Leg::plain)
    fun names(name: String) = assertTrue("$id: the card does not name $name", name.isEmpty() || lines.any { Leg.plain(name) in it })
    mails.forEach { if (!it.stop.leg.moves) names(it.stop.leg.name) }
    val back = mails.filter { it.ends && it.stop.leg.type == Leg.CAR }.map { it.stop.leg.to }.filter { it.address.isNotEmpty() && it.site.isEmpty() }
    // An address that was only looked up gives way to the one that a mail has.
    if (back.isEmpty()) mails.map(::placeOf).forEach { names(if (it.address.isEmpty() || it.site.isNotEmpty() && card.found.isEmpty()) it.name else it.street) }
    else assertTrue("$id: ${card.address} is not where the car goes back", back.any { it.address == card.address })
    if (card.address.isNotEmpty()) assertAnswersThere(id, mails, card)
}

private fun placeOf(m: Moment): Spot { val l = m.stop.leg; return if (l.type == Leg.CAR) l.branch(m.ends) else if (m.ends || m.role == "arrival") l.last else l.from }

/** The telephone and the hours on [card] are of the place whose address it shows, and one that a mail gives for that place is not left out. */
private fun assertAnswersThere(id: String, mails: List<Moment>, card: MomentCard.Card) {
    val street = Leg.plain(card.address.substringBefore(','))
    fun there(s: Spot) = Leg.plain(s.street) == street
    // A mail without an address speaks of the place on the card, but for a car that may go back elsewhere only when it was picked up there.
    val same = mails.none { it.ends && it.stop.leg.type == Leg.CAR } || mails.any { there(it.stop.leg.from) }
    val spots = mails.map(::placeOf).filter { if (it.address.isEmpty() || it.site.isNotEmpty() && card.found.isEmpty()) same else there(it) }
    fun check(what: String, shown: String, given: List<String>, sure: List<String>) {
        assertTrue("$id: the $what $shown is of another place", shown.isEmpty() || shown in given)
        assertTrue("$id: the card leaves out the $what ${sure.firstOrNull()}", shown.isNotEmpty() || sure.isEmpty())
    }
    check("telephone", card.phone, spots.map { it.phone }, spots.map { it.phone }.filter { it.isNotEmpty() })
    check("hours", card.hours, spots.map { it.hours }, spots.filter { it.site.isEmpty() }.map { it.hours }.filter { it.isNotEmpty() })
}
