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
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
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
    @After fun down() { Prefs.get(app).update { before }; Catalog.forget(ModelServer.FIRST) }

    private var theme by mutableStateOf("light")
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    private fun open(vararg voices: LocalVoice, scale: Float = 1f) {
        lateinit var vm: AppVm
        page.runOnIdle { vm = AppVm(app) }
        page.setContent {
            val config = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), LocalConfiguration provides config) {
                CabooseTheme(theme) { Column(Modifier.fillMaxSize().background(C.bg)) {
                    ScreenBar("Voice", calm = true, leading = { IconBtn(Ic.Back, "Back") {} })
                    Column(Modifier.testTag("voice").verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { VoiceSettings(vm, MutableStateFlow(voices.toList())) }
                } }
            }
        }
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
            page.onNodeWithText("Speed", ignoreCase = true).performScrollTo(); shot("android-voice-$mode-$size")
            page.onNodeWithTag("voice").performTouchInput { swipeUp() }; shot("android-voice-$mode-$size-end")
        }
    }

    @Test fun shotsNormal() = pictures(1f, "normal")
    @Test fun shotsLargest() = pictures(2f, "largest")

    private fun none(words: String) = page.onAllNodesWithText(words, ignoreCase = true).fetchSemanticsNodes().let { check(it.isEmpty()) { "$words is on the page" } }

    @Test fun thePhoneThatSpeaksHasItsVoicesAndSpeed() {
        open(LocalVoice("en-a", "en-US"))
        for (words in listOf("Speed", "Who speaks", "Who listens")) page.onNodeWithText(words, ignoreCase = true).assertExists()
        page.onNodeWithText("Local has no voice.", substring = true, useUnmergedTree = true).assertExists()
        none("Your server"); none("Voice name")
    }

    @Test fun whereNobodySpeaksThereIsNothingToSetForIt() {
        open()
        page.onNodeWithText("Who listens", ignoreCase = true).assertExists()
        for (words in listOf("Speed", "Who speaks", "Your server", "Voice name")) none(words)
    }
}
