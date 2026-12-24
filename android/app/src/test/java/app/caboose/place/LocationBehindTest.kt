package app.caboose.place

import android.Manifest
import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.weather.WeatherTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** With Caboose off the screen, only a trip that the person asked to follow lets a tool read the position. Directions does not. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LocationBehindTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val there = Target(Spot(54.60, 10.14), "Kestrel Cars")

    @Before fun up() {
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { if ("lat=" in request.path.orEmpty()) asked += request.path!!; return MockResponse().setResponseCode(500) } }
        server.start(); prefs.update { it.copy(weatherUrl = server.url("/").toString()) }
        shadowOf(ctx).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(ctx.getSystemService(LocationManager::class.java)).run {
            setLocationEnabled(true); setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
            setLastKnownLocation(LocationManager.NETWORK_PROVIDER, Location(LocationManager.NETWORK_PROVIDER).apply { latitude = 54.32; longitude = 10.14; accuracy = 60f; time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
        }
    }
    @After fun down() { TripFollow.trip.value = null; prefs.update { it.copy(weatherUrl = "") }; server.close() }

    private fun follow(booking: Booking?) { TripFollow.trip.value = Trip(there, 300.0, Long.MAX_VALUE, booking) }
    private fun says(def: ToolDef, attended: Boolean): String {
        // The tools ask the main thread, which is this one.
        val said = CoroutineScope(Dispatchers.IO).async { runCatching { def.run(buildJsonObject { }, ToolEnv(ctx, AppDb.get(ctx), prefs, show = {}, attended = attended)) }.fold({ it }, { "${it.message}" }) }
        while (!said.isCompleted) { shadowOf(Looper.getMainLooper()).idle(); Thread.yield() }
        return runBlocking { said.await() }
    }
    private val location = PlaceTools.all.first { it.name == PlaceTools.READ }

    @Test fun directionsGivesTheLocationToolNothing() { follow(Booking(1, "k")); assertEquals(LocationAccess.NOT_SHOWN, says(location, attended = true)) }
    @Test fun directionsGivesTheWeatherToolNothing() { follow(Booking(1, "k")); val s = says(WeatherTool.def, attended = true); assertTrue(s, LocationAccess.NOT_SHOWN in s); assertEquals(emptyList<String>(), asked.toList()) }
    @Test fun directionsGivesAScheduledRunNothing() {
        follow(Booking(1, "k")); assertEquals(LocationAccess.NOT_SHOWN, says(location, attended = false))
        val s = says(WeatherTool.def, attended = false); assertTrue(s, "A scheduled run has no position" in s)
        assertEquals(emptyList<String>(), asked.toList())
    }
    @Test fun aTripThatThePersonAskedForStillDoes() { follow(null); val s = says(location, attended = true); assertFalse(s, LocationAccess.NOT_SHOWN in s); assertTrue(s, "54.32" in s) }
}
