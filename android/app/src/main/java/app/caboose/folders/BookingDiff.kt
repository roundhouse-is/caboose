package app.caboose.folders

/**
 * The note under a booking that the mail's own details changed. [Bookings.join] takes the time of the booking details over the time that
 * the words of the mail give; this says so, in the same words on both phones, and says nothing when the two agree. Shared cases are in
 * `mail-view.json`.
 */
object BookingDiff {
    private val clock = Regex("""\b(\d{1,2}):(\d{2})\b""")

    /** The clock time in [quote] that is not the time of [value] (as 2026-12-27T10:00), or null when the words give none or agree. */
    fun said(value: String, quote: String): String? {
        val used = value.substringAfter('T', "").take(5).takeIf { it.length == 5 } ?: return null
        val given = clock.findAll(quote).map { "%02d:%s".format(it.groupValues[1].toInt(), it.groupValues[2]) }.toList()
        return if (given.isEmpty() || used in given) null else given.first()
    }

    fun line(value: String, quote: String, noun: String = "trip"): String? {
        val said = said(value, quote) ?: return null
        return "The text of the mail says $said. The $noun uses ${value.substringAfter('T').take(5)}, from the booking details sent with the mail."
    }
}
