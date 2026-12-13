package app.caboose.automation

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import app.caboose.ui.DarkC
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The stop control and the cards, drawn as accessibility overlays over every app. They need no "draw over other apps"
 * permission, and the engine reads only application windows, so the agent never sees them and has no way to press them.
 */
class ScreenOverlay(private val svc: AccessibilityService, private val engine: ScreenEngine, private val store: ScreenStore) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watch: Job? = null
    private var pill: LinearLayout? = null
    private var card: View? = null
    private var cardKey: Any? = null
    private var menu = false

    private fun dp(v: Int) = (v * svc.resources.displayMetrics.density).toInt()
    private val red = DarkC.accent.toArgb()
    private val white = DarkC.onAccent.toArgb()
    private val amber = DarkC.amber.toArgb()
    private val line = DarkC.line.toArgb()

    private fun round(fill: Int, r: Int, edge: Int? = null) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(r).toFloat(); if (edge != null) setStroke(dp(2), edge) }

    private fun params(w: Int, flags: Int, g: Int) = LayoutParams(w, WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or flags, PixelFormat.TRANSLUCENT).apply { gravity = g }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(svc).apply {
        this.text = text; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    /** Main thread only. False when Android refused the window. */
    fun show(): Boolean {
        if (pill != null) return true
        val v = buildPill()
        val ok = runCatching { wm.addView(v, pillParams()) }.isSuccess
        if (!ok) return false
        pill = v
        watch = scope.launch { engine.ui.collect { draw(it) } }
        return true
    }

    fun hide() {
        scope.launch {
            watch?.cancel(); watch = null; menu = false
            pill?.let { runCatching { wm.removeView(it) } }; pill = null
            dropCard()
        }
    }

    private fun side(left: Boolean) = Gravity.BOTTOM or (if (left) Gravity.START else Gravity.END)

    private fun pillParams() = store.data.value.let { d ->
        params(WRAP_CONTENT, LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, side(d.pillLeft)).apply { x = dp(8); y = dp(d.pillY.coerceIn(0, 600)); title = "Caboose stop" }
    }

    private lateinit var resume: TextView
    private lateinit var lamp: View
    private lateinit var count: TextView

    /** Built once and then only updated: replacing the view under a finger would lose the tap on Stop. */
    @SuppressLint("ClickableViewAccessibility")
    private fun buildPill(): LinearLayout {
        resume = label("PAUSED, tap to resume", 14f, DarkC.text.toArgb(), bold = true).apply {
            background = round(DarkC.surface.toArgb(), 28, amber); gravity = Gravity.CENTER; minHeight = dp(56); setPadding(dp(16), dp(8), dp(16), dp(8))
            contentDescription = "Paused. Hand back to Caboose"; visibility = View.GONE
            setOnClickListener { engine.handBack() }
        }
        lamp = View(svc)
        count = label("0", 16f, white, bold = true)
        val stop = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = round(red, 28, white); minimumHeight = dp(56); minimumWidth = dp(96); setPadding(dp(16), dp(8), dp(18), dp(8))
            addView(lamp, LinearLayout.LayoutParams(dp(12), dp(12)))
            addView(count, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8); marginEnd = dp(8) })
            addView(label("STOP", 18f, white, bold = true).apply { letterSpacing = 0.08f })
            contentDescription = "Stop Caboose"; isClickable = true; isFocusable = true
            setOnClickListener { engine.stop() }
            setOnLongClickListener { menu = true; drawCard(engine.ui.value); true }
            setOnTouchListener(Drag(this))
        }
        return LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(resume, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) })
            addView(stop)
            // Android reports that a touch landed elsewhere, without saying where. The agent acts on nodes, so any touch is the user's.
            setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) engine.touched(); false }
        }
    }

    private fun draw(ui: ScreenUi) {
        val box = pill ?: return
        resume.visibility = if (ui.mode == ScreenMode.Yours && ui.attention == null) View.VISIBLE else View.GONE
        lamp.background = round(if (ui.mode.active) amber else white, 6)
        count.text = ui.step.toString()
        val name = if (ui.app.isBlank()) "Caboose is using the screen. Stop button available" else "Caboose is using ${ui.app}. Stop button available"
        if (box.accessibilityPaneTitle?.toString() != name) box.accessibilityPaneTitle = name
        drawCard(ui)
    }

    /** Drags the pill along the edge and tells a drag from a tap and a long press. */
    private inner class Drag(private val v: View) : View.OnTouchListener {
        private var x0 = 0f; private var y0 = 0f; private var from = 0; private var moved = false
        private val slop = ViewConfiguration.get(svc).scaledTouchSlop
        private val hold = Runnable { if (!moved) v.performLongClick() }
        private var held = 0L

        override fun onTouch(view: View, e: MotionEvent): Boolean {
            val box = pill ?: return false
            val p = box.layoutParams as? LayoutParams ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; from = p.y; moved = false; held = e.eventTime; v.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong()) }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && (abs(e.rawX - x0) > slop || abs(e.rawY - y0) > slop)) { moved = true; v.removeCallbacks(hold) }
                    if (moved) { p.y = (from + (y0 - e.rawY)).toInt().coerceIn(0, svc.resources.displayMetrics.heightPixels - dp(120)); runCatching { wm.updateViewLayout(box, p) } }
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(hold)
                    if (moved) {
                        val left = e.rawX < svc.resources.displayMetrics.widthPixels / 2
                        p.gravity = side(left); runCatching { wm.updateViewLayout(box, p) }
                        val y = (p.y / svc.resources.displayMetrics.density).toInt()
                        store.update { it.copy(pillLeft = left, pillY = y) }
                    } else if (e.eventTime - held < ViewConfiguration.getLongPressTimeout()) v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> v.removeCallbacks(hold)
            }
            return true
        }
    }

    // ---- cards ----

    private fun dropCard() { card?.let { runCatching { wm.removeView(it) } }; card = null; cardKey = null }

    private fun drawCard(ui: ScreenUi) {
        val ask = ui.card; val need = ui.attention
        val key: Any? = ask ?: need ?: (if (menu) "menu" else null)
        if (key == cardKey) return
        dropCard()
        val v = when {
            ask != null -> build(ask.title, ask.app, ask.lines, ask.consequence, ask.choices) { engine.answer(it) }
            need != null -> build(need.title, ui.app, emptyList(), need.copy, buildList {
                add(Choice("stop", "Stop")); if (need.retry) add(Choice("again", "Try again")); add(Choice("take", "Take over", main = true))
            }) { when (it) { "stop" -> engine.stop(); "again" -> engine.handBack(); else -> engine.takeOver() } }
            menu -> build("CABOOSE", ui.app, emptyList(), "Step ${ui.step}.", listOf(Choice("open", "Open Caboose"), Choice("stop", "Stop"), Choice("pause", "Pause", main = true))) {
                menu = false
                when (it) { "stop" -> engine.stop(); "pause" -> engine.touched(); else -> { engine.touched(); ServiceDevice(svc.applicationContext).toApp() } }
                drawCard(engine.ui.value)
            }
            else -> return
        }
        // At the top, so that it never covers the stop control at the bottom edge.
        val shown = runCatching { wm.addView(v, params(MATCH_PARENT, 0, Gravity.TOP).apply { title = "Caboose card" }) }.isSuccess
        if (shown) { card = v; cardKey = key }
        // A question that cannot be shown is a no.
        else if (ask != null) engine.answer("no")
    }

    private fun build(title: String, app: String, lines: List<String>, note: String, choices: List<Choice>, pick: (String) -> Unit): View {
        val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; background = round(DarkC.surface.toArgb(), 14, amber); setPadding(dp(16), dp(14), dp(16), dp(14)) }
        fun gap(v: View, top: Int) = col.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) })
        col.addView(label(title, 14f, amber, bold = true).apply { letterSpacing = 0.06f; isAccessibilityHeading = true })
        if (app.isNotBlank()) gap(label(app, 14f, DarkC.text2.toArgb()).apply { typeface = Typeface.MONOSPACE }, 2)
        lines.forEach { gap(label(it, 16f, DarkC.text.toArgb(), bold = true), 6) }
        gap(label(note, 15f, DarkC.text2.toArgb()), 8)
        choices.forEach { c ->
            gap(label(c.label, 16f, if (c.main) white else DarkC.text.toArgb(), bold = true).apply {
                background = if (c.main) round(red, 26) else round(0, 26, line); gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(16), dp(8), dp(16), dp(8))
                isClickable = true; isFocusable = true; setOnClickListener { pick(c.id) }
            }, 8)
        }
        return ScrollView(svc).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8)); addView(col)
            accessibilityPaneTitle = title; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
        }
    }
}
