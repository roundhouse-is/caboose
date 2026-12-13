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
