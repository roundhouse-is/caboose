package app.caboose.surfaces

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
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
            .setIntent(Links.open(ctx, Links.of(Place.Skill(id, name))))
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

    private fun draw(ctx: Context, letters: String): Bitmap = IconMenu.arch(ctx) { c, p ->
        p.textAlign = Paint.Align.CENTER; p.typeface = face(ctx); p.textSize = 34f
        val box = Rect().also { p.getTextBounds(letters, 0, letters.length, it) }
        c.drawText(letters, 54f, 58f + box.height() / 2f, p)
    }

    private fun face(ctx: Context): Typeface = runCatching {
        Typeface.CustomFallbackBuilder(FontFamily.Builder(Font.Builder(ctx.resources, R.font.archivo).setFontVariationSettings("'wdth' 68, 'wght' 900").build()).build()).build()
    }.getOrDefault(Typeface.DEFAULT_BOLD)
}
