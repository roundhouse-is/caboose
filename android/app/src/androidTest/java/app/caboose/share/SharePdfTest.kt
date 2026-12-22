package app.caboose.share

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** On a phone: a PDF written into the folder that files are shared from can be addressed, and the share sheet for it opens. */
@RunWith(AndroidJUnit4::class)
class SharePdfTest {
    @Test fun aPdfFromTheShareFolderOpensTheShareSheet() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = ShareFiles.folder(ctx, null).resolve("A short note.pdf")
        f.writeBytes("%PDF-1.4\n1 0 obj\n<< >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n".toByteArray())
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        assertEquals(ctx.packageName + ".files", uri.authority)
        // The app opens the sheet from an Activity; a test has none, so the chooser needs its own task.
        ctx.startActivity(Intent.createChooser(ShareFiles.send(ctx, Kept(uri, f.name, ShareFiles.PDF)), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
