package app.caboose.folders

import app.caboose.data.AppLock
import app.caboose.turns.End
import app.caboose.turns.Notes
import app.caboose.turns.Note
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The shared cases of lock.json for the one app lock, round 1. All names and values are invented. */
class AppLockVectorsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/lock.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = getValue(k).jsonPrimitive.boolean
    private fun JsonObject.l(k: String) = getValue(k).jsonPrimitive.long
    private fun JsonObject.a(k: String) = getValue(k).jsonArray.map { it.jsonObject }

    @Test fun shutFollowsTheSharedCases() {
        val away = doc.l("away_ms")
        assertEquals(AppLock.AWAY_MS, away)
        for (c in doc.getValue("shut").jsonObject.a("cases")) {
            val got = AppLock.shut(c.b("on"), c.b("can_lock"), c.l("opened_at"), c.l("left_at"), c.l("now"))
            assertEquals(c.s("name"), c.b("shut"), got)
        }
    }

    @Test fun whatTheLockCoversFollowsTheSharedCases() {
        for (c in doc.getValue("covers").jsonObject.a("cases")) {
            assertEquals(c.s("what"), c.b("under"), AppLock.covers(c.s("kind")))
        }
    }

    @Test fun theStartCardLineSaysWhatThePhoneHas() {
        assertEquals("Your health asks for your screen lock. Change it in Settings, Lock.", AppLock.startLine(hasScreenLock = true, on = true))
        assertNull(AppLock.startLine(hasScreenLock = true, on = false))
        assertEquals("Set a screen lock on this phone to lock your health.", AppLock.startLine(hasScreenLock = false, on = true))
        assertEquals("Set a screen lock on this phone to lock your health.", AppLock.startLine(hasScreenLock = false, on = false))
    }

    @Test fun reachesFollowTheSharedCases() {
        for (c in doc.getValue("reaches").jsonObject.a("cases")) {
            val named = c.s("ref") == "named"
            assertEquals(c.s("name") + " tool", c.b("tool_answers"), AppLock.toolAnswers(c.b("on"), c.b("can_lock"), c.b("shut"), c.b("begun"), named))
            assertEquals(c.s("name") + " tail", c.b("tail_joins"), AppLock.tailJoins(c.b("on"), c.b("can_lock"), c.b("shut"), c.b("begun"), named))
        }
    }

    @Test fun lockedToolReplyAndLibraryRowUseTheSpecWords() {
        assertEquals("The folder is locked. Tell the user to open it in Library and ask in the box on its page.", HealthWords.LOCKED_TOOL)
        assertEquals("Your health, locked", HealthWords.lockedLibrary("Your health"))
        assertEquals("Mum's health, locked", HealthWords.lockedLibrary("Mum's health"))
    }

    @Test fun aLockedExplainChatTitleSaysLockedReport() {
        assertEquals("Explain: locked report", HealthWords.EXPLAIN_PLACEHOLDER)
    }

    @Test fun theNoticeOfAFinishedAnswerNeverCarriesAHealthChatsWords() {
        assertEquals(Note("Your answer is ready", "", "Your answer is ready"), Notes.ended(End.Ready, "Arztbrief", locked = true))
        assertEquals(Note("Answer ready", "Trip to Oslo", "Answer ready"), Notes.ended(End.Ready, "Trip to Oslo"))
    }
}
