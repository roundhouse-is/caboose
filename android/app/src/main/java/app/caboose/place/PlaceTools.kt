package app.caboose.place

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.caboose.agent.StepText
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.obj
import app.caboose.cards.FactCard
import app.caboose.data.ModelJob
import app.caboose.net.Decide
import app.caboose.net.RhException
import app.caboose.net.Scored
import app.caboose.net.Word
import app.caboose.surfaces.PhoneStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.ZonedDateTime

/** The tools about places. Their text is fixed: a position is only ever a result. */
object PlaceTools {
    const val READ = "location_read"
    const val LABEL = "location.read"
    const val MAPS = "maps_open"
    const val FOLLOW = "trip_follow"
    /** Whether it is the user who is on the way. The model says it, and the app answers for a flight or a friend: words in the description alone kept some models from using this for the user's own train as well. */
    const val OWN_WAY = "user_on_way"
    /** Whether [said], the value of [OWN_WAY], is a clear yes. */
    fun theirs(said: String) = said.lowercase() in setOf("yes", "true")
    /** The answer for what is not the user. The iPhone app has the same words. */
    internal val OTHERS = "Not started: this sees only where this phone is." + StepText.forModel("When the user is in it or on the way there themselves, also with others or to meet somebody, call this again now with user_on_way yes. Otherwise nothing can be started: this sees only where this phone is, so it cannot follow a flight, a train or a person that the user waits for. Use a tool of a connected service that follows it, when there is one. Without one search the web for its status and times now, tell the user what you found, say plainly that you cannot follow it live or tell them when it arrives, and offer a run in the Timetable that looks again later.")
    /** Android gives no position to an app that is not on the screen, so a scheduled run is not offered these. */
    val needScreen = setOf(READ, FOLLOW)

    val all: List<ToolDef> = listOf(
        ToolDef(READ, LABEL, "Where the user is now, from the phone's GPS, and how far a place is from there. Use it for here, near me, how far, where they parked. Not when the message names the town or area it is about: take that one. Call it each time: a remembered or earlier place is not where they are now. Distances are in a straight line. " +
            "In a web search or a page address write the town or area, never the coordinates, unless the user asks for something that needs them. To remember a spot, save the address, the coordinates and the time.",
            obj("to" to "A place, an address or coordinates like 47.3769, 8.5417, to get the distance and direction to it. Leave out to only get where the user is",
                "from" to "Measure from this place instead of from the user", required = emptyList()),
            "read", "auto", "Phone") { a, env -> read(a.text("to"), a.text("from"), env) },
        ToolDef(MAPS, "maps.open", "Open the maps app with the way to a place, or with a search near the user such as pharmacies. It shows the route, travel time and turns, which you cannot see.",
            obj("to" to "Place, address or coordinates to go to", "by" to "walk, bike, transit or drive (optional)", "search" to "Instead of to: what to look for near the user, such as pharmacy", required = emptyList()),
            "phone", "ask", "Phone") { a, env -> maps(a.text("to"), a.text("by"), a.text("search"), env) },
        ToolDef(FOLLOW, "trip.follow", "Follow the user's trip and tell them with a notification when they are close to a place. Only when the user asks to be told. It works with the screen off and ends by itself. It knows the straight distance, not streets or turns. It sees only where this phone is. When they want to be told or kept posted about a flight, a train or a person that they wait for, call it with user_on_way no before you answer: it says what is possible. Without a connected service nothing follows them live: give web times, offer a Timetable run.",
            obj("to" to "Place, address or coordinates they are going to, or stop to end it", OWN_WAY to "yes only when it is the user who comes close: also in the train, bus or car that they name, with others, or to meet somebody. no when it is somebody or something else, such as a friend, a child, a flight or a train, also when they come to the user", "metres_n" to "How close is close, in metres. 300 when left out", required = listOf("to", OWN_WAY)),
            "read", "auto", "Phone") { a, env -> follow(a.text("to"), a.text(OWN_WAY), a.text("metres_n").toDoubleOrNull(), env) },
    )

    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

    private suspend fun target(ctx: Context, words: String, near: Spot?): Target = when (val f = Position.find(ctx, words, near)) {
        is Found.At -> f.to
        Found.Unknown -> throw RhException("The address lookup of this phone does not know \"${PlaceText.flat(words, 80)}\". It knows addresses and towns better than shops. Find the address first, or call this again with coordinates.")
        Found.NoLookup -> throw RhException("This phone could not look up \"${PlaceText.flat(words, 80)}\": it is offline or has no address lookup. Call this again with the coordinates of the place, like 47.3769, 8.5417.")
    }

