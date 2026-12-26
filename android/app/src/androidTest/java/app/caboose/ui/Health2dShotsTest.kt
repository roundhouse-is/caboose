package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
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
import app.caboose.folders.HealthWords
import app.caboose.folders.FolderDesk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale

/** Pictures of round 2d People and Find a doctor, light and dark, normal and largest text. */
class Health2dShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private var theme by mutableStateOf("light")
    private var scale by mutableFloatStateOf(1f)
    private var folderId by mutableStateOf<Long?>(null)
    private var at by mutableStateOf("")
    private var ready by mutableStateOf(false)

    @Before fun clean(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.Builder().setLanguage("en").setRegion("DE").build())
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
        DoctorDesk.states.value = emptyMap()
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "system", lockOn = false) }
        AppLock.unlock(ctx); AppLock.install(ctx)
    }

    @After fun tidy(): Unit = runBlocking<Unit> {
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null; DoctorDesk.states.value = emptyMap()
        Locale.setDefault(Locale.US)
    }

    private fun capture(name: String) {
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        page.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun setup(mode: String) {
        runBlocking {
            DoctorDesk.states.value = emptyMap()
            val open = HealthBuild.apply(ctx, mode, "light", "DE")
            folderId = open.folderId
            at = open.at
            ready = folderId != null
        }
    }

    private fun shoot(label: String, mode: String, atText: String? = null, before: (() -> Unit)? = null, endAt: ((String, String) -> String?)? = null) {
        setup(mode)
        if (!ready) return
        page.setContent {
            val d = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val scaledConfig = Configuration(baseConfig).apply { fontScale = scale }
            CompositionLocalProvider(
                LocalDensity provides Density(d.density, scale),
                LocalConfiguration provides scaledConfig,
            ) {
                CabooseTheme(theme) {
                    folderId?.let { id -> FolderPage(id, at = atText ?: at) {} }
                }
            }
        }
        for (th in listOf("light", "dark")) for ((tag, sc) in listOf("normal" to 1f, "largest" to 2f)) {
            page.runOnIdle { theme = th; scale = sc }
            page.waitForIdle()
            before?.invoke()
            page.waitForIdle()
            capture("android-$label-$th-$tag")
            val target = endAt?.invoke(th, tag)
            if (target != null) {
                bringTop(target, inSheet = label in setOf("person-add", "role", "find-start", "find-referral"))
                page.waitForIdle()
                capture("android-$label-$th-$tag-end")
            }
        }
    }

    private fun bringTop(text: String, inSheet: Boolean = false) = bringTop(hasText(text, substring = true, ignoreCase = true), inSheet)
    private fun bringTop(matcher: SemanticsMatcher, inSheet: Boolean = false) {
        page.waitUntil(8_000) { page.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        val scrollMatcher = hasScrollAction()
        if (!inSheet) {
            val scrolls = page.onAllNodes(scrollMatcher).fetchSemanticsNodes()
            if (scrolls.isNotEmpty()) {
                page.onAllNodes(scrollMatcher)[0].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
                page.waitForIdle()
            }
        }
        page.onAllNodes(matcher)[0].performScrollTo()
        page.waitForIdle()
        repeat(12) {
            val nodes = page.onAllNodes(matcher).fetchSemanticsNodes()
            if (nodes.isEmpty()) return
            val top = nodes[0].boundsInRoot.top
            if (top in 300f..500f) return
            val delta = top - 340f
            val curScrolls = page.onAllNodes(scrollMatcher).fetchSemanticsNodes()
            val idx = if (inSheet && curScrolls.size > 1) curScrolls.lastIndex else 0
            if (curScrolls.isNotEmpty()) {
                page.onAllNodes(scrollMatcher)[idx].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
                page.waitForIdle()
            } else {
                return
            }
            val after = page.onAllNodes(matcher).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top ?: return
            if (kotlin.math.abs(after - top) < 2f) return
        }
    }

    @Test fun people() {
        shoot("people", "people", before = {
            bringTop(HealthWords.PEOPLE.uppercase())
            page.waitUntil(5_000) { page.onAllNodesWithText("Dr Lena Beispiel", substring = true).fetchSemanticsNodes().isNotEmpty() }
        })
    }

    @Test fun peopleAway() {
        shoot("people-away", "people", before = {
            bringTop("Away 4 to 15 Jan, the practice's page says")
        })
    }

    @Test fun peopleLower() {
        shoot("people-lower", "people", before = {
            bringTop("Apotheke Beispiel")
        })
    }

    @Test fun peopleEmpty() {
        shoot("people-empty", "people-empty", before = {
            bringTop(HealthWords.PEOPLE.uppercase())
            page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.ADD_PERSON, substring = true).fetchSemanticsNodes().isNotEmpty() }
            page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.FIND_A_DOCTOR, substring = true).fetchSemanticsNodes().isNotEmpty() }
        })
    }

    @Test fun personAdd() {
        shoot("person-add", "person-add", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.ADD_PERSON, substring = true).fetchSemanticsNodes().isNotEmpty() }
        }, endAt = { _, tag -> if (tag == "largest") HealthWords.SAVE else null })
    }

    @Test fun role() {
        shoot("role", "role", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.ROLE_GP, substring = true).fetchSemanticsNodes().isNotEmpty() }
        }, endAt = { _, tag -> if (tag == "largest") HealthWords.ROLE_NONE else null })
    }

    @Test fun findStart() {
        shoot("find-start", "find-start", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.WHAT_KIND, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }, endAt = { _, tag -> if (tag == "largest") HealthWords.FIND_DOCTORS else null })
    }

    @Test fun findReferral() {
        shoot("find-referral", "find-referral", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.WHAT_KIND, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }, endAt = { _, tag -> if (tag == "largest") HealthWords.FIND_DOCTORS else null })
    }

    @Test fun findRunning() {
        shoot("find-running", "find-running", before = {
            bringTop("Reading hautsite.example")
        })
    }

    /** A found doctor is a folded row, whose name stays its head once it is open. One whose distance is not known is behind the last row. */
    private fun openDoctor(name: String, last: Boolean = false) {
        fun row(does: String) = hasText(name) and SemanticsMatcher("does $does") { it.config.getOrNull(SemanticsActions.OnClick)?.label == does }
        if (page.onAllNodes(row("Fold")).fetchSemanticsNodes().isEmpty()) {
            if (last) { bringTop("distance not known"); page.onNodeWithText("distance not known", substring = true).performClick(); page.waitForIdle() }
            bringTop(row("Open")); page.onNode(row("Open")).performClick(); page.waitForIdle()
        }
        bringTop(row("Fold"))
    }

    @Test fun cardsSort() {
        shoot("cards-sort", "cards", before = {
            bringTop("found \u00B7 3")
        })
    }

    @Test fun cardsClosed() {
        shoot("cards-closed", "cards", before = {
            openDoctor("Dr Erika Muster")
        }, endAt = { _, tag -> if (tag == "largest") "Not for your insurance" else null })
    }

    @Test fun cards() {
        shoot("cards", "cards", before = {
            openDoctor("Dr Lena Haut")
        }, endAt = { _, tag -> if (tag == "largest") "Many recent complaints about waiting" else null })
    }

    @Test fun cardsUnknown() {
        shoot("cards-unknown", "cards", before = {
            openDoctor("Dr Max Muster", last = true)
        }, endAt = { _, tag -> if (tag == "largest") "Identity unclear" else null })
    }

    @Test fun cardsEnd() {
        shoot("cards-end", "cards", before = {
            bringTop("Many recent complaints about waiting")
        })
    }

    @Test fun noResults() {
        shoot("no-results", "no-results", before = {
            bringTop("No dermatologists found")
        }, endAt = { _, tag -> if (tag == "largest") HealthWords.ANY_INSURANCE else null })
    }

    @Test fun referralPaper() {
        shoot("referral-paper", "referral-paper", before = {
            bringTop("Arztbrief Praxis Beispiel")
            page.waitUntil(8_000) { page.onAllNodesWithText("Find a dermatologist", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }, endAt = { _, tag -> if (tag == "largest") "Papers" else null })
    }
}
