package app.caboose.place

import app.caboose.agent.Builtins
import app.caboose.agent.Caps
import app.caboose.agent.ruleHits
import app.caboose.surfaces.RunTools
import org.junit.Assert.*
import org.junit.Test

class TripFollowTest {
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
}