    private suspend fun read(to: String, from: String, env: ToolEnv): String {
        val ctx = env.ctx
        if (from.isNotEmpty()) {
            if (to.isEmpty()) throw RhException("Give to as well: the place to measure to.")
            val a = target(ctx, from, null)
            val there = target(ctx, to, a.spot)
            return PlaceText.way(if (a.name == PlaceText.POINT) "there" else a.name, a.spot, there) + env.draw(card(to, there))
        }
        if (elsewhere(env)) return NAMED
        val (f, precise, late) = fix(env)
        env.progress("Looking up the address")
        val here = PlaceText.here(f, Position.place(ctx, f.spot), precise, late, ZonedDateTime.now())
        if (to.isEmpty()) return here
        // The position is already there, so a place that is not found must not lose it.
        val there = try { target(ctx, to, f.spot) } catch (e: RhException) { return "No distance. ${e.message}\n$here" }
        return PlaceText.way("", f.spot, there, f.within) + "\n" + here + env.draw(card(to, there))
    }

    /** The place that was asked for, by its name and address and never with where the user is. None for bare coordinates, which name nothing. */
    internal fun card(words: String, there: Target, now: Long = System.currentTimeMillis()): FactCard? {
        if (there.name == PlaceText.POINT || there.name.isBlank()) return null
        val asked = PlaceText.flat(words, 80); val plain = { s: String -> s.filter(Char::isLetterOrDigit).lowercase() }
        val name = if (plain(asked) in plain(there.name)) there.name.substringBefore(',').trim() else asked
        return FactCard(FactCard.PLACE, at = now, title = name, sub = (if (there.name.startsWith(name, true)) there.name.drop(name.length).trimStart(',', ' ') else there.name))
    }

    /**
     * Whether the message is about a place that it names. Models read the position for "the weather tomorrow in Vienna" as well, and then
     * Android asks the person for it. Asked only before that question, and only a clear no counts.
     */
    internal suspend fun elsewhere(env: ToolEnv, always: Boolean = false): Boolean {
        val met = Need.Position.met(env.ctx)
        if (!always && met || env.chat.isEmpty()) return false
        val l = withContext(Dispatchers.IO) { env.db.dao().messagesOnce(env.chat) }
        // In Live what was said is not in the chat yet, so the turn's own words come first. Without them, an answer after the last
        // message means that this call is about something said since.
        val m = l.indexOfLast { it.role == "user" }.takeIf { i -> i >= 0 && l.drop(i).none { it.role == "assistant" } }
        val words = env.userText.ifBlank { m?.let { l[it].content } ?: return false }.take(1_500)
        val before = l.take(m ?: l.size).lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content?.takeLast(500)
        val s = env.prefs.value
        val said = Decide.of(s).score(NEEDED, buildJsonObject { before?.let { put(BEFORE, it) }; put("message", words) }, 1_500, "interactive")
        if (said is Scored.Of) return (said.p() ?: 1.0) < CLEAR_NO
        // Android would ask now, so the chat model may say it where no decision model did.
        return !met && Decide(s.of(ModelJob.Chat), null).word(env.model.ifBlank { s.chatModel }, NEEDED, listOfNotNull(before?.let { "$BEFORE: $it" }, "message: $words").joinToString("\n"), if (env.voice) SPOKEN_MS else WORD_MS, "place.ask", "interactive") == Word.No
    }
    private const val BEFORE = "what the assistant said before"
    private const val WORD_MS = 4_000L
    /** Somebody listens to the silence, and in Live the question of Android does not hold up the answer. */
    private const val SPOKEN_MS = 1_500L
    private const val CLEAR_NO = 0.2
    private const val NEEDED = "Does the answer to the message depend on where the person is at this moment? It does when they ask about here or near them, or how far something is from them, or agree to have their position read, or ask about weather, shops or departures without naming a place. It does not when the message names the town, area or address that it is about."
    private const val NAMED = "Position not read: the message names the place that it is about. Answer for that place, and do not ask where the user is."

    internal data class Got(val at: Fix, val precise: Boolean, val late: Boolean)

    internal suspend fun fix(env: ToolEnv): Got {
        LocationAccess.ready(env.ctx, env.attended, env.voice, env.userText)
        val precise = LocationAccess.precise(env.ctx)
        if (!precise) Position.last(env.ctx, false)?.takeIf { it.ageMs <= Position.ROUGH_FRESH_MS }?.let { return Got(it, false, false) }
        env.progress("Finding your position")
        Position.now(env.ctx, precise)?.let { return Got(it, precise, false) }
        return Position.last(env.ctx, precise)?.let { Got(it, precise, true) }
            ?: throw RhException("No position after ${Position.LIMIT_MS / 1000} seconds, and the phone has no earlier one. This is common indoors. Ask the user to go near a window or outside and try again, or to say where they are.")
    }

