package app.caboose.surfaces

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.caboose.ui.Ic
import app.caboose.widget.WidgetSync

/** What Android shows when the user holds the app icon. Each entry can also be dragged to the home screen. */
object IconMenu {
    private const val TALK = "menu-talk"
    private const val NO_TALK = "Your server has no models for Live."

    /** [live] is whether the server can talk. */
    fun show(ctx: Context, live: Boolean) {
        val all: List<ShortcutInfoCompat> = listOfNotNull(
            item(ctx, "menu-new", "New chat", "New chat", Ic.Plus, WidgetSync.ASK),
            item(ctx, "menu-temporary", "Temporary", "New temporary chat", Ic.ChatTemp, Links.of(Place.Temporary)),
            if (live) item(ctx, TALK, "Talk", "Talk to Caboose", Ic.Mic, WidgetSync.LIVE_LINK) else null,
            item(ctx, "menu-search", "Search", "Search my chats", Ic.Search, Links.of(Place.Search))).mapIndexed { i, b -> b.setRank(i).build() }
        runCatching {
            // One that was dragged to the home screen goes grey, as the tile does. Not every home screen shows the reason.
            if (live) ShortcutManagerCompat.enableShortcuts(ctx, all) else ShortcutManagerCompat.disableShortcuts(ctx, listOf(TALK), NO_TALK)
            ShortcutManagerCompat.setDynamicShortcuts(ctx, all)
        }
    }

    fun hide(ctx: Context) { runCatching { ShortcutManagerCompat.removeAllDynamicShortcuts(ctx) } }

    /** [short] is for a home screen that has no room for [name], and for the name under an icon that was dragged there. */
    private fun item(ctx: Context, id: String, short: String, name: String, icon: ImageVector, uri: String) = ShortcutInfoCompat.Builder(ctx, id).setShortLabel(short).setLongLabel(name)
        .setIcon(IconCompat.createWithAdaptiveBitmap(arch(ctx) { c, p -> glyph(c, p, icon) })).setIntent(Links.open(ctx, uri))

    /** An icon of the app in the middle of the arch. */
    private fun glyph(c: Canvas, p: Paint, icon: ImageVector) {
        c.translate(54f - 12 * GLYPH, 56f - 12 * GLYPH); c.scale(GLYPH, GLYPH)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.strokeCap = Paint.Cap.SQUARE
        icon.root.forEach { if (it is VectorPath) c.drawPath(it.pathData.toPath().asAndroidPath(), p) }
    }
    private const val GLYPH = 1.25f

    /** The arch of the app icon on 108 by 108 units, with what [fill] draws in it. */
    internal fun arch(ctx: Context, fill: (Canvas, Paint) -> Unit): Bitmap {
        val px = (108 * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(108)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp).apply { scale(px / 108f, px / 108f) }
        c.drawColor(Color.rgb(0x14, 0x14, 0x12))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xE2, 0x3A, 0x22) }
        c.drawPath(Path().apply { moveTo(30f, 82f); lineTo(30f, 50f); arcTo(30f, 26f, 78f, 74f, 180f, 180f, false); lineTo(78f, 82f); close() }, p)
        p.color = Color.rgb(0xFF, 0xFB, 0xF2); fill(c, p)
        return bmp
    }
}
