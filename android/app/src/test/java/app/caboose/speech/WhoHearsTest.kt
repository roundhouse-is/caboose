package app.caboose.speech

import app.caboose.MockWebServer
import app.caboose.agent.Caps
import app.caboose.agent.SavedList
import app.caboose.data.FakePrefs
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.one
import app.caboose.mail.PlainBox
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.RhModel
import app.caboose.ui.ServerLogic
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

class WhoHearsTest {
    private val s = one("http://h")
    private fun list(vararg kinds: String) = mapOf("first" to SavedList(kinds.map { RhModel(it, it, it, false) }))

    @Test fun theServerKeepsItsEarsAndThePhoneHearsWhatItCannot() {
        val hears = list("text", "audio"); val deaf = list("text")
        assertEquals(listOf(Who.Server, Who.Phone), WhoHears.now(s, hears, phone = true, down = false)); assertEquals(listOf(Who.Server), WhoHears.now(s, hears, phone = false, down = false))
        assertEquals(listOf(Who.Phone), WhoHears.now(s, deaf, phone = true, down = false)); assertEquals(emptyList<Who>(), WhoHears.now(s, deaf, phone = false, down = false))
        assertEquals("not loaded yet", listOf(Who.Server), WhoHears.now(s, emptyMap(), phone = false, down = false))
    }
    @Test fun theSystemRecognizerHearsWhereParakeetDoesNotFit() {
        val hears = list("text", "audio"); val deaf = list("text")
        // Parakeet fits: it is used, and the system recognizer is never added.
        assertEquals(listOf(Who.Server, Who.Phone), WhoHears.now(s, hears, phone = true, fits = true, system = true, down = false))
        assertEquals(listOf(Who.Phone), WhoHears.now(s, deaf, phone = true, fits = true, system = true, down = false))
        assertEquals("Parakeet fits but is not loaded", emptyList<Who>(), WhoHears.now(s, deaf, phone = false, fits = true, system = true, down = false))
        // Parakeet does not fit: the system recognizer steps in, also before any server model.
        assertEquals(listOf(Who.Server, Who.System), WhoHears.now(s, hears, phone = false, fits = false, system = true, down = false))
        assertEquals(listOf(Who.System), WhoHears.now(s, deaf, phone = false, fits = false, system = true, down = false))
        assertEquals("no system recognizer", listOf(Who.Server), WhoHears.now(s, hears, phone = false, fits = false, system = false, down = false))
        assertEquals("no system recognizer", emptyList<Who>(), WhoHears.now(s, deaf, phone = false, fits = false, system = false, down = false))
        assertEquals("the server does not answer", listOf(Who.System), WhoHears.now(s, hears, phone = false, fits = false, system = true, down = true))
        assertEquals("chosen phone", listOf(Who.System), WhoHears.now(s.copy(phoneHears = true), hears, phone = false, fits = false, system = true, down = false))
        // A phone that fits Parakeet still uses Parakeet when the person chose the phone.
        assertEquals("Parakeet chosen", listOf(Who.Phone), WhoHears.now(s.copy(phoneHears = true), hears, phone = true, fits = true, system = true, down = false))
    }
    @Test fun whoeverChoseThePhoneKeepsTheVoiceThere() {
        val hears = list("text", "audio"); val mine = s.copy(phoneHears = true)
        assertEquals(listOf(Who.Phone), WhoHears.now(mine, hears, phone = true, down = false)); assertEquals("nothing is loaded", listOf(Who.Server), WhoHears.now(mine, hears, phone = false, down = false))
        assertEquals("the server does not answer", listOf(Who.Phone), WhoHears.now(s, hears, phone = true, down = true)); assertEquals(listOf(Who.Server), WhoHears.now(s, hears, phone = false, down = true))
    }
    @Test fun thePhoneHearsTheSameRecordingWhenTheServerFails() = runBlocking {
        val busy = RhException("busy", 503); val told = mutableListOf<Exception>(); val both = listOf(Who.Server, Who.Phone)
        assertEquals("phone", WhoHears.first(both, { told += it }) { if (it == Who.Server) throw busy else "phone" }); assertEquals(listOf<Exception>(busy), told)
        assertEquals("nothing said is an answer", "", WhoHears.first(both, { fail() }) { if (it == Who.Server) "" else "phone" })
        told.clear(); assertSame("the first fault is told", busy, runCatching { WhoHears.first(both, { told += it }) { if (it == Who.Server) throw busy else throw EarFault("x") } }.exceptionOrNull()); assertTrue(told.isEmpty())
        assertTrue(runCatching { WhoHears.first(both, { }) { throw CancellationException("end") } }.exceptionOrNull() is CancellationException)
    }
    @Test fun theTitleAsksUntilAWayWasTaken() {
        for (at in listOf(EarState.At.None, EarState.At.Broken)) { assertTrue(app.caboose.ui.choosing(at)); assertEquals("How should Caboose listen?", app.caboose.ui.earTitle(at)) }
        for (at in listOf(EarState.At.Waiting, EarState.At.Loading, EarState.At.Checking, EarState.At.Ready)) { assertFalse(app.caboose.ui.choosing(at)); assertEquals("Listen on this phone", app.caboose.ui.earTitle(at)) }
    }
    @Test fun dictationAndLiveAreThereWhenThePhoneCanLearnToHear() {
        fun caps(ear: EarCan, vararg kinds: String) = Caps.of(s, list(*kinds), phone = true, ear = ear)
        caps(EarCan.Load, "text").let { assertTrue(it.stt); assertTrue(it.live); assertTrue(it.earToLoad) }
        caps(EarCan.Hear, "text").let { assertTrue(it.live); assertFalse(it.earToLoad); assertFalse(it.serverHears) }
        caps(EarCan.No, "text").let { assertFalse(it.stt); assertFalse(it.live); assertFalse(it.earToLoad) }
        Caps.of(s, list("text"), phone = true, ear = EarCan.No, system = true).let {
            assertTrue("the system recognizer makes stt true", it.stt); assertTrue("Live shows", it.live); assertFalse("no download", it.earToLoad); assertFalse("the server does not hear", it.serverHears)
        }
        assertFalse("without a system recognizer stt stays false", Caps.of(s, list("text"), phone = true, ear = EarCan.No, system = false).stt)
        caps(EarCan.Load, "text", "audio").let { assertTrue(it.stt); assertFalse("the server hears", it.earToLoad) }
        assertEquals("This phone listens and speaks.", ServerLogic.speech(caps(EarCan.Hear, "text"), null))
        assertEquals("This phone listens. Your server speaks.", ServerLogic.speech(caps(EarCan.Hear, "text", "speech"), null))
        assertEquals("This phone can listen after a download of 672 MB.", ServerLogic.speech(caps(EarCan.Load, "text"), null))
    }
    @Test fun liveSaysWhoDoesWhat() {
        assertEquals("", WhoHears.live(Who.Server, Who.Server)); assertEquals("This phone listens and speaks. Your server answers.", WhoHears.live(Who.Phone, Who.Phone))
        assertEquals("This phone listens. Your server answers and speaks.", WhoHears.live(Who.Phone, Who.Server)); assertEquals("Your server listens and answers. This phone speaks.", WhoHears.live(Who.Server, Who.Phone))
        assertEquals("Your phone's speech recognition (Google) listens. Your server answers and speaks.", WhoHears.live(Who.System, Who.Server))
        assertEquals("Your phone's speech recognition (Google) listens. This phone speaks. Your server answers.", WhoHears.live(Who.System, Who.Phone))
        for (h in Who.entries) for (s in Who.entries) assertEquals("one model does all of it", "", WhoHears.live(h, s, anytime = true))
    }
    @Test fun aPhoneThatIsTooSmallIsToldWhy() {
        val gb = 1_000_000_000L
        assertNull(EarFit.why(listOf("arm64-v8a", "armeabi-v7a"), 8 * gb, lowRam = false)); assertEquals(EarFit.CHIP, EarFit.why(listOf("armeabi-v7a"), 8 * gb, false)); assertEquals(EarFit.CHIP, EarFit.why(listOf("x86_64"), 8 * gb, false))
        assertEquals(EarFit.MEMORY, EarFit.why(listOf("arm64-v8a"), 4 * gb, false)); assertEquals(EarFit.MEMORY, EarFit.why(listOf("arm64-v8a"), 8 * gb, true))
        assertEquals("the words say what to do", "This phone has too little memory to listen by itself. That needs 6 GB. Use a server that can listen.", EarFit.MEMORY)
    }
    @Test fun aLongRecordingIsCutWhereItIsQuiet() {
        val rate = 16_000
        assertEquals(listOf(0 until 10 * rate), EarCut.parts(ShortArray(10 * rate) { 900 })); assertEquals(emptyList<IntRange>(), EarCut.parts(ShortArray(0)))
        val long = ShortArray(70 * rate) { i -> if (i in 22 * rate until 23 * rate || i in 45 * rate until 46 * rate) 0 else 5000 }
        val p = EarCut.parts(long); assertEquals(0, p.first().first); assertEquals(long.lastIndex, p.last().last); assertTrue(p.zipWithNext().all { (a, b) -> a.last + 1 == b.first })
        assertTrue(p.toString(), p.all { it.count() <= EarCut.MOST }); assertTrue("$p", p[0].last in 22 * rate until 23 * rate); assertTrue("$p", p[1].last in 45 * rate until 46 * rate)
    }
    @Test fun noiseThatBecomesAHesitationIsNothingSaid() {
        for (t in listOf("Uh", "Um.", " uh, um ", "Äh...", "")) assertEquals(t, "", EarWords.said(t))
        for (t in listOf("Uh, set a timer.", "Ja.", "Mhm.", "Um acht Uhr", "No")) assertEquals(t, EarWords.said(t))
    }
    @Test fun theLimitGrowsWithTheRecording() { assertEquals(EarLimits.hear(0) + 60_000, EarLimits.hear(60 * 32_000)); assertTrue(EarLimits.hear(5 * 32_000) <= 15_000) }
    @Test fun theLanguageHintUsesTheSettingOrLocaleAndNeverGuessesEnglish() {
        assertEquals("de", WhoHears.language("de", Locale.US))
        assertEquals("fr", WhoHears.language(" FR-ca ", Locale.GERMANY))
        assertEquals("zh", WhoHears.language("zh-Hant-TW", Locale.US))
        assertEquals("de", WhoHears.language("", Locale.forLanguageTag("de-AT")))
        assertEquals("en", WhoHears.language("   ", Locale.UK))
        assertEquals("de", WhoHears.language("DE_CH", Locale.US))
        assertEquals("he", WhoHears.language("iw-IL", Locale.US))
        assertEquals("id", WhoHears.language("in-ID", Locale.US))
        assertEquals("yi", WhoHears.language("ji", Locale.US))
        assertEquals("", WhoHears.language("", Locale.ROOT))
        for (bad in listOf("und", "zxx", "mul", "xx", "123", "e")) assertEquals(bad, "", WhoHears.language(bad, Locale.US))
    }
    @Test fun serverTranscriptionSendsLanguageOnlyWhenKnown() = MockWebServer().use { srv ->
        val wav = ByteArray(4)
        fun body(run: suspend () -> String): String {
            srv.enqueue(MockResponse().setBody("""{"text":"Hello."}"""))
            assertEquals("Hello.", runBlocking { run() })
            return srv.takeRequest().body.readUtf8()
        }
        fun hasLanguage(raw: String, code: String) = Regex("""name="language"\r\n(?:[^\r\n]+\r\n)*\r\n$code\r\n""").containsMatchIn(raw)
        val rh = Rh(one(url = srv.url("/").toString(), key = "k"), ModelJob.Stt)
        val withHint = body { rh.transcribe(wav, "transcribe", "FR_be") }
        assertTrue(withHint, hasLanguage(withHint, "fr"))
        for (blank in listOf("", "und", "xx")) assertFalse(blank, "name=\"language\"" in body { rh.transcribe(wav, "transcribe", blank) })
        val prefs = Prefs(FakePrefs(mapOf("url" to srv.url("/").toString(), "key" to PlainBox().seal("k"), "sttModel" to "transcribe")), PlainBox())
        prefs.update { it.copy(language = "de-AT") }
        val viaHear = body { WhoHears.hear(prefs, wav) {} }
        assertTrue(viaHear, hasLanguage(viaHear, "de"))
    }
}
