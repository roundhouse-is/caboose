package app.caboose.speech

import app.caboose.audio.AudioStore
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class PhoneVoicesTest {
    private val own = listOf("en-US", "de-DE", "en-GB").map(Locale::forLanguageTag)
    private val all = listOf(LocalVoice("fr-a", "fr-FR", pitch = 200f), LocalVoice("de-b", "de-DE", pitch = 105f), LocalVoice("de-c", "de-DE", usual = true, pitch = 210f), LocalVoice("de-a", "de-AT", pitch = 180f),
        LocalVoice("gb-a", "en-GB", pitch = 220f), LocalVoice("us-b", "en-US", pitch = 230f), LocalVoice("us-c", "en-US", usual = true, pitch = 120f), LocalVoice("au-a", "en-AU", pitch = 200f))
    private fun pick(l: String?, chosen: Map<String, String> = emptyMap(), from: List<LocalVoice> = all) = PhoneVoices.pick(from, l?.let(Locale::forLanguageTag), own, chosen)?.id

    @Test fun aTextIsReadInItsOwnLanguage() {
        assertEquals("de-c", pick("de")); assertEquals("us-c", pick("en-GB")); assertEquals("fr-a", pick("fr")); assertNull("never in the voice of another language", pick("ml"))
        assertEquals("the phone's own when nobody knows", "us-c", pick(null)); assertNull(pick(null, from = emptyList())); assertEquals("fr-a", pick(null, from = all.take(1)))
    }
    @Test fun theChosenVoiceOfALanguageCountsWhileItIsThere() {
        assertEquals("de-a", pick("de", mapOf("de" to "de-a", "en" to "gb-a"))); assertEquals("gb-a", pick("en", mapOf("en" to "gb-a"))); assertEquals("de-c", pick("de", mapOf("de" to "gone")))
    }
    @Test fun aBetterVoiceReadsInPlaceOfTheEnginesOwn() {
        val l = listOf(LocalVoice("a", "de-DE", quality = 300), LocalVoice("b", "de-DE", quality = 400), LocalVoice("c", "de-DE", quality = 500), LocalVoice("d", "de-AT", quality = 500), LocalVoice("e", "en-US", quality = 400), LocalVoice("f", "en-US", quality = 400))
        fun usual(vararg engines: String) = PhoneVoices.usual(l, engines.toSet()).filter { it.usual }.map { it.id }
        assertEquals("the best of its language and region", listOf("c", "f"), usual("a", "f")); assertEquals("one that is as good stays", listOf("c", "e"), usual("c", "e")); assertEquals(emptyList<String>(), usual())
        assertEquals("a chosen one still counts", "a", pick("de", mapOf("de" to "a"), PhoneVoices.usual(l, setOf("a"))))
    }
    @Test fun thePhonesLanguagesAndRegionsComeFirst() {
        assertEquals(listOf("en", "de", "fr"), PhoneVoices.languages(all, own)); assertEquals(listOf("us-c", "us-b", "gb-a", "au-a"), PhoneVoices.of(all, "en", own).map { it.id })
    }
    @Test fun voicesAreNamedByRegionAndHeardPitch() {
        assertEquals(listOf("German Germany, lower" to "", "German Germany, higher" to "", "German Austria" to ""), PhoneVoices.named(all, "de", own).map { it.name to it.about })
        assertEquals(listOf("French France" to ""), PhoneVoices.named(all, "fr", own).map { it.name to it.about })
        assertEquals(listOf("English US, lower" to "", "English US, higher" to "", "English UK" to "", "English Australia" to ""), PhoneVoices.named(all, "en", own).map { it.name to it.about })
        val unmeasured = all.map { if (it.language == "de") it.copy(pitch = 0f) else it }
        assertEquals(listOf("German Germany (de-c)", "German Germany (de-b)", "German Austria"), PhoneVoices.named(unmeasured, "de", own).map { it.name })
    }
    @Test fun voicesOfOneRegionComeInPitchOrder() {
        val pitches = listOf(250f, 110f, 190f, 230f, 130f, 0f)
        val us = pitches.mapIndexed { i, p -> LocalVoice("v$i", "en-US", pitch = p) } + LocalVoice("gb", "en-GB", pitch = 150f)
        assertEquals(listOf("English US, lower 1", "English US, lower 2", "English US, lower 3", "English US, higher", "English US, higher", "English US (v5)", "English UK"),
            PhoneVoices.named(us, "en", own).map { it.name })
        assertEquals(listOf("v1", "v4", "v2", "v3", "v0", "v5", "gb"), PhoneVoices.named(us, "en", own).map { it.id })
    }
    @Test fun threeLetterNamesAreTheSameLanguage() { assertEquals("de-DE", PhoneVoices.tag(Locale("deu", "DEU"))); assertEquals("en-GB", PhoneVoices.tag(Locale.UK)); assertEquals("de", PhoneVoices.tag(Locale.GERMAN)) }

    @Test fun theSoundIsWhatTheFileHolds() {
        val pcm = ByteArray(20) { it.toByte() }; val w = AudioStore.wav(pcm, 48_000)
        PhoneVoices.sound(w).let { (p, r) -> assertArrayEquals(pcm, p); assertEquals(48_000, r) }
        // An engine that did not go back to write the size.
        PhoneVoices.sound(w.copyOf().also { for (i in 40..43) it[i] = 0 }).let { (p, _) -> assertArrayEquals(pcm, p) }
        // A chunk before the sound, and two channels.
        val extra = w.copyOfRange(0, 36) + "LIST".toByteArray() + byteArrayOf(3, 0, 0, 0, 9, 9, 9, 0) + w.copyOfRange(36, w.size)
        assertArrayEquals(pcm, PhoneVoices.sound(extra).first)
        assertArrayEquals(byteArrayOf(0, 1, 4, 5, 8, 9, 12, 13, 16, 17), PhoneVoices.sound(w.copyOf().also { it[22] = 2 }).first)
        for (bad in listOf(ByteArray(0), ByteArray(60), w.copyOf(44), w.copyOf(20))) assertTrue(runCatching { PhoneVoices.sound(bad) }.exceptionOrNull() is PhoneSilent)
    }
}
