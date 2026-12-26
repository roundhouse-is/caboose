package app.caboose.ui

import android.graphics.Bitmap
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
import app.caboose.calendar.LookupBuild
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The chat answer from the real lookup on the invented trip folder, light and dark, normal and largest text. */
class LookupShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    @After fun tidy() = runBlocking {
        val db = AppDb.get(app)
        db.dao().deleteMessages(LookupBuild.ID); db.dao().deleteConversation(LookupBuild.ID)
        db.folders().allOnce().filter { it.name == "Trip to Kornmark" }.forEach { db.folders().drop(it.id) }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        val result = LookupBuild.apply(ctx).second
        assertTrue("the real lookup found the folder train: $result", result.contains("Train R 41 to Kornmark") && result.contains("10:30") && result.contains("folder Trip to Kornmark"))
        Prefs.get(ctx).update { it.copy(servers = emptyList(), jobs = emptyMap(), theme = "system") }
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage(); vmChat.open(LookupBuild.ID) }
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
        page.waitUntil(10_000) { page.onAllNodesWithText("Trip to Kornmark", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(10_000) { page.onAllNodesWithText("10:30", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("lookup-android-$tag")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
