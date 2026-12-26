package app.caboose.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.HealthBuild
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.DoctorDesk
import app.caboose.folders.FolderDesk
import app.caboose.folders.HealthWords
import app.caboose.notforme.NotForMe
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale

/** Found doctors folded, one opened, Not for me with Undo, and My doctor into Your doctors. With shots of each part. */
class DoctorsNotForMeTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private var theme by mutableStateOf("light")
    private var scale by mutableFloatStateOf(1f)

    @Before fun clean(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.Builder().setLanguage("en").setRegion("DE").build())
        FolderDesk.dao(ctx).clear(); AppDb.get(ctx).notSuggested().clear()
        DoctorDesk.states.value = emptyMap()
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "system", lockOn = false) }
        AppLock.unlock(ctx); AppLock.install(ctx)
    }

    @After fun tidy(): Unit = runBlocking<Unit> {
        FolderDesk.dao(ctx).clear(); AppDb.get(ctx).notSuggested().clear()
        DoctorDesk.states.value = emptyMap()
        Locale.setDefault(Locale.US)
    }

    /** A phone that has no position. The page counts the distances from where the phone was last, and folds what is far from there. */
    private class Nowhere(real: Context) : ContextWrapper(real) {
        override fun getSystemService(name: String): Any? = if (name == Context.LOCATION_SERVICE) null else super.getSystemService(name)
    }

    private fun open() {
        val opened = runBlocking { HealthBuild.apply(ctx, "doctors", "light", "DE") }
        val id = opened.folderId!!
        page.setContent {
            val d = LocalDensity.current
            val config = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            val real = LocalContext.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides config, LocalContext provides remember(real) { Nowhere(real) }) {
                CabooseTheme(theme) { FolderPage(id, at = opened.at) {} }
            }
        }
        page.waitUntil(10_000) { page.onAllNodes(hasText("Dr Ines Varga")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(text: String) {
        page.onAllNodes(hasText(text) and hasClickAction())[0].performScrollTo().performClick()
        page.waitForIdle()
    }

    private fun shown(text: String, substring: Boolean = false) =
        page.waitUntil(10_000) { page.onAllNodes(hasText(text, substring = substring, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun foldedOpenNotForMeUndoAndMyDoctor() {
        open()
        shown(HealthWords.foundTitle("gp", 4))
        shown("1 more, distance not known")
        page.onAllNodes(hasText(HealthWords.MY_DOCTOR)).assertCountEquals(0)

        tap("Dr Otto Brenner")
        shown(NotForMe.NOT_FOR_ME)
        tap(NotForMe.NOT_FOR_ME)
        shown(NotForMe.hiddenLine(1))
        page.waitUntil(10_000) { page.onAllNodes(hasText("Dr Otto Brenner")).fetchSemanticsNodes().isEmpty() }
        shown(HealthWords.foundTitle("gp", 3))
        page.onNodeWithText("Undo").performClick()
        shown("Dr Otto Brenner")
        page.waitUntil(10_000) { page.onAllNodes(hasText(NotForMe.hiddenLine(1))).fetchSemanticsNodes().isEmpty() }

        tap("Dr Ines Varga")
        tap(HealthWords.MY_DOCTOR)
        shown(HealthWords.insteadOf("Hausarztpraxis Lind"))
        tap(HealthWords.KEEP_BOTH)
        shown(HealthWords.ROLE_GP)
        shown(HealthWords.foundTitle("gp", 3))
    }

    private fun capture(name: String) {
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Puts the first node with [text] near the top of the page's scroll. */
    private fun toTop(text: String) {
        val node = page.onAllNodes(hasText(text, substring = true, ignoreCase = true))[0]
        node.performScrollTo()
        page.waitForIdle()
        val top = node.fetchSemanticsNode().boundsInRoot.top
        // The page's own list is the tallest scrollable; the sort chips scroll sideways at normal text.
        page.onAllNodes(hasScrollAction()).fetchSemanticsNodes().withIndex().maxByOrNull { it.value.boundsInRoot.height }?.index?.let {
            page.onAllNodes(hasScrollAction())[it].performSemanticsAction(SemanticsActions.ScrollBy) { by -> by(0f, top - 320f) }
        }
        page.waitForIdle()
    }

    @Test fun shots() {
        open()
        for ((th, sc, tag) in listOf(Triple("light", 1f, "normal"), Triple("dark", 2f, "largest"))) {
            page.runOnIdle { theme = th; scale = sc }
            page.waitForIdle()
            toTop(HealthWords.YOUR_DOCTORS)
            capture("android-doctors-mine-$th-$tag")
            // The parts below the list compose on the first scroll, so the second one reaches the top.
            toTop("found · 4"); toTop("found · 4")
            capture("android-doctors-folded-$th-$tag")
            tap("Dr Ines Varga")
            toTop("found · 4")
            capture("android-doctors-opened-$th-$tag")
            tap("Dr Ines Varga")
        }
    }
}
