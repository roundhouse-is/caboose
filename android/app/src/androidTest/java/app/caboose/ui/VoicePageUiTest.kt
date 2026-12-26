package app.caboose.ui

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.Checked
import app.caboose.net.parseList
import app.caboose.speech.LocalVoice
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Voice in Settings on a server that only chats: what the phone can do is there, and nothing of the server that can only fail. */
class VoicePageUiTest {
    @get:Rule val page = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val url = "http://voice.example"
    private val models = """{"object":"list","data":[{"id":"chat-a","type":"chat","modalities":{"input":["text"],"output":["text"]}}]}"""
    private lateinit var before: Settings

    @Before fun up() {
        before = Prefs.get(app).value
        Prefs.get(app).update { Settings(servers = listOf(ModelServer(ModelServer.FIRST, url, "Local")), onboarded = true) }
        Catalog.put(ModelServer.FIRST, parseList(models)!!.copy(url = url, at = System.currentTimeMillis()), keep = false)
    }
    @After fun down() { Prefs.get(app).update { before }; Catalog.forget(ModelServer.FIRST); Catalog.forget("home") }

    private var theme by mutableStateOf("light")
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    private fun open(vararg voices: LocalVoice, scale: Float = 1f) {
        lateinit var vm: AppVm
        page.runOnIdle { vm = AppVm(app).withPage() }
        themed(scale) { Column(Modifier.fillMaxSize().background(C.bg)) {
            ScreenBar("Voice", calm = true, leading = { IconBtn(Ic.Back, "Back") {} })
            Column(Modifier.testTag("voice").verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { VoiceSettings(vm, MutableStateFlow(voices.toList())) }
        } }
    }
    private fun themed(scale: Float, content: @Composable () -> Unit) = page.setContent {
        val config = Configuration(LocalConfiguration.current).apply { fontScale = scale }
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), LocalConfiguration provides config) { CabooseTheme(theme, content = content) }
    }
    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(app.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun pictures(scale: Float, size: String) {
        if (!shots) return
        open(LocalVoice("en-a", "en-US", usual = true), LocalVoice("en-b", "en-GB"), LocalVoice("de-a", "de-DE", usual = true), scale = scale)
        for (mode in listOf("light", "dark")) {
            page.runOnIdle { theme = mode }
            page.onNodeWithTag("voice").performTouchInput { swipeDown() }; shot("android-voice-$mode-$size")
            page.onNodeWithTag("voice").performTouchInput { swipeUp() }; shot("android-voice-$mode-$size-end")
        }
    }

    @Test fun shotsNormal() = pictures(1f, "normal")
    @Test fun shotsLargest() = pictures(2f, "largest")
    @Test fun shotsWithAServerThatTalksNormal() { talks(); pictures(1f, "two-normal") }
    @Test fun shotsWithAServerThatTalksLargest() { talks(); pictures(2f, "two-largest") }

    /** What follows once a person picked its voice: it speaks, Live goes one at a time by choice, and its model is not there any more. */
    private fun picked(more: (Settings) -> Settings = { it }) { talks(); Prefs.get(app).update { more(it.choose(ModelJob.Tts, "talk-2b", "home")) } }
    private fun gone() { picked(); Catalog.put("home", parseList(models)!!.copy(url = "http://home.example", at = System.currentTimeMillis()), keep = false) }
    @Test fun shotsWhereTheServerSpeaksNormal() { picked(); pictures(1f, "speaks-normal") }
    @Test fun shotsWhereTheServerSpeaksLargest() { picked(); pictures(2f, "speaks-largest") }
    @Test fun shotsOneAtATimeNormal() { picked { LiveWays.choose(it, LiveWay.Turns) }; pictures(1f, "turns-normal") }
    @Test fun shotsOneAtATimeLargest() { picked { LiveWays.choose(it, LiveWay.Turns) }; pictures(2f, "turns-largest") }
    @Test fun shotsWhereItIsGoneNormal() { gone(); pictures(1f, "gone-normal") }
    @Test fun shotsWhereItIsGoneLargest() { gone(); pictures(2f, "gone-largest") }

    /** The page for adding that server, once live voice was found on it. */
    private fun adding(scale: Float, size: String) {
        if (!shots) return
        lateinit var vm: AppVm
        page.runOnIdle {
            vm = AppVm(app).withPage()
            vm.forms.of(ADD_SERVER, null).apply {
                url = "http://home.example"; at = url; name = "Home"
                found = Checked.Listed(parseList(models.replace("chat-a", "talk-2b"))!!.copy(url = url).marking(mapOf("talk-2b" to listOf("female", "male"))))
                picks[ModelJob.Live] = "talk-2b"
            }
        }
        themed(scale) { AddServerScreen(vm, ADD_SERVER, onBack = {}) {} }
        for (mode in listOf("light", "dark")) {
            page.runOnIdle { theme = mode }
            page.onNodeWithText("Use it for", ignoreCase = true).performScrollTo(); shot("android-add-$mode-$size-jobs")
            page.onNodeWithText("Live voice").performScrollTo(); shot("android-add-$mode-$size-live")
            page.onRoot().performTouchInput { swipeUp() }; shot("android-add-$mode-$size-end")
        }
    }
    @Test fun shotsWhileItIsAddedNormal() = adding(1f, "normal")
    @Test fun shotsWhileItIsAddedLargest() = adding(2f, "largest")

    /** A second server at home, whose one model talks in Live and has voices. */
    private fun talks() {
        val home = "http://home.example"
        Prefs.get(app).update { it.put(ModelServer("home", home, "Home")).choose(ModelJob.Live, "talk-2b", "home") }
        Catalog.put("home", parseList(models.replace("chat-a", "talk-2b"))!!.copy(url = home, at = System.currentTimeMillis()).marking(mapOf("talk-2b" to listOf("female", "male"))), keep = false)
    }

    @Test fun thePageSaysWhatLiveTalksWithAndOffersTheOtherVoice() {
        talks()
        open(LocalVoice("en-a", "en-US"))
        page.onNodeWithContentDescription("Talks with. talk-2b, Home.").assertExists()
        page.onNodeWithText(VoiceWords.ANYTIME).assertExists()
        none("Reads your answers aloud. None of your servers has a voice for that.")
        page.onNodeWithText("Home").performScrollTo().performClick()
        page.waitUntil(5_000) { Prefs.get(app).value.of(ModelJob.Tts).id == "home" }
    }

    private fun none(words: String) = page.onAllNodesWithText(words, ignoreCase = true).fetchSemanticsNodes().let { check(it.isEmpty()) { "$words is on the page" } }

    @Test fun thePhoneThatSpeaksHasItsVoicesAndSpeed() {
        open(LocalVoice("en-a", "en-US"))
        for (words in listOf("Speed", "Who speaks", "Who listens")) page.onNodeWithText(words, ignoreCase = true).assertExists()
        page.onNodeWithText("Reads your answers aloud. Local has no voice for that.", substring = true, useUnmergedTree = true).assertExists()
        none("Your server"); none("Voice name")
    }

    @Test fun whereNobodySpeaksThereIsNothingToSetForIt() {
        open()
        page.onNodeWithText("Who listens", ignoreCase = true).assertExists()
        for (words in listOf("Speed", "Who speaks", "Your server", "Voice name")) none(words)
    }
}
