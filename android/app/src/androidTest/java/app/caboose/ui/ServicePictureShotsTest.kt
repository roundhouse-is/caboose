package app.caboose.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.ServicePicture
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** A picture that a service tool sent, kept in the chat like a drawn one, light and dark, normal and largest text. */
class ServicePictureShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = System.currentTimeMillis()
    private val file get() = File(File(ctx.filesDir, "media").apply { mkdirs() }, "picture-1.jpg")

    @Before fun seed() = runBlocking {
        val b = Bitmap.createBitmap(720, 540, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Color.rgb(115, 158, 209)); drawRect(0f, 330f, 720f, 540f, Paint().apply { color = Color.rgb(77, 140, 71) }) }
        file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        AppDb.get(app).dao().let { d ->
            d.clearMessages(); d.clearConversations()
            d.upsert(Conversation("sp1", "Garden camera", now, now))
            d.insert(Message(conversationId = "sp1", role = "user", content = "Show me what the garden camera sees", createdAt = now))
            d.insert(Message(conversationId = "sp1", role = "assistant", content = "", kind = "image", mediaPath = file.absolutePath, made = ServicePicture.made("image/jpeg"), createdAt = now + 1000))
            d.insert(Message(conversationId = "sp1", role = "assistant", content = "The garden camera sent this picture. The gate is closed.", toolJson = SavedSteps.encode(steps), createdAt = now + 2000))
        }
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), theme = "system", connectedLine = false) }
        GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
    }

    private val steps = listOf(ToolStep("s1", "garden__snap", status = "done", result = "Taken at the gate.", ms = 800))

    @After fun tidy() = runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() }
        file.delete(); Unit
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        assertEquals("no banner", 0, page.onAllNodesWithText("not answering", substring = true).fetchSemanticsNodes().size)
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) }
                        NavBar("chat", live = true) { }
                    }
                }
            }
        }
        page.runOnIdle { vmChat.open("sp1") }
        page.waitUntil(5_000) { page.onAllNodesWithText("The garden camera sent this picture.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("service-picture-$tag")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
