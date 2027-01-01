package app.caboose.place

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.Builtins
import app.caboose.agent.Caps
import app.caboose.agent.ToolArgs
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolNames
import app.caboose.agent.ruleHits
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.surfaces.RunTools
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TripFollowTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private fun env() = ToolEnv(ctx, AppDb.get(ctx), Prefs.get(ctx), {}, chat = "c1")
    private val station = Spot(47.3779, 8.5403)
    private val trip = Trip(Target(station, "Zurich HB, Bahnhofplatz, 8001 Zurich"), 300.0, 0)
    private fun at(lat: Double, within: Float = 10f, age: Long = 1_000) = TripFollow.left(trip, Fix(Spot(lat, 8.5403), within, age))

    @Test fun aTripEndsCloseToThePlaceAndNotBefore() {
        val far = at(47.3869)!!; assertEquals(1_000.0, far, 5.0); assertFalse(TripFollow.close(trip, far))
        assertFalse(TripFollow.close(trip, at(47.3807)!!)); assertTrue(TripFollow.close(trip, at(47.3805)!!)); assertTrue(TripFollow.close(trip, at(47.3779)!!))
    }

    @Test fun aNotificationHasTheShortName() = assertEquals("Zurich HB", trip.short)

    @Test fun aRoughOrOldPositionSaysNothing() {
        assertNull(at(47.3779, within = 800f)); assertNull(at(47.3779, age = 60_000))
    }

    @Test fun followingIsFoundAndNotOfferedToARun() {
        for (q in listOf("tell me when I am close to the station", "let me know when we are in Bern", "follow my trip to Bern")) assertTrue(q, PlaceTools.FOLLOW in ruleHits(Builtins.all, q))
        assertFalse(PlaceTools.FOLLOW in ruleHits(Builtins.all, "tell me about trains"))
        assertFalse(PlaceTools.FOLLOW in RunTools.available(Builtins.all, Caps(), { it.defaultPerm }).map { it.name })
    }

    /** Red while only the words of the description kept a model from using it for the flight of a friend. */
    @Test fun whatIsNotTheUserIsNeverFollowed() {
        val def = PlaceTools.all.first { it.name == PlaceTools.FOLLOW }
        fun args(vararg a: Pair<String, String>) = buildJsonObject { a.forEach { (k, v) -> put(k, v) } }
        for (who in listOf("no", "", "VX 482")) {
            val said = runBlocking { def.run(args("to" to "Bremen Airport", PlaceTools.OWN_WAY to who), env()) }
            assertTrue("$who: $said", said.startsWith("Not started: ") && "cannot follow a flight, a train or a person" in said && "user_on_way yes" in said && "Timetable" in said)
        }
        assertTrue(def.description, "Timetable" in def.description)
        assertNotNull("it is asked for", ToolArgs.error(def, args("to" to "Bremen Airport"))); assertNull(ToolArgs.error(def, args("to" to "Bremen Airport", PlaceTools.OWN_WAY to "yes")))
        assertTrue(PlaceTools.theirs("Yes")); assertNull(TripFollow.trip.value)
        assertEquals("a person reads only the place", "to: Bremen Airport", ToolNames.args(args("to" to "Bremen Airport", PlaceTools.OWN_WAY to "yes").toString()))
    }
}
