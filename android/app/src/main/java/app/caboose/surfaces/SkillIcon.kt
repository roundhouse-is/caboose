package app.caboose.surfaces

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.caboose.MainActivity
import app.caboose.R
import app.caboose.skills.SkillStart

/** A skill on the home screen: a pinned shortcut that opens a new chat with the skill loaded. It carries no text and sends nothing. */
object SkillIcon {
    private fun key(id: String) = "skill-$id"

    /** Some home screens take no icons from apps. Then the button is not shown. */
    fun offered(ctx: Context): Boolean = runCatching { ShortcutManagerCompat.isRequestPinShortcutSupported(ctx) }.getOrDefault(false)

    private fun info(ctx: Context, id: String, name: String): ShortcutInfoCompat {
        val title = SkillStart.title(name)
        return ShortcutInfoCompat.Builder(ctx, key(id)).setShortLabel(title).setLongLabel(title).setIcon(IconCompat.createWithAdaptiveBitmap(draw(ctx, SkillStart.letters(name))))
            .setDisabledMessage("That skill was deleted.")
            // As for notifications: a file picker left open on top would otherwise get a second Caboose above it, and the first one takes the skill.
            .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(Links.of(Place.Skill(id, name))), ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            .build()
    }

    /** Android asks the user where to put it. False when the home screen refused. */
    fun add(ctx: Context, id: String, name: String): Boolean = runCatching {
        // An icon that was greyed out with the same id would stay so.
        ShortcutManagerCompat.enableShortcuts(ctx, listOf(info(ctx, id, name)))
        ShortcutManagerCompat.requestPinShortcut(ctx, info(ctx, id, name), null)
    }.getOrDefault(false)

    /** Android lets only the user take an icon away, so it goes grey and a tap says why. */
    fun deleted(ctx: Context, id: String) { runCatching { ShortcutManagerCompat.disableShortcuts(ctx, listOf(key(id)), "That skill was deleted.") } }

    /** The name under the icon follows the skill. A restored backup can bring the same skill with another name. */
    fun refresh(ctx: Context, id: String, name: String) { runCatching { ShortcutManagerCompat.updateShortcuts(ctx, listOf(info(ctx, id, name))) } }

    /** The arch of the app icon with the skill's letters in it. */
    private fun draw(ctx: Context, letters: String): Bitmap {
        val px = (108 * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(108)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp).apply { scale(px / 108f, px / 108f) }
        c.drawColor(Color.rgb(0x14, 0x14, 0x12))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xE2, 0x3A, 0x22) }
        c.drawPath(Path().apply { moveTo(30f, 82f); lineTo(30f, 50f); arcTo(30f, 26f, 78f, 74f, 180f, 180f, false); lineTo(78f, 82f); close() }, p)
        p.color = Color.rgb(0xFF, 0xFB, 0xF2); p.textAlign = Paint.Align.CENTER; p.typeface = face(ctx); p.textSize = 34f
        val box = Rect().also { p.getTextBounds(letters, 0, letters.length, it) }
        c.drawText(letters, 54f, 58f + box.height() / 2f, p)
        return bmp
    }

    private fun face(ctx: Context): Typeface = runCatching {
        Typeface.CustomFallbackBuilder(FontFamily.Builder(Font.Builder(ctx.resources, R.font.archivo).setFontVariationSettings("'wdth' 68, 'wght' 900").build()).build()).build()
    }.getOrDefault(Typeface.DEFAULT_BOLD)
}
