package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.Agent
import app.caboose.agent.TempChat
import app.caboose.agent.TempResidue
import app.caboose.agent.UiShow
import app.caboose.audio.Speaker
import app.caboose.share.ShareFiles
import app.caboose.share.forgetProviderPaths
import app.caboose.turns.Turn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Verifies temporary-chat share directories and handoff state across ChatVm, LiveVm, and ChartCard. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalCoroutinesApi::class)
class TempExportHandoffTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        TestKeyStore.install()
        Dispatchers.setMain(Dispatchers.Unconfined)
        forgetProviderPaths()
        TempResidue.onTerminate(ctx.cacheDir)
        File(ctx.cacheDir, ShareFiles.FOLDER).deleteRecursively()
    }

    @After
    fun tearDown() {
        TempResidue.onTerminate(ctx.cacheDir)
        File(ctx.cacheDir, ShareFiles.FOLDER).deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    fun closedTempChatSharingStillTargetsTempOutInsteadOfCacheShare() {
        val vm = ChatVm(ctx, SavedStateHandle())
        try {
            vm.newTemporaryChat()
            val field = ChatVm::class.java.getDeclaredField("temp").apply { isAccessible = true }
            val session = field.get(vm) as TempChat.Session
            val expectedOut = session.files.dir.resolve(TempResidue.OUT_DIR)
            assertEquals(expectedOut, vm.sharing())

            session.files.discard()
            val afterClose = vm.sharing()
            assertEquals(expectedOut, afterClose)
            assertFalse("closed temp dir must not be recreated", session.files.dir.exists())

            val resolved = ShareFiles.folder(ctx, afterClose)
            assertEquals(expectedOut, resolved)
            assertFalse("closed temp out dir must not be created", resolved.exists())
            assertFalse("closed temp must not fall back to cache/share", File(ctx.cacheDir, ShareFiles.FOLDER).exists())
        } finally {
            vm.newChat()
        }
    }

    @Test
    fun liveVmShareDirUsesTempOutDirOnlyWhenTemporary() {
        val live = LiveVm(ctx, Speaker())
        val db = TempChat.memoryDb(ctx)
        val tempDir = File(ctx.cacheDir, "${TempResidue.TEMP_ROOT}/c_live_${System.nanoTime()}").apply { mkdirs() }
        try {
            live.about(TalkIn(db, Agent(ctx, db, temporary = true, tempDir = tempDir), Turn(temporary = true), "Temp") {})
            assertEquals(tempDir.resolve(TempResidue.OUT_DIR), live.shareDir())

            live.about(TalkIn(db, Agent(ctx, db, temporary = false), Turn(temporary = false), "Saved") {})
            assertNull(live.shareDir())
        } finally {
            db.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun chartSharePictureRecordsHandoffOnlyForTempDir() = runBlocking {
        val chart = UiShow.Chart(
            title = "Expenses",
            alt = "Bar chart",
            kind = "bar",
            x = listOf("Jan"),
            series = listOf(UiShow.Series("Total", listOf(12.0))),
            unit = "EUR",
            more = 0,
        )
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val tempOut = File(ctx.cacheDir, "${TempResidue.TEMP_ROOT}/c_chart_${System.nanoTime()}/${TempResidue.OUT_DIR}").apply { mkdirs() }
        try {
            sharePicture(ctx, bmp, chart, dir = null)
            assertFalse(TempResidue.state.value.shareHandoffActive)
            assertNull(TempResidue.state.value.copyShareWarning)

            sharePicture(ctx, bmp, chart, dir = tempOut)
            assertTrue(TempResidue.state.value.shareHandoffActive)
            assertEquals(TempResidue.ExportKind.SHARE, TempResidue.state.value.copyShareWarning?.kind)
            assertNotNull(tempOut.listFiles()?.firstOrNull { it.extension == "png" })
        } finally {
            bmp.recycle()
            tempOut.parentFile?.deleteRecursively()
        }
    }
}
