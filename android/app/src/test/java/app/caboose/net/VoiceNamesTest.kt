package app.caboose.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

/** The lists are those OpenRouter gave on 2026-12-12. */
class VoiceNamesTest {
    private val lists = Json.parseToJsonElement(javaClass.getResource("/voices.json")!!.readText()).jsonObject.mapValues { (_, v) -> v.jsonArray.map { Voice(it.jsonPrimitive.content) } }
    private fun of(model: String) = VoiceNames.of(lists.getValue(model))
    private fun one(model: String, id: String) = of(model).single { it.id == id }.let { Triple(it.name, it.about, it.language) }

    @Test fun aNameIsWhatOnlyThatVoiceHas() {
        assertEquals(Triple("Skye", "Female", ""), one("bytedance-seed/seed-tts-3-0", "multi_female_skye_v3_uranus_bigtts"))
        assertEquals(Triple("Antonioluis", "", ""), one("assemblyai/assemblyai-tts-1", "aai-antonioluis"))
        assertEquals(Triple("Aisha", "English", "en"), one("deepgram/flux-tts", "flux-aisha-en"))
        assertEquals(Triple("Klaus", "German (Germany)", "de"), one("microsoft/mai-voice-2.1", "de-DE-Klaus:MAI-Voice-2.1"))
        assertEquals(Triple("Alloy", "English (United States), female", "en"), one("hexgrad/kokoro-82m", "af_alloy"))
        assertEquals(Triple("Aussie Bloke", "English", "en"), one("minimax/speech-2.8-hd", "English_Aussie_Bloke"))
        assertEquals(Triple("Paul sad", "English", "en"), one("mistralai/voxtral-mini-tts-2603", "en_paul_sad"))
        assertEquals(Triple("Uncle fu", "", ""), one("qwen/qwen3-tts-1.7b", "uncle_fu"))
        assertEquals(Triple("Zephyr", "", ""), one("google/gemini-3.8-flash-tts", "Zephyr"))
    }
    @Test fun noTwoVoicesShareAName() = lists.forEach { (model, l) ->
        val all = VoiceNames.of(l)
        assertEquals(model, l.map { it.id }, all.map { it.id })
        assertEquals(model, l.size, all.map { it.name.lowercase() }.distinct().size)
    }
    @Test fun aNameInTwoLanguagesSaysWhich() =
        assertEquals("Grant, Czech (Czechia)", one("microsoft/mai-voice-2.1", "cs-CZ-Grant:MAI-Voice-2.1").first)
    @Test fun sameWordsInAnotherSpellingKeepTheirIds() =
        assertEquals(listOf("ann_b", "ann-b", "Cy"), VoiceNames.of(listOf("ann_b", "ann-b", "cy").map(::Voice)).map { it.name })
    @Test fun aShortListIsLeftAlone() = assertEquals(listOf("Alba", "Anna"), VoiceNames.of(listOf(Voice("alba"), Voice("anna"))).map { it.name })
    @Test fun theServersWordsComeFirst() =
        VoiceNames.of(listOf(Voice("eva", "de, en, female"))).single().let { assertEquals("German, English, female", it.about); assertEquals("de", it.language) }

    @Test fun theLanguageOfThePhoneComesFirst() {
        val all = of("microsoft/mai-voice-2.1")
        val de = VoiceNames.order(all, "de", "fr-FR-Soleil:MAI-Voice-2.1")
        assertEquals(all.size, de.size); assertEquals("fr-FR-Soleil:MAI-Voice-2.1", de[0].id); assertTrue(de.drop(1).take(all.count { it.language == "de" }).all { it.language == "de" })
        assertEquals(all, VoiceNames.order(all, "", "")); assertEquals(of("google/gemini-3.8-flash-tts"), VoiceNames.order(of("google/gemini-3.8-flash-tts"), "de", ""))
    }
    @Test fun aSearchFindsTheNameTheLanguageAndTheId() {
        val all = of("microsoft/mai-voice-2.1")
        assertTrue(VoiceNames.find(all, "german klaus").single().id.startsWith("de-DE-Klaus")); assertEquals(1, VoiceNames.find(all, "de-DE-Klaus").size); assertEquals(all, VoiceNames.find(all, " "))
    }
    @Test fun theVoiceANewInstallStartsWithHasANameWithoutAnyList() = assertEquals(listOf("Heart"), VoiceNames.of(listOf(Voice("af_heart"))).map { it.name })
}
