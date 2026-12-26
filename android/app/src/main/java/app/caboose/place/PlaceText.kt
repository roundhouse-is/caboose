package app.caboose.place

import app.caboose.mail.MailText
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

/** A point on the earth, in degrees. */
data class Spot(val lat: Double, val lon: Double)

/** One answer of the positioning. [within] is the radius in metres Android gives for it, [speed] is in metres a second and -1 when unknown. */
data class Fix(val spot: Spot, val within: Float, val ageMs: Long, val speed: Float = -1f, val course: Float = -1f)

/** A place by name. [line] is the full address, [area] what is safe to put in a search: no street and no number. */
data class Place(val line: String, val area: String)

/** A place somebody asked about: where it is and what the address lookup calls it. */
data class Target(val spot: Spot, val name: String)

/** Where an address is, with its time zone, which is blank when the lookup does not say it for sure. */
data class Located(val spot: Spot, val zone: String = "", /** ISO 3166, blank when it is not known. */ val country: String = "")

/** A town the geocoder knows, with its region: a state, province or country. */
data class Town(val spot: Spot, val name: String, val region: String)

/** The sums and the words of a position. Models are poor at both, so they are done here. */
object PlaceText {
    /** Android blurs an approximate position to about this. */
    const val ROUGH_M = 1_000f
    /** What coordinates are called, which have no name. */
    const val POINT = "that point"
    private const val EARTH_M = 6_371_008.8
    private const val SEARCH = "In a web search or a page address use the town or area, not the coordinates."
    private val day = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH)
    private val points = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")

    /** Great-circle distance in metres. */
    fun distance(a: Spot, b: Spot): Double {
        val p1 = Math.toRadians(a.lat); val p2 = Math.toRadians(b.lat)
        val h = sin((p2 - p1) / 2).pow(2) + cos(p1) * cos(p2) * sin(Math.toRadians(b.lon - a.lon) / 2).pow(2)
        return 2 * EARTH_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Where to look at the start to see [b], in degrees from north. */
    fun bearing(a: Spot, b: Spot): Double {
        val p1 = Math.toRadians(a.lat); val p2 = Math.toRadians(b.lat); val d = Math.toRadians(b.lon - a.lon)
        return (Math.toDegrees(atan2(sin(d) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(d))) + 360) % 360
    }

    fun compass(deg: Double): String = points[(deg / 45).roundToInt().mod(8)]

    /** Never finer than it is worth: 10 m steps, then 100 m, then whole kilometres. */
    fun length(m: Double): String = when {
        m < 10 -> "less than 10 m"
        m < 995 -> "${(m / 10).roundToInt() * 10} m"
        m < 99_950 -> "%.1f km".format(Locale.ENGLISH, m / 1000)
        else -> "${(m / 1000).roundToInt()} km"
    }

    fun age(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        fun n(v: Long, w: String) = "$v $w${if (v == 1L) "" else "s"} ago"
        return when { s < 10 -> "just now"; s < 60 -> "$s seconds ago"; s < 3600 -> n(s / 60, "minute"); s < 86_400 -> n(s / 3600, "hour"); else -> n(s / 86_400, "day") }
    }

    /** As many decimals as the position is worth: five are a metre, two are a kilometre. */
    fun coords(s: Spot, within: Float = 0f): String = (if (within >= ROUGH_M) "%.2f, %.2f" else "%.5f, %.5f").format(Locale.ENGLISH, s.lat, s.lon)

    private val pair = Regex("""^\(?\s*(?:geo:)?([-+]?\d{1,3}(?:\.\d+)?)\s*[,; ]\s*([-+]?\d{1,3}(?:\.\d+)?)\s*\)?$""")
    /** "47.3769, 8.5417", or null when [s] is the name of a place. */
    fun spot(s: String): Spot? = pair.find(s.trim())?.destructured?.let { (a, b) -> Spot(a.toDouble(), b.toDouble()) }?.takeIf { abs(it.lat) <= 90 && abs(it.lon) <= 180 }

    /** Whether to stop looking. At first only a sharp position will do, later any that tells the street, at the end whatever there is. */
    fun enough(within: Float, waitedMs: Long, precise: Boolean): Boolean = !precise || within <= when { waitedMs < 7_000 -> 25f; waitedMs < 12_000 -> 60f; else -> 200f }

    /** Addresses come from a lookup service, so they stay on one line. */
    fun flat(s: String, max: Int = 160) = MailText.clean(s).replace(Regex("\\s+"), " ").trim().let { if (it.length <= max) it else it.take(max - 1).trimEnd() + "…" }

    /** [late]: no new position came in time and [f] is the last one Android had. */
    fun here(f: Fix, p: Place?, precise: Boolean, late: Boolean, now: ZonedDateTime): String = buildList {
        val rough = !precise || f.within >= ROUGH_M
        if (late) add("No new position came in time, which is common indoors. This is the last one the phone had, from ${age(f.ageMs)}. Tell the user how old it is: they may have moved since.")
        if (p != null && !rough && p.line.isNotBlank()) add((if (f.within > 60) "Near: " else "Here: ") + p.line)
        if (p != null && p.area.isNotBlank()) add("Area: ${p.area}")
        if (p == null) add("No address: this phone could not look one up. The coordinates are right.")
        add("Position: ${coords(f.spot, if (rough) maxOf(f.within, ROUGH_M) else f.within)}, right to about ${length(maxOf(f.within, 10f).toDouble())}" + (if (late) "." else ", ${age(f.ageMs)}."))
        if (!precise) add("Android gives Caboose only the approximate location, so the street is not known. The user can allow the precise one on the Tools tab: Location, under Android access.")
        if (f.speed >= 1.5f && !late) add("Moving at about ${(f.speed * 3.6).roundToInt()} km/h" + (if (f.course >= 0) " towards the ${compass(f.course.toDouble())}." else "."))
        if (!rough && f.within <= 100) add("Link to share in a message: https://maps.google.com/?q=${coords(f.spot).replace(" ", "")}")
        add("Time: ${day.format(now)}. $SEARCH")
    }.joinToString("\n")

    /** [from] is empty for the user's own position, which is only right to [within] metres. */
    fun way(from: String, a: Spot, to: Target, within: Float = 0f): String {
        val m = distance(a, to.spot)
        val start = from.ifEmpty { "here" }
        val sum = if (m <= within) "It is within the ${length(within.toDouble())} this position is right to, so the user is there or close by."
            else "${length(m)} in a straight line from $start, to the ${compass(bearing(a, to.spot))}. By road it is longer. maps_open shows the route and the travel time."
        return "To ${to.name} (${coords(to.spot)}): $sum"
    }
}
