package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Errors from bringing a chat picture into a folder are returned instead of swallowed. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ChatPicturesBringTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()

    @Test fun missingPictureReportsWhy() = runBlocking {
        val gone = File(ctx.cacheDir, "gone-${System.nanoTime()}.jpg")
        assertEquals("This picture is not on this phone any more.", ChatPictures.bring(ctx, 1L, listOf(gone)))
    }

    @Test fun paperFaultReportsWhy() = runBlocking {
        val img = File(ctx.cacheDir, "pass-${System.nanoTime()}.png")
        try {
            // 16-byte PNG header passes FolderFiles.kind without decoding a bitmap.
            img.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 0, 0, 0, 0))
            assertEquals("This folder is not open any more.", ChatPictures.bring(ctx, 999_999L, listOf(img)))
        } finally {
            img.delete()
        }
    }
}
