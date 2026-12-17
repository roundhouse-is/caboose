package app.caboose.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import app.caboose.R
import app.caboose.actions.ActionsStore
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.surfaces.Handoff
import app.caboose.surfaces.Links
import app.caboose.surfaces.Prefill
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/** The 4x2 home-screen widget. It reads the local database and draws; it makes no network call. */
class CabooseWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = async { TextSizeWork.watch(ctx); WidgetSync.render(ctx, ids) }
    override fun onDisabled(ctx: Context) = TextSizeWork.stop(ctx)
    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, newOptions: android.os.Bundle) = async { WidgetSync.render(ctx, intArrayOf(id)) }

    private fun async(block: suspend () -> Unit) {
        val p = goAsync()
        CoroutineScope(Dispatchers.IO).launch { try { block() } finally { p.finish() } }
    }
}

/**
 * The only state the widget keeps beside the database: whether setup is done is read from Prefs,
 * and whether Live is offered is written here when the app's capabilities change. No titles, no text.
 */
object WidgetSync {
    private const val FILE = "widget_state"
    private const val LIVE = "live"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Deep links reuse the routes MainActivity already has; ASK is handled by [handle].
    const val ASK = "is.roundhouse.caboose://ask"
    const val LIVE_LINK = "is.roundhouse.caboose://live"
    const val TIMETABLE = "is.roundhouse.caboose://timetable"

    fun live(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(LIVE, true)

    /** Called from the UI when capabilities change. Nothing is hidden before the model list has loaded, so the default is true. */
    fun setLive(ctx: Context, on: Boolean) {
        val sp = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (sp.getBoolean(LIVE, true) == on && sp.contains(LIVE)) return
        sp.edit().putBoolean(LIVE, on).apply()
        scope.launch { render(ctx.applicationContext) }
    }

    /** Re-draws when an automation, Your turn count, or the setup state changes. Started once from the Application. */
    fun watch(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            combine(
                AppDb.get(app).dao().automations(),
                ActionsStore.flow(app).map { it.count to it.overdueCount }.distinctUntilChanged(),
                Prefs.get(app).flow.map { it.onboarded }.distinctUntilChanged(),
            ) { a, t, o -> Triple(a, t, o) }
                .collect { runCatching { render(app) } }
        }
    }

    /** Opens the chat with a new draft. Called by MainActivity for the widget's entry link. */
    fun handle(intent: Intent?) {
        if (intent?.data?.toString() == ASK && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) Handoff.offer(Prefill(""))
    }

    private fun ids(ctx: Context) = AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, CabooseWidget::class.java))
    fun placed(ctx: Context) = ids(ctx).isNotEmpty()

    suspend fun render(ctx: Context, only: IntArray? = null) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ids = only ?: ids(ctx)
        if (ids.isEmpty()) return
        val list = AppDb.get(ctx).dao().automationsOnce()
        val (turnCount, turnOverdue) = ActionsStore.count(ctx)
        val signedIn = Prefs.get(ctx).value.onboarded
        val live = live(ctx)
        val fontScale = ctx.resources.configuration.fontScale
        ids.forEach { id ->
            val o = mgr.getAppWidgetOptions(id)
            val locked = o.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, -1) == AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD
            val model = WidgetLogic.build(signedIn, live, locked, list, ZonedDateTime.now(), turnCount, turnOverdue)
            // Android gives two heights: the lower is for landscape, the higher for portrait.
            fun at(key: String) = views(ctx, model, WidgetLogic.fit(o.getInt(key, 0).takeIf { it > 0 } ?: 130, fontScale))
            mgr.updateAppWidget(id, RemoteViews(at(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT), at(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)))
        }
    }

    private fun vis(b: Boolean) = if (b) View.VISIBLE else View.GONE

    internal fun views(ctx: Context, m: WidgetModel, fit: WidgetFit): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_caboose).apply {
        val top = fit.showTop && m.kind != WidgetKind.SIGNED_OUT
        fun px(dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
        // The corners are round, so the sides keep some room also where there is none above and below.
        setViewPadding(R.id.w_root, px(maxOf(fit.padding, 8)), px(fit.padding), px(maxOf(fit.padding, 8)), px(fit.padding))
        setViewVisibility(R.id.w_line, vis(fit.showTop))
        val showTurn = fit.showTop && m.kind != WidgetKind.SIGNED_OUT && m.turnLine.isNotEmpty()
        setViewVisibility(R.id.w_turn, vis(showTurn))
        setViewVisibility(R.id.w_turn_lamp, vis(m.turnOverdue))
        setTextViewText(R.id.w_turn_text, m.turnLine)
        setViewVisibility(R.id.w_top, vis(top))
        setViewVisibility(R.id.w_signed_out, vis(fit.showTop && m.kind == WidgetKind.SIGNED_OUT))
        setTextViewText(R.id.w_label, m.label)
        setTextViewText(R.id.w_time, m.time)
        setTextViewText(R.id.w_title, m.title)
        setTextViewText(R.id.w_sub, m.sub)
        setViewVisibility(R.id.w_sub, vis(fit.showSub && m.sub.isNotEmpty()))
        setViewVisibility(R.id.w_lamp, vis(m.lamp != WidgetLamp.NONE))
        setViewVisibility(R.id.w_ask, vis(m.showEntry))
        setViewVisibility(R.id.w_voice, vis(m.showVoice))
        setViewVisibility(R.id.w_open, vis(m.showOpen))
        setOnClickPendingIntent(R.id.w_turn, Links.pending(ctx, 5, TIMETABLE))
        setOnClickPendingIntent(R.id.w_top, Links.pending(ctx, 1, if (m.kind == WidgetKind.SIGNED_OUT) null else TIMETABLE))
        setOnClickPendingIntent(R.id.w_signed_out, Links.pending(ctx, 2, null))
        setOnClickPendingIntent(R.id.w_open, Links.pending(ctx, 2, null))
        setOnClickPendingIntent(R.id.w_ask, Links.pending(ctx, 3, ASK))
        setOnClickPendingIntent(R.id.w_voice, Links.pending(ctx, 4, LIVE_LINK))
    }
}
