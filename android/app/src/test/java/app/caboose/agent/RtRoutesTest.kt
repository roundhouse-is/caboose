package app.caboose.agent

import app.caboose.data.*
import app.caboose.net.RhModel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class RtRoutesTest {
    private val s = one("http://home", "k")
    private fun lists(vararg l: RhModel) = mapOf(s.pick(ModelJob.Chat).server to SavedList(l.toList()))
    private val talk = RhModel("lfm3-audio-2b", "text", "lfm3-audio-2b", false, realtime = true)
    private val chat = RhModel("auto", "text", "auto", false)

    @After fun clear() = RtRoutes.forget()

    @Test fun onlyAModelTheListMarksIsTaken() {
        assertNull(RtRoutes.pick(s, lists(chat)))
        assertEquals("lfm3-audio-2b", RtRoutes.pick(s, lists(chat, talk))!!.model.id)
        assertTrue("Live is offered with no ear and no voice", Caps.of(s, lists(talk)).live)
    }

    @Test fun aRefusalIsNotAskedAgainForADay() {
        val r = RtRoutes.pick(s, lists(talk), now = 0)!!
        RtRoutes.refuse(r, 404, now = 0)
        assertNull(RtRoutes.pick(s, lists(talk), now = 1_000))
        assertNotNull(RtRoutes.pick(s, lists(talk), now = RtRoutes.DAY_MS))
    }

    @Test fun aBusyServerOrALostConnectionIsAskedAgainByTheNextLive() {
        for ((status, code) in listOf(503 to "http_503", 429 to "http_429", 0 to "lost", 0 to "closed")) {
            RtRoutes.refuse(RtRoutes.pick(s, lists(talk), now = 0)!!, status, code, now = 0)
            assertNotNull(code, RtRoutes.pick(s, lists(talk), now = 1_000))
        }
    }

    @Test fun aServerThatNeverAnswersIsAskedAgainOnceItsListLoads() {
        fun loaded(at: Long) = lists(talk).mapValues { it.value.copy(at = at) }
        RtRoutes.refuse(RtRoutes.pick(s, loaded(5), now = 0)!!, 0, app.caboose.realtime.RtProbe.SILENT, now = 0)
        assertNull(RtRoutes.pick(s, loaded(5), now = RtRoutes.DAY_MS * 30))
        assertNotNull(RtRoutes.pick(s, loaded(6), now = 1_000))
    }

    @Test fun aRefusedKeyIsNotAskedAgainUntilTheKeyChanges() {
        RtRoutes.refuse(RtRoutes.pick(s, lists(talk))!!, 401, now = 0)
        assertNull(RtRoutes.pick(s, lists(talk), now = RtRoutes.DAY_MS * 30))
        val other = s.put(s.main.copy(key = "new"))
        assertNotNull(RtRoutes.pick(other, mapOf(other.pick(ModelJob.Chat).server to SavedList(listOf(talk))), now = 0))
    }
}
