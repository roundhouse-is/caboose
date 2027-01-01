package app.caboose.place

import android.Manifest
import android.app.Application
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.ContextEngine
import app.caboose.agent.MemTools
import app.caboose.agent.RtSetup
import app.caboose.agent.TempChatSwitches
import app.caboose.agent.ToolLevels
import app.caboose.agent.buildTail
import app.caboose.agent.callMessage
import app.caboose.agent.resultMessage
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderChats
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderTool
import app.caboose.net.ToolCall
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

/** The town in the tail of a message: only what the phone already has, only the town, and only for whoever allowed it. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TownNowTest {
    @get:Rule val bound: Timeout = Timeout.seconds(60)
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs get() = Prefs.get(app)
    private val was = TownNow.look to TownNow.fix
    private val saved = prefs.value
    private val home = Spot(62.47, 6.15)
    private var at: Fix? = Fix(home, 40f, 12 * 60_000L)
    private var looked = 0

    @Before fun set() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        prefs.update { ToolLevels.set(it, PlaceTools.READ, "auto") }
        TownNow.forget(); TownNow.fix = { at }
        TownNow.look = { _, s -> looked++; TownNow.Town(if (s.lat < 63) "Selvhaven" else "Kornmark", "Norway") }
    }
    @After fun back() = runBlocking {
        TownNow.look = was.first; TownNow.fix = was.second; TownNow.forget(); prefs.update { saved }
        // A folder that stays brings its tool into the chats of the next class.
        FolderDesk.dao(app).clear()
    }
    private fun line(chat: String? = "c") = runBlocking { TownNow.line(app, chat) }

    @Test fun theTownAndTheCountryAndNothingFiner() {
        assertEquals("The phone is in or near Selvhaven, Norway (12 minutes ago).", line())
        assertEquals("The phone is in or near Monaco (just now).", TownNow.words(TownNow.Town("Monaco", "Monaco"), 0))
        assertEquals("The phone is in or near Selvhaven (just now).", TownNow.words(TownNow.Town("Selvhaven", ""), 0))
    }

    @Test fun temporaryChatSuppressesTownUnlessToolsOnAndNotLocalOnly() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(app, AppDb::class.java).allowMainThreadQueries().build()
        try {
            val defaultTemp = ContextEngine(app, db, temporary = true, tempSwitches = { TempChatSwitches() })
                .tail("t1", "Hello", "", 0, here = true)
            assertFalse("Selvhaven" in defaultTemp)

            val localOnlyTemp = ContextEngine(app, db, temporary = true, tempSwitches = { TempChatSwitches(researchAndTools = true, localOnly = true, localOnlyAvailable = true) })
                .tail("t2", "Hello", "", 0, here = true)
            assertFalse("Selvhaven" in localOnlyTemp)

            val toolsOnTemp = ContextEngine(app, db, temporary = true, tempSwitches = { TempChatSwitches(researchAndTools = true, localOnly = false) })
                .tail("t3", "Hello", "", 0, here = true)
            assertTrue("Selvhaven" in toolsOnTemp)
        } finally {
            db.close()
        }
    }
    @Test fun aMoveOfAFewKilometresAsksForTheTownAgain() {
        line(); at = Fix(Spot(62.48, 6.15), 40f, 0); assertTrue("Selvhaven" in line()); assertEquals("one kilometre is the same town", 1, looked)
        at = Fix(Spot(63.43, 10.39), 40f, 0); assertTrue("Kornmark" in line()); assertEquals(2, looked)
    }
    @Test fun anOldOrVaguePositionSaysNothing() {
        for (f in listOf(null, Fix(home, 40f, 61 * 60_000L), Fix(home, 25_000f, 0))) { at = f; assertEquals("", line()) }
        assertEquals(0, looked)
    }
    @Test fun withoutAYesNothingIsRead() {
        prefs.update { ToolLevels.set(it, PlaceTools.READ, "ask") }; assertEquals("", line())
        prefs.update { ToolLevels.set(it, PlaceTools.READ, "off") }; assertEquals("", line())
        prefs.update { ToolLevels.set(it, PlaceTools.READ, "auto") }
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false); assertEquals("", line())
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION); assertEquals("", line())
        assertEquals(0, looked)
    }
    @Test fun aChatOnAHealthFolderDoesNotSayIt() = runBlocking {
        val id = FolderDesk.dao(app).insert(Folder(name = "Knee", kind = Folder.HEALTH, state = Folder.KEPT, createdAt = 1, checkedAt = 1))
        FolderChats.mark(app, "knee", FolderTool.card(FolderDesk.dao(app).one(id)!!))
        assertEquals("", TownNow.line(app, "knee")); assertNotEquals("", TownNow.line(app, "other"))
    }
    @Test fun aSlowLookupHoldsNoMessageAndIsThereForTheNext() = runBlocking {
        val gate = CompletableDeferred<Unit>(); TownNow.look = { _, _ -> looked++; gate.await(); TownNow.Town("Selvhaven", "Norway") }
        assertEquals("", TownNow.line(app, "c")); assertEquals("", TownNow.line(app, "c")); assertEquals("one lookup for both", 1, looked)
        gate.complete(Unit); assertTrue("Selvhaven" in TownNow.line(app, "c")); assertEquals(1, looked)
    }
    /** Models made "loves living in Selvhaven" of "I love it here". */
    @Test fun theTownIsNotKeptAsAFactAboutThePerson() {
        val end = "[Background. The phone is in or near Selvhaven, Norway (12 minutes ago).]"
        fun user(text: String) = buildJsonObject { put("role", "user"); put("content", text) }
        fun slip(fact: String, vararg msgs: JsonObject, tool: String = "memory_save", field: String = "text") = TownNow.slip(tool, buildJsonObject { put(field, fact) }, msgs.toList())
        assertEquals("Selvhaven is only where the phone is now, and the user did not name it. Save the fact without it.", slip("Loves living in Selvhaven.", user("I love it here\n\n$end")))
        assertNotNull(slip("Lives in Norway", user("I love it here $end"))); assertNotNull(slip("Lives in Selvhaven", user("hi $end"), tool = MemTools.SAVE, field = "content"))
        assertNull("nothing of it is in the fact", slip("Is a nurse", user("I am a nurse $end")))
        assertNull("the person said it", slip("Lives in Selvhaven", user("I live in selvhaven $end"), user("Keep that $end")))
        assertNull("no line, no town", slip("Lives in Selvhaven", user("hi")))
        assertNull("another tool", slip("Selvhaven", user("hi $end"), tool = "reminder_add"))
        fun asked(tool: String) = arrayOf(user("Remember where I parked $end"), callMessage("", listOf(ToolCall("c1", tool, "{}"))), resultMessage("c1", "4 Pier Road, Selvhaven"))
        assertNull("the position was read for it", slip("Parked at 4 Pier Road, Selvhaven", *asked("location_read"))); assertNotNull(slip("Lives in Selvhaven", *asked("weather")))
    }
    @Test fun itStandsInTheTailOfTheMessage() {
        val at = ZonedDateTime.parse("2026-12-26T14:37+01:00[Europe/Vienna]"); val here = "The phone is in or near Selvhaven, Norway (just now)."
        assertTrue(buildTail("hi", "sys", emptyList(), at, here = here).contains("Fri 1 Jan 2027. $here Write "))
        assertTrue(RtSetup.tail(at, here).endsWith("Fri 1 Jan 2027. $here]"))
        assertFalse(buildTail("hi", "sys", emptyList(), at).contains("The phone is in"))
    }
}
