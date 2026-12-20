package app.caboose.ui

import android.graphics.Bitmap
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.net.Checked
import app.caboose.net.RhModel
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of the names-only probe cards, light and dark, normal and largest text. */
class Slice12ShotsTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    private val body = androidx.compose.runtime.mutableStateOf<@Composable ColumnScope.() -> Unit>({})
    private fun draw(name: String, content: @Composable ColumnScope.() -> Unit) {
        page.runOnIdle { body.value = content }
        page.waitForIdle()
        if (!shots) return
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun form(state: String) = ServerForm(null).apply {
        url = "https://rh.example.net"; at = url
        found = Checked.Listed(SavedList(models = listOf("small-9b", "mid-14b", "wide-32b").map { RhModel(it, "text", it, alias = false, tools = false) }, state = ListState.Names))
        when (state) {
            "trying" -> { busy = true; probeCard = ServerLogic.probing("small-9b", 2, 3) }
            "connected" -> { chat = "small-9b"; probeCard = ServerLogic.Card(LampTone.Green, "Connected, 3 models", "Chats now use small-9b.") }
            else -> probeNone = true
        }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) { Column(Modifier.fillMaxSize().background(C.bg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { body.value(this) } }
            }
        }
        draw("cards-$tag") {
            CheckCard(ServerLogic.probing("small-9b", 2, 3))
            CheckCard(ServerLogic.Card(LampTone.Green, "Connected, 3 models", "Chats now use small-9b."))
            CheckCard(ServerLogic.noAnswer(3, "small-9b"))
        }
        for (state in listOf("trying", "connected", "no-answer")) draw("address-$state-$tag") {
            val f = form(state)
            Display("Connect Roundhouse", 40)
            Stencil("Address", C.text2)
            Field(f.url, "", mono = true, label = "Server address") {}
            ProbeOutcome(f, serverCard(f)!!) {}
            Spacer(Modifier.weight(1f))
            PrimaryButton(if (f.busy) "Checking" else "Continue", Modifier.fillMaxWidth(), enabled = !f.busy && state == "connected") {}
        }
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