    private suspend fun follow(to: String, ownWay: String, metres: Double?, env: ToolEnv): String {
        val ctx = env.ctx
        if (to.lowercase() in setOf("stop", "end", "cancel")) return if (TripFollow.stop(ctx)) { env.acted(); "Stopped following the trip." } else "No trip was being followed."
        if (to.isEmpty()) throw RhException("Give to: the place the user is going to.")
        if (!theirs(ownWay)) return OTHERS
        LocationAccess.ready(ctx, env.attended, env.voice, env.userText)
        if (!LocationAccess.ensure(ctx, Need.Precise, env.attended, env.voice, env.userText)) throw RhException(LocationAccess.APPROXIMATE)
        if (!LocationAccess.ensure(ctx, Need.Notices, env.attended, env.voice, env.userText)) throw RhException(LocationAccess.NO_NOTICES)
        env.progress("Finding your position")
        // A trip can start indoors: then the distance comes with the first position on the way.
        val at = Position.now(ctx, precise = true)
        return TripFollow.start(target(ctx, to, (at ?: Position.last(ctx, precise = true))?.spot), metres ?: TripFollow.NEAR_M, at, env)
    }

    private suspend fun maps(to: String, by: String, search: String, env: ToolEnv): String {
        if (to.isEmpty() && search.isEmpty()) throw RhException("Give to, or search.")
        if (to.isEmpty()) return PhoneStart.open(env.ctx, pick(env.ctx, listOf(geo(search))), "look for $search on the map", "Opened the maps app with a search for $search near the user. You do not see what it shows.")
        val way = MapLinks.directions(to, by)
        val ways = listOf(Intent(Intent.ACTION_VIEW, Uri.parse(way)).setPackage(MapLinks.GOOGLE), Intent(Intent.ACTION_VIEW, Uri.parse(MapLinks.navigation(to, by))))
        val i = pick(env.ctx, ways + geo(to))
        return PhoneStart.open(env.ctx, i, "open the way to $to", if (i.data?.scheme == "geo") "Opened the maps app at $to. The user still has to tap Directions there." else "Opened the maps app with the way to $to. You do not see the route.")
    }

    private fun geo(q: String) = Intent(Intent.ACTION_VIEW, Uri.parse(MapLinks.geo(q)))

    /** The first one an app on this phone can open. */
    private fun pick(ctx: Context, l: List<Intent>): Intent = l.firstOrNull { it.resolveActivity(ctx.packageManager) != null }
        ?: throw RhException("There is no maps app on this phone. Give the address and, if it helps, offer to open a map page in the browser with open_url.")
}

/** Addresses other apps understand. None holds where the user is: the maps app knows that itself. */
object MapLinks {
    const val GOOGLE = "com.google.android.apps.maps"
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun mode(by: String): Pair<String, String>? = when (by.lowercase()) {
        "walk", "walking", "foot", "on foot" -> "walking" to "w"
        "bike", "bicycle", "bicycling", "cycling" -> "bicycling" to "b"
        "transit", "bus", "train", "public transport" -> "transit" to ""
        "drive", "driving", "car" -> "driving" to "d"
        else -> null
    }

    /** Google Maps: the route first, not yet the navigation. */
    fun directions(to: String, by: String) = "https://www.google.com/maps/dir/?api=1&destination=${enc(to)}" + mode(by)?.let { "&travelmode=${it.first}" }.orEmpty()
    /** Google Maps with a stop at each of [places], the last of them as the end. A blank [from] is where the person is, and without [by] the app picks the way. */
    fun route(places: List<String>, from: String, by: String) = "https://www.google.com/maps/dir/?api=1" + (if (from.isEmpty()) "" else "&origin=${enc(from)}") + "&destination=${enc(places.last())}" +
        (if (places.size < 2) "" else "&waypoints=" + places.dropLast(1).joinToString("%7C", transform = ::enc)) + mode(by)?.let { "&travelmode=${it.first}" }.orEmpty()
    /** How many places a [route] takes before its end: nine in the app, and three in a browser on a phone. */
    fun most(app: Boolean) = if (app) 9 else 3
    /** Other maps apps know this one, without public transport. */
    fun navigation(to: String, by: String) = "google.navigation:q=${enc(to)}" + mode(by)?.second?.takeIf { it.isNotEmpty() }?.let { "&mode=$it" }.orEmpty()
    fun geo(q: String) = "geo:0,0?q=${enc(q)}"
}
