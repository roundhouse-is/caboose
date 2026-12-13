package app.caboose.audio

import app.caboose.surfaces.Mic
import app.caboose.ui.LivePhase
import app.caboose.ui.micOf
import org.junit.Assert.*
import org.junit.Test

class CaptureTest {
    private fun loud(b: ByteArray): Int { for (i in b.indices step 2) { b[i] = 0; b[i + 1] = if (i % 4 == 0) 64 else -64 }; return b.size }
    private fun quiet(b: ByteArray): Int { b.fill(0); return b.size }
    private fun run(muted: () -> Boolean = { false }, vad: Boolean = true, read: (ByteArray) -> Int): ByteArray? {
        var reads = 0
        return capture({ check(reads++ < 5_000) { "never ended" }; read(it) }, { true }, muted, vad, { false }, 60) { }
    }

    @Test fun speechEndsOnTheSilenceAfterIt() {
        var n = 0
        val pcm = run { b -> n++; if (n in 10..30) loud(b) else quiet(b) }
        assertNotNull(pcm); assertEquals(30 + 22, n)
    }
    /** [level] is the share of full scale. */
    private fun at(level: Float, b: ByteArray): Int { val v = (level * 32767).toInt(); for (i in b.indices step 2) { val x = if (i % 4 == 0) v else -v; b[i] = x.toByte(); b[i + 1] = (x shr 8).toByte() }; return b.size }

    @Test fun speechFromTheFirstMomentIsHeard() {
        var n = 0
        val pcm = run { b -> n++; at(if (n <= 20) (if (n % 7 == 0) 0.04f else 0.2f) else 0.004f, b) }
        assertNotNull("deaf to somebody who starts at once", pcm); assertTrue("ended at $n", n in 40..46)
        n = 0; assertNotNull("one short word", run { b -> n++; at(if (n <= 7) 0.15f else 0.004f, b) }); assertTrue("ended at $n", n <= 32)
    }
    @Test fun aNoisyRoomIsNotSpeech() {
        var n = 0
        assertNull(run { b -> n++; at(if (n <= 2) 0f else 0.06f + 0.02f * (n % 3), b) }); assertEquals(241, n)
        n = 0; assertNull("a click", run { b -> n++; at(if (n <= 3) 0.3f else 0.004f, b) })
    }
    @Test fun speechInANoisyRoomStillEnds() {
        var n = 0
        assertNotNull(run { b -> n++; at(if (n in 30..60) (if (n % 6 == 0) 0.06f else 0.3f) else 0.06f, b) }); assertTrue("ended at $n", n == 59 + 22)
    }
    @Test fun aLongSentenceIsNotCut() {
        var n = 0
        assertNotNull(run { b -> n++; at(if (n in 10..300) (if (n % 9 < 2) 0.02f else 0.1f + 0.05f * (n % 4)) else 0.004f, b) }); assertTrue("ended at $n", n in 318..322)
    }

    /** Mute while you speak: the recording ends now and nothing of it is kept. */
    @Test fun aMuteEndsARecordingThatIsUnderWay() {
        var n = 0
        assertNull(run(muted = { n >= 20 }) { b -> n++; if (n > 8) loud(b) else quiet(b) })
        assertEquals(20, n)
    }
    @Test fun aMicrophoneThatFailsIsAnErrorAndNotSilence() {
        var n = 0
        val e = runCatching { run { b -> if (++n < 5) quiet(b) else -6 } }.exceptionOrNull()
        assertTrue("$e", e is MicException)
    }
    @Test fun theNotificationNeverSaysListeningUnlessTheMicrophoneIsOpen() {
        for (p in LivePhase.entries) for (m in listOf(true, false))
            assertEquals("$p $m", p == LivePhase.Listening && !m, "in use" in micOf(p, m).line)
        assertEquals(Mic.Failed, micOf(LivePhase.Error, muted = true))
        assertEquals(Mic.Muted, micOf(LivePhase.Speaking, muted = true))
    }
}
