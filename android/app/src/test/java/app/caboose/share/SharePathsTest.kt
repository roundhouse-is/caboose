package app.caboose.share

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.TempChat
import app.caboose.audio.AudioStore
import app.caboose.folders.FolderFiles
import app.caboose.skills.SkillsVm
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * Every folder that the app hands a file from to another app must be in file_paths.xml, or FileProvider throws and the
 * button does nothing. Asking the provider for each one here makes a renamed or new folder fail the build.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SharePathsTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()

    /** The folders that a file is handed on from, made if they are not there yet. A temporary chat keeps its files under [TempChat]'s root. */
    private fun folders(): List<File> {
        val temp = File(ctx.cacheDir, "temp/c1")
        return listOf(
            ShareFiles.folder(ctx, null),
            ShareFiles.folder(ctx, File(temp, "out")),
            temp,
            File(temp, TempChat.CAMERA),
            File(ctx.cacheDir, "out"),
            AudioStore.file(ctx, "read").parentFile!!,
            File(ctx.cacheDir, "camera"),
            File(ctx.cacheDir, SkillsVm.EXPORT_DIR),
            FolderFiles.dir(ctx),
        ).onEach { it.mkdirs() }
    }

    @Test fun everyFolderThatIsHandedOnHasAPathInTheProvider() {
        val authority = ctx.packageName + ".files"
        for (dir in folders()) {
            val f = File(dir, "a file to hand on.pdf").apply { writeText("x") }
            // It throws IllegalArgumentException for a folder that file_paths.xml does not list.
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, authority, f)
            assertEquals(authority, uri.authority)
        }
    }
}
