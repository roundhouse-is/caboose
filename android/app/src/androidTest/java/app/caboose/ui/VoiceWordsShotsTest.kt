package app.caboose.ui

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import app.caboose.speech.SystemEar
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Pictures of the setup found card for a chat-only server, light and dark, normal and largest text. */
class VoiceWordsShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app = ctx.applicationContext as Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    @Before fun prepare() {
        Prefs.get(ctx).update { Settings() }
        PhoneVoice.attach(ctx)
        PhoneEar.attach(ctx)
        SystemEar.attach(ctx)
        runBlocking { PhoneVoice.look().join() }
        android.util.Log.i("VoiceWordsShots", "phoneSpeaks=${PhoneVoice.ready} voices=${PhoneVoice.voices.value.size} ear=${PhoneEar.can} system=${SystemEar.available}")
    }

    private fun waitText(text: String) =
        page.waitUntil(10_000) { page.onAllNodes(hasText(text, substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        page.waitForIdle()
        if (!shots) return
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                        .setBody("""{"object":"list","data":[{"id":"qwen-2.5-7b","object":"model","modality":"text"},{"id":"llama-3.1-8b","object":"model","modality":"text"}]}""")
            }
            lateinit var vm: AppVm
            page.runOnIdle { vm = AppVm(app).withPage() }
            page.setContent {
                val d = LocalDensity.current
                val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
                CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                    CabooseTheme(theme) { SetupScreen(vm, onDone = {}) }
                }
            }
            waitText("Get started")
            page.onNodeWithText("Get started").performClick()
            waitText("Other ways")
            page.onNodeWithText("Other ways").performScrollTo().performClick()
            waitText("Type an address")
            page.onNodeWithText("Type an address").performScrollTo().performClick()
            page.waitUntil(10_000) { page.onAllNodesWithContentDescription("Server address").fetchSemanticsNodes().isNotEmpty() }
            page.onNodeWithContentDescription("Server address").performScrollTo().performTextInput(server.url("/").toString().trimEnd('/'))
            page.onNodeWithText("Connect").performClick()
            waitText("Connected, 2 models")
            waitText("Lists: chat.")
            if (scale >= 2f) {
                val fieldNode = page.onNodeWithContentDescription("Server address").fetchSemanticsNode()
                val layouts = mutableListOf<TextLayoutResult>()
                val ok = fieldNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true
                assertTrue("no text layout for Server address", ok && layouts.isNotEmpty())
                val layout = layouts.first()
                val fieldWidth = fieldNode.size.width.toFloat()
                val maxRight = (0 until layout.lineCount).maxOf { layout.getLineRight(it) }
                assertTrue(
                    "Server address clipped at scale $scale: lineCount=${layout.lineCount} maxRight=$maxRight fieldWidth=$fieldWidth layoutWidth=${layout.size.width} hasVisualOverflow=${layout.hasVisualOverflow} text=${layout.layoutInput.text.text}",
                    !layout.hasVisualOverflow && maxRight <= fieldWidth + 1f,
                )
            }
            page.onNodeWithText("Connected, 2 models", substring = true).performScrollTo()
            if (scale >= 2f) {
                page.waitForIdle()
                page.onNodeWithContentDescription("Server address").performScrollTo()
            }
            shot("setup-found-$tag")
        }
    }

    @Test fun addressFieldStripsNewlines() {
        lateinit var vm: AppVm
        page.runOnIdle { vm = AppVm(app).withPage() }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = 2f }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, 2f)) {
                CabooseTheme("dark") { SetupScreen(vm, onDone = {}) }
            }
        }
        waitText("Get started")
        page.onNodeWithText("Get started").performClick()
        waitText("Other ways")
        page.onNodeWithText("Other ways").performScrollTo().performClick()
        waitText("Type an address")
        page.onNodeWithText("Type an address").performScrollTo().performClick()
        page.waitUntil(10_000) { page.onAllNodesWithContentDescription("Server address").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("Server address").performScrollTo().performTextInput("http://localhost:60889\n")
        val node = page.onNodeWithContentDescription("Server address").fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        val ok = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true
        assertTrue("no text layout for Server address", ok && layouts.isNotEmpty())
        val text = layouts.first().layoutInput.text.text
        assertTrue("Server address kept newline: ${text.replace("\n", "\\n")}", '\n' !in text && '\r' !in text)
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
