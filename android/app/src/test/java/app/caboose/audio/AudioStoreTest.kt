package app.caboose.audio

import app.caboose.audio.AudioStore.Entry
import org.junit.Assert.*
import org.junit.Test

class AudioStoreTest {
    private val day = 24L * 3600 * 1000

    @Test fun wavHeaderDescribesTheClip() {
        val w = AudioStore.wav(ByteArray(100), 24000)
        assertEquals(144, w.size)
        assertEquals("RIFF", String(w, 0, 4)); assertEquals("WAVE", String(w, 8, 4)); assertEquals("data", String(w, 36, 4))
        fun i32(at: Int) = (w[at].toInt() and 255) or ((w[at + 1].toInt() and 255) shl 8) or ((w[at + 2].toInt() and 255) shl 16) or ((w[at + 3].toInt() and 255) shl 24)
        assertEquals(136, i32(4)); assertEquals(24000, i32(24)); assertEquals(48000, i32(28)); assertEquals(100, i32(40))
    }
    @Test fun clipsOlderThanFourteenDaysGo() {
        val now = 100 * day
        val gone = AudioStore.evict(listOf(Entry("old", 10, now - 15 * day), Entry("new", 10, now - day)), now)
        assertEquals(listOf("old"), gone)
    }
    @Test fun theOldestGoFirstUntilTheFolderFits() {
        val now = 100 * day
        val files = listOf(Entry("a", 60, now - 3 * day), Entry("b", 60, now - 2 * day), Entry("c", 60, now - day))
        assertEquals(listOf("a"), AudioStore.evict(files, now, maxBytes = 120))
        assertEquals(listOf("a", "b"), AudioStore.evict(files, now, maxBytes = 60))
        assertEquals(emptyList<String>(), AudioStore.evict(files, now, maxBytes = 180))
    }
    @Test fun theLimitsAreTheSpecifiedOnes() {
        assertEquals(200L * 1024 * 1024, AudioStore.MAX_BYTES); assertEquals(14 * day, AudioStore.MAX_AGE_MS); assertEquals(2000, AudioStore.MAX_CHARS)
    }

    @Test fun aKeptSoundIsMadeInAWavBesideIt() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val m4a = dir.resolve("read_1.m4a").path
        assertEquals(dir.resolve("read_1.wav").path, AudioStore.making(m4a).path)
        assertEquals("an old clip is its own file", dir.resolve("clip_2.wav").path, AudioStore.making(dir.resolve("clip_2.wav").path).path)
        AudioStore.making(m4a).writeBytes(AudioStore.wav(ByteArray(48_000), 24_000))
        assertEquals("while it is made, the WAV plays", AudioStore.making(m4a), AudioStore.sound(m4a))
        assertEquals(24_000 to 1_000L, AudioStore.info(m4a))
        AudioStore.making(m4a).delete()
        assertEquals(java.io.File(m4a), AudioStore.sound(m4a)); assertEquals(0 to 0L, AudioStore.info(m4a))
        assertEquals("audio/mp4", AudioStore.mime(m4a)); assertEquals("audio/wav", AudioStore.mime("/a/clip.wav"))
        dir.deleteRecursively()
    }

    @Test fun aSharedSoundIsNamedAfterItsTitle() {
        val m4a = java.io.File("/a/read_774321518659.m4a")
        assertEquals("The Old Bridge.m4a", AudioStore.shareName("The Old Bridge", m4a))
        assertEquals("Rain wind & sun.m4a", AudioStore.shareName("Rain: wind & sun?", m4a))
        assertEquals("a b c.wav", AudioStore.shareName("a/b\\c.", java.io.File("/a/clip.wav")))
        assertEquals("Caboose audio.m4a", AudioStore.shareName(" ... ", m4a))
        assertEquals("Caboose audio.m4a", AudioStore.shareName("", m4a))
    }
}
