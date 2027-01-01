package app.caboose.ui

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import app.caboose.agent.TempResidue

/**
 * Pause-only opaque cover attached synchronously to the activity content view when leaving
 * or backgrounding a temporary chat. Never sets `WindowManager.LayoutParams.FLAG_SECURE`,
 * so user screenshots continue to work while the temporary chat is visible.
 */
internal class TempRecentsOverlay(private val activity: Activity) {
    private var view: FrameLayout? = null
    private var label: TextView? = null
    private var bgColor: Int = defaultBg()
    private var textColor: Int = defaultText()

    fun setColors(background: Int, foreground: Int) {
        bgColor = background
        textColor = foreground
        view?.setBackgroundColor(background)
        label?.setTextColor(foreground)
    }

    /** Shows or hides the overlay immediately to match [TempResidue.state]. */
    fun sync(visible: Boolean = TempResidue.state.value.overlayVisible) {
        if (visible) show() else hide()
    }

    private fun show() {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val existing = view
        if (existing != null) {
            existing.setBackgroundColor(bgColor)
            label?.setTextColor(textColor)
            existing.visibility = View.VISIBLE
            existing.bringToFront()
            return
        }
        val text = TextView(activity).apply {
            this.text = TempResidue.OVERLAY_LABEL
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            contentDescription = TempResidue.OVERLAY_LABEL
        }
        val cover = FrameLayout(activity).apply {
            setBackgroundColor(bgColor)
            isClickable = true
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            addView(
                text,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )
        }
        view = cover
        label = text
        root.addView(
            cover,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private fun hide() {
        view?.visibility = View.GONE
    }

    private fun defaultBg(): Int =
        if (isDark()) Color.rgb(20, 20, 18) else Color.rgb(245, 243, 238)

    private fun defaultText(): Int =
        if (isDark()) Color.rgb(198, 196, 188) else Color.rgb(87, 87, 78)

    private fun isDark(): Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}
