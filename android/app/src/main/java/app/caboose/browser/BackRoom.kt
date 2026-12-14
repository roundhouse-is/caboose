package app.caboose.browser

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView

/**
 * A window nobody sees, on a display of the app's own without a picture. Chromium counts a page that was never in a window as visible, but
 * once it has been in one it is hidden outside of it: its frames stop for good. So a page that the person has looked at goes on in here.
 * Main thread only.
 */
internal class BackRoom private constructor(private val display: VirtualDisplay, private val window: Presentation) {
    fun close() { runCatching { window.dismiss() }; display.release() }

    companion object {
        /** Null when the phone gives no such window. The page then goes on slower, without frames. */
        fun of(ctx: Context, w: WebView, wide: Int, high: Int): BackRoom? {
            val manager = ctx.getSystemService(DisplayManager::class.java) ?: return null
            val display = runCatching { manager.createVirtualDisplay("browser", wide, high, ctx.resources.displayMetrics.densityDpi, null,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION) }.getOrNull() ?: return null
            return runCatching {
                val p = Presentation(ctx, display.display)
                p.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                p.setContentView(w, ViewGroup.LayoutParams(wide, high)); p.show()
                BackRoom(display, p)
            }.onFailure { (w.parent as? ViewGroup)?.removeView(w); display.release() }.getOrNull()
        }
    }
}
