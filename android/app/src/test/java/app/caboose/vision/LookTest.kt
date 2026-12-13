package app.caboose.vision

import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.agent.Fixtures
import app.caboose.data.Settings
import app.caboose.data.one
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class LookTest {
    private val t0 = 1_000_000L
    private val on = Look.cameraOn(t0)

    @Test fun cameraStartsOffAndShowsNoIndicator() {
        assertEquals(Indicator.Off, Look.indicator(LookState()))
        assertNull(Look.look(LookState(), t0))
        assertFalse(Look.captureForTurn(LookState(everyTurn = true)))
    }

    @Test fun indicatorFollowsTheCameraAndTheSend() {
        assertEquals(Indicator.On, Look.indicator(on))
        assertEquals(Indicator.Sending, Look.indicator(Look.beginSend(on, t0)))
        assertEquals(Indicator.On, Look.indicator(Look.endSend(Look.beginSend(on, t0), true)))
        assertEquals(Indicator.Off, Look.indicator(Look.cameraOff(on)))
    }

    @Test fun lookHoldsOneFrameAndReplacesIt() {
        val a = Look.look(on, t0 + 1000)!!
        assertEquals(t0 + 1000, a.frameAt)
        assertNotNull(Look.chip(a))
        assertNull(Look.look(a, t0 + 1100))
        assertEquals(t0 + 3000, Look.look(a, t0 + 3000)!!.frameAt)
    }

    @Test fun lookIsRateLimited() {
        val a = Look.look(on, t0 + 1000)!!
        assertNull(Look.look(a, t0 + 1000 + Look.MIN_GAP_MS - 1))
        assertNotNull(Look.look(a, t0 + 1000 + Look.MIN_GAP_MS))
    }

    @Test fun noLookWhileSending() = assertNull(Look.look(Look.beginSend(on, t0), t0 + 5000))

    @Test fun aFrameExpiresAfterSixtySeconds() {
        val a = Look.look(on, t0 + 1000)!!
        assertTrue(Look.heldFrameUsable(a, t0 + 1000 + Look.FRAME_TTL_MS))
        assertFalse(Look.heldFrameUsable(a, t0 + 1001 + Look.FRAME_TTL_MS))
        val (b, note) = Look.tick(a, t0 + 1001 + Look.FRAME_TTL_MS)
        assertNull(b.frameAt); assertEquals(LookNotice.FrameDropped, note)
        assertTrue(b.camera)
    }

    @Test fun sendingConsumesTheFrame() {
        val s = Look.beginSend(Look.look(on, t0 + 1000)!!, t0 + 2000)
        assertNull(s.frameAt); assertNull(Look.chip(s))
        assertEquals(1, Look.endSend(s, true).sent)
        assertEquals(0, Look.endSend(s, false).sent)
    }

    @Test fun everyTurnCapturesOnlyWithTheCameraOnAndIdle() {
        val e = Look.setEveryTurn(on, true)
        assertTrue(Look.captureForTurn(e))
        assertFalse(Look.captureForTurn(Look.beginSend(e, t0)))
        assertFalse(Look.captureForTurn(Look.setEveryTurn(on, false)))
        assertFalse(Look.setEveryTurn(LookState(), true).everyTurn)
    }

    @Test fun idleCameraTurnsItselfOffAndNothingWasSent() {
        assertEquals(on to null, Look.tick(on, t0 + Look.AUTO_OFF_MS - 1))
        val (s, note) = Look.tick(on, t0 + Look.AUTO_OFF_MS)
        assertFalse(s.camera); assertEquals(LookNotice.AutoOff, note)
    }

    @Test fun aLookRestartsTheIdleClock() {
        val a = Look.look(on, t0 + 200_000)!!
        assertTrue(Look.tick(a, t0 + Look.AUTO_OFF_MS).first.camera)
    }

    @Test fun turningTheCameraOffDropsEverythingButTheCount() {
        val s = Look.cameraOff(Look.setEveryTurn(Look.look(on, t0 + 1000)!!, true).copy(sent = 2))
        assertEquals(LookState(sent = 2), s)
    }

    @Test fun theStoredTurnCarriesAMarkerNotTheImage() {
        assertEquals("what is this\n[Looked at 1 frame]", Look.stored("what is this", true))
        assertEquals("what is this\nWith a picture from the camera.", Look.shown(Look.stored("what is this", true))); assertEquals("hi", Look.shown("hi"))
        assertEquals("what is this", Look.stored("what is this", false))
    }

    // ----- frame size and quality -----

    @Test fun targetCapsTheLongEdgeAndKeepsAspect() {
        assertEquals(1024 to 768, Frame.target(4000, 3000))
        assertEquals(768 to 1024, Frame.target(3000, 4000))
        assertEquals(640 to 480, Frame.target(640, 480))
        assertEquals(1024 to 1024, Frame.target(1024, 1024))
        assertEquals(1024 to 1, Frame.target(100_000, 10))
    }

    @Test fun sampleKeepsTheLongEdgeAtOrAboveTheTarget() {
        assertEquals(1, Frame.sample(1500, 1000))
        assertEquals(2, Frame.sample(2048, 1536))
        assertEquals(2, Frame.sample(4032, 3024))
        assertEquals(4, Frame.sample(4500, 3000))
        assertEquals(1, Frame.sample(800, 600))
    }

    @Test fun encodeStartsAtEightyAndStepsDownOnlyWhenTooBig() {
        val tried = mutableListOf<Int>()
        val out = Frame.encode { q -> tried += q; ByteArray(if (q >= 70) Frame.MAX_BYTES + 1 else 1000) }
        assertEquals(listOf(80, 70, 60), tried); assertEquals(1000, out.size)
        tried.clear(); Frame.encode { q -> tried += q; ByteArray(10) }
        assertEquals(listOf(80), tried)
    }

    @Test fun encodeReturnsTheLastAttemptWhenNothingFits() {
        val out = Frame.encode { q -> ByteArray(Frame.MAX_BYTES + q) }
        assertEquals(Frame.MAX_BYTES + 50, out.size)
    }

    // ----- capability gating -----

    @After fun reset() { Catalog.models = emptyList() }

    @Test fun nothingIsHiddenWhileTheModelListIsUnloaded() {
        Catalog.models = emptyList()
        assertTrue(Caps.of(Catalog.models, Settings()).vision)
    }

    @Test fun lookIsHiddenWhenNoModelReadsImages() {
        Catalog.models = Fixtures.models().filter { it.id != "vision" }
        assertFalse(Caps.of(Catalog.models, one(chatModel = "local-think")).vision)
    }

    @Test fun lookIsShownWithAVisionAliasOrAVisionChatModel() {
        Catalog.models = Fixtures.models()
        assertTrue(Caps.of(Catalog.models, one(chatModel = "local-think")).vision)
        assertTrue(Caps.of(Catalog.models, one(chatModel = "cloud-see")).vision)
    }

    @Test fun autoOffCountsTheFramesThatWereSent() {
        val on = Look.cameraOn(0)
        val sent = Look.endSend(Look.beginSend(on, 1_000), true)
        val (off, n) = Look.tick(sent, 1_000 + Look.AUTO_OFF_MS)
        assertEquals(LookNotice.AutoOff, n)
        assertEquals("Camera off after 5 minutes without a look. 1 picture was sent before that.", Look.autoOffLine(off))
        assertEquals("Camera off after 5 minutes without a look.", Look.autoOffLine(Look.tick(on, Look.AUTO_OFF_MS).first))
    }
}
