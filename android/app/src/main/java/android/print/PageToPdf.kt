package android.print

import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Writes what would be printed into a file. It is in this package because the two callbacks can only be made here.
 * Without it a PDF needs the print window and a person who picks a place in it.
 */
object PageToPdf {
    suspend fun write(a: PrintDocumentAdapter, out: File, paper: PrintAttributes.MediaSize) {
        // The page brings its margins itself, so they are the same from the print window.
        val how = PrintAttributes.Builder().setMediaSize(paper).setResolution(PrintAttributes.Resolution("pdf", "pdf", 300, 300)).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build()
        a.onStart()
        try {
            suspendCancellableCoroutine { c ->
                a.onLayout(null, how, CancellationSignal(), object : PrintDocumentAdapter.LayoutResultCallback() {
                    override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) { c.resume(Unit) }
                    override fun onLayoutFailed(error: CharSequence?) { c.resumeWithException(IOException("The page could not be laid out.")) }
                    override fun onLayoutCancelled() { c.cancel() }
                }, Bundle())
            }
            ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE).use { fd ->
                suspendCancellableCoroutine { c ->
                    a.onWrite(arrayOf(PageRange.ALL_PAGES), fd, CancellationSignal(), object : PrintDocumentAdapter.WriteResultCallback() {
                        override fun onWriteFinished(pages: Array<out PageRange>?) { c.resume(Unit) }
                        override fun onWriteFailed(error: CharSequence?) { c.resumeWithException(IOException("The PDF could not be written.")) }
                        override fun onWriteCancelled() { c.cancel() }
                    })
                }
            }
        } finally { a.onFinish() }
    }
}
