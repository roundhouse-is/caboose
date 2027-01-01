package app.caboose.agent

import android.app.Activity
import android.app.Application
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.ui.TempRecentsOverlay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.File

/** Tests for temporary-chat local/system residue controls (#482), enforcing no FLAG_SECURE. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TempResidueTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        TempResidue.resetForTest()
        PageReading.forgetPictures()
        cacheDir = File(ctx.cacheDir, "residue_test_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        TempResidue.resetForTest()
        PageReading.forgetPictures()
        cacheDir.deleteRecursively()
    }

    private class SwitcherActivity(base: Context) : Activity() {
        var recentsEnabled = true
        init {
            attachBaseContext(base)
        }
        override fun setRecentsScreenshotEnabled(enabled: Boolean) {
            recentsEnabled = enabled
        }
    }

    @Test
    fun ownerChoiceFiveNeverUsesFlagSecureAndAllowsScreenshots() {
        assertFalse(TempResidue.USES_FLAG_SECURE)
        assertTrue(TempResidue.SCREENSHOTS_ALLOWED)
        assertFalse(TempResidue.flagSecureAllowed())

        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val overlay = TempRecentsOverlay(activity)
        val activeDir = File(cacheDir, "temp/c1").apply { mkdirs() }

        TempResidue.onTemporaryStarted(activeDir)
        TempResidue.syncRecentsProtection(activity, active = true, api = 34)
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)

        TempResidue.onPause()
        overlay.sync()
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)

        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        val cover = (0 until root.childCount).map { root.getChildAt(it) }.last()
        assertEquals(View.VISIBLE, cover.visibility)

        TempResidue.onResume()
        overlay.sync()
        assertEquals(View.GONE, cover.visibility)
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        RecentsGuard.clear(activity)
    }

    @Test
    fun recentsGuardSharesRefcountAcrossHealthLockAndTempChat() {
        val act = SwitcherActivity(ctx)
        assertFalse(TempResidue.recentsScreenshotHidden(api = 32, temporaryActive = true))
        assertTrue(TempResidue.recentsScreenshotHidden(api = 33, temporaryActive = true))
        assertFalse(TempResidue.recentsScreenshotHidden(api = 34, temporaryActive = false))

        RecentsGuard.set(act, "temp-chat", active = false, api = 34)
        assertTrue(act.recentsEnabled)
        assertFalse(RecentsGuard.isProtected(act))

        RecentsGuard.set(act, "temp-chat", active = true, api = 32)
        assertTrue("API < 33 leaves recents screenshot API untouched", act.recentsEnabled)

        RecentsGuard.set(act, "temp-chat", active = true, api = 34)
        assertFalse(act.recentsEnabled)

        val lockToken = RecentsGuard.acquire(act, api = 34)
        assertFalse(act.recentsEnabled)

        RecentsGuard.set(act, "temp-chat", active = false, api = 34)
        assertFalse("health lock keeps recents hidden", act.recentsEnabled)

        RecentsGuard.release(act, lockToken, api = 34)
        assertTrue("all owners released", act.recentsEnabled)
    }

    @Test
    fun pauseOnlyOverlayFollowsTemporaryAndPauseState() {
        assertFalse(TempResidue.shouldShowOverlay(temporaryActive = false, appPaused = false))
        assertFalse(TempResidue.shouldShowOverlay(temporaryActive = false, appPaused = true))
        assertFalse(TempResidue.shouldShowOverlay(temporaryActive = true, appPaused = false))
        assertTrue(TempResidue.shouldShowOverlay(temporaryActive = true, appPaused = true))

        val dir = File(cacheDir, "temp/c1").apply { mkdirs() }
        TempResidue.onTemporaryStarted(dir)
        assertTrue(TempResidue.state.value.temporaryActive)
        assertFalse(TempResidue.state.value.overlayVisible)
        assertTrue(TempResidue.state.value.recentsHidden)

        TempResidue.onPause()
        assertTrue(TempResidue.state.value.overlayVisible)

        TempResidue.onResume()
        assertFalse(TempResidue.state.value.overlayVisible)

        TempResidue.onTemporaryEnded(cacheDir, dir)
        assertFalse(TempResidue.state.value.temporaryActive)
        assertFalse(TempResidue.state.value.overlayVisible)
        assertFalse(TempResidue.state.value.recentsHidden)
    }

    @Test
    fun cacheWipeClearsInactiveFoldersOutDirAndAllOnTerminate() {
        val stale = File(cacheDir, "temp/c_old").apply { mkdirs() }
        val staleFile = File(stale, "clip.m4a").apply { writeText("audio") }
        val active = File(cacheDir, "temp/c_active").apply { mkdirs() }
        val activeMedia = File(active, "page_1.jpg").apply { writeText("img") }
        val activeOut = File(active, "out/share.pdf").apply { parentFile!!.mkdirs(); writeText("pdf") }

        TempResidue.clock = { 1234L }
        TempResidue.onTemporaryStarted(active)

        // Share handoff keeps active out/ alive across transient onStop.
        TempResidue.markShareHandoff(true)
        TempResidue.onBackground(cacheDir)
        assertFalse(staleFile.exists())
        assertTrue(activeMedia.exists())
        assertTrue(activeOut.exists())
        assertEquals(1234L, TempResidue.state.value.lastCacheWipeAt)

        // Normal resume clears handoff flag; next background wipes active out/.
        TempResidue.onResume()
        assertFalse(TempResidue.state.value.shareHandoffActive)
        TempResidue.onBackground(cacheDir)
        assertTrue(activeMedia.exists())
        assertFalse(activeOut.exists())

        // Termination wipes everything under temp/.
        TempResidue.onTerminate(cacheDir)
        assertFalse(active.exists())
        assertFalse(File(cacheDir, "temp").exists())
    }

    @Test
    fun endingOldTempChatDoesNotClearNewerActiveSession() {
        val first = File(cacheDir, "temp/c1").apply { mkdirs(); File(this, "a.jpg").writeText("1") }
        val second = File(cacheDir, "temp/c2").apply { mkdirs(); File(this, "b.jpg").writeText("2") }

        TempResidue.onTemporaryStarted(first)
        TempResidue.onTemporaryStarted(second)
        TempResidue.onTemporaryEnded(cacheDir, first)

        assertFalse(first.exists())
        assertTrue(second.exists())
        assertTrue(TempResidue.state.value.temporaryActive)
    }

    @Test
    fun copyShareWarningStateGatesTemporaryOnlyAndTracksShareHandoff() {
        var calls = 0
        assertFalse(TempResidue.requestCopyShareWarning(TempResidue.ExportKind.COPY, temporary = false) { calls++ })
        assertEquals(1, calls)
        assertNull(TempResidue.state.value.copyShareWarning)

        assertTrue(TempResidue.requestCopyShareWarning(TempResidue.ExportKind.COPY, temporary = true) { calls++ })
        assertEquals(1, calls)
        val copyWarn = TempResidue.state.value.copyShareWarning!!
        assertEquals("Copy outside chat?", copyWarn.title)
        TempResidue.dismissCopyShareWarning()
        assertNull(TempResidue.state.value.copyShareWarning)
        assertEquals(1, calls)

        assertTrue(TempResidue.requestCopyShareWarning(TempResidue.ExportKind.SHARE, temporary = true) { calls++ })
        val shareWarn = TempResidue.state.value.copyShareWarning!!
        assertEquals("Share outside chat?", shareWarn.title)
        TempResidue.confirmCopyShareWarning()
        assertEquals(2, calls)
        assertNull(TempResidue.state.value.copyShareWarning)
        assertTrue(TempResidue.state.value.shareHandoffActive)

        TempResidue.onResume()
        TempResidue.recordExport(TempResidue.ExportKind.SHARE, temporary = true)
        assertNotNull(TempResidue.state.value.copyShareWarning)
        assertTrue(TempResidue.state.value.shareHandoffActive)
    }

    @Test
    fun limitsStayPlainAndSourceNeverSetsFlagSecure() {
        val limits = listOf(
            TempResidue.Limits.CRASH_AND_ANALYTICS,
            TempResidue.Limits.RECENTS_SNAPSHOT,
            TempResidue.Limits.CLIPBOARD_AND_SHARE,
            TempResidue.Limits.HARD_KILL,
            TempResidue.Limits.PDF_METADATA,
            TempResidue.Limits.FORM_OCR,
            TempResidue.Limits.HEIF_METADATA,
        )
        for (line in limits) {
            assertTrue(line.isNotBlank())
            assertFalse("no em-dash in limits", '\u2014' in line)
            assertFalse("no en-dash in limits", '\u2013' in line)
        }

        val comments = Regex("""/\*.*?\*/|//[^\n]*""", RegexOption.DOT_MATCHES_ALL)
        val flagCall = Regex("""(addFlags|setFlags)\s*\([^)]*FLAG_SECURE""")
        val mainDir = File("src/main/java")
        val hits = mainDir.walk().filter { it.extension == "kt" }.filter { f ->
            flagCall.containsMatchIn(comments.replace(f.readText(), ""))
        }.map { it.path }.toList()
        assertEquals("FLAG_SECURE must never be set (owner choice 5)", emptyList<String>(), hits)
    }

    @Test
    fun temporaryEndedAndTerminateClearPageReadingPictures() {
        val url = "https://example.test/chart.png"
        val pic = KeptPicture(url, "example.test", "chart", "A chart", "Monthly totals", byteArrayOf(1, 2, 3), System.currentTimeMillis())
        val dir = File(cacheDir, "temp/c_pic").apply { mkdirs() }

        TempResidue.onTemporaryStarted(dir)
        PageReading.keepPicture(pic)
        assertNotNull(PageReading.picture(url))

        TempResidue.onTemporaryEnded(cacheDir, dir)
        assertNull("onTemporaryEnded must clear PageReading.kept", PageReading.picture(url))

        PageReading.keepPicture(pic)
        assertNotNull(PageReading.picture(url))

        TempResidue.onTerminate(cacheDir)
        assertNull("onTerminate must clear PageReading.kept", PageReading.picture(url))
    }
}
