package app.caboose.share

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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

    /** The folders that a file is handed on from, made if they are not there yet. */
    private fun folders(): List<File> = listOf(
        ShareFiles.folder(ctx, null),
        File(ctx.cacheDir, "out"),
        File(ctx.cacheDir, "audio"),
        File(ctx.cacheDir, "camera"),
        File(ctx.cacheDir, "skills"),
        File(ctx.filesDir, "media"),
        File(ctx.filesDir, "folders"),
    ).onEach { it.mkdirs() }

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
