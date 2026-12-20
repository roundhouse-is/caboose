package app.caboose.folders

/**
 * The setup of a trip: how many steps a new one has, and what the card on top of its page asks after the first look. Pure, so both
 * phones give the same from the cases in `trips.json`. See "Setup" in `docs/design/trip-folder.md`.
 */
object TripSetup {
    /** The steps of a new trip: the line and where to look, and Where to? only when the line names no [place]. */
    fun steps(place: String?): Int = if (place.isNullOrBlank()) 3 else 2

    /** The button that ends the steps: it searches the mail that was picked, or only makes the folder when no mailbox was. */
    fun go(mail: Boolean): String = if (mail) "Find my bookings" else "Make the folder"

    /** The calendar switch: what turning it on does, and the line under it. */
    const val CALENDAR = "Read your calendar for the trip's days"
    const val CALENDAR_NOTE = "Caboose reads only events inside the trip's days, on this phone."

    /** The card after Not sure yet says only that: the days and their source are on the trip card under it. */
    const val KNOWN = "The days are now known, shown below."

    /** What the card asks. */
    sealed interface Card {
        /** When? with a day range and Not sure yet. */
        data object When : Card
        /** The card's one return after Not sure yet: the days a booking or the calendar gave, with Keep these and Change. */
        data class Known(val words: String) : Card
    }

    /** The card for [frame] once the folder had its first look ([looked]), or null when every part is known or was let be. */
    fun card(data: TripData, frame: TripFrame?, looked: Boolean): Card? {
        if (!looked || data.not) return null
        val days = frame?.first != null && !frame.month
        if (!days) return if (data.unsure) null else Card.When
        if (data.unsure && !data.returned && frame.days != TripFrame.SET) return Card.Known(KNOWN)
        return null
    }
}
