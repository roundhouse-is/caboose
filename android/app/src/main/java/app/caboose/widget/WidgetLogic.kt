package app.caboose.widget

import app.caboose.actions.ActionRules
import app.caboose.actions.DayList
import app.caboose.data.Automation
import app.caboose.surfaces.Plan
import app.caboose.surfaces.Repeat
import java.time.DayOfWeek
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

enum class WidgetKind { BOOKED, NEXT, FAULT, EMPTY, PAUSED, SIGNED_OUT }

internal const val TOMORROW = "TOMORROW"

enum class WidgetLamp { NONE, RED }

/** Everything the home-screen widget draws, as plain text and flags. No Android types, so it can be tested. */
data class WidgetModel(
    val kind: WidgetKind,
    val label: String,
    val title: String,
    val time: String,
    val sub: String,
    val lamp: WidgetLamp,
    val showEntry: Boolean,
    val showVoice: Boolean,
    val turnLine: String = "",
    val turnOverdue: Boolean = false,
) {
    /** Signed out: one button in place of the entry row. */
    val showOpen get() = !showEntry
    /** A booking in one line, "11:30 Pick-up" or "Tomorrow 06:00 Flight". */
    val oneLine get() = listOf(if (label == TOMORROW) "Tomorrow" else "", time, title).filter { it.isNotEmpty() }.joinToString(" ")
}

/** How much of the widget fits the size the launcher gave it. [padding] is in dp. [oneLine]: under the count only one line fits, so a booking says "11:30 Pick-up" in it. */
data class WidgetFit(val showTop: Boolean, val showSub: Boolean, val padding: Int, val oneLine: Boolean = false)

object WidgetLogic {
    const val SCHEDULED = "Scheduled run"
    /** The buttons with the edge, the red line and the gap. The run's label and title, and the line below them, share what is left. */
    private const val REST_DP = 80
    private const val TOP_DP = 36
    private const val SUB_DP = 16
    private const val TURN_DP = 22
    private const val BUTTON_DP = 48
    private const val PADDING_DP = 12
    private const val BIG_FONT = 1.5f

    fun fit(heightDp: Int, fontScale: Float) = WidgetFit(
        showTop = heightDp - REST_DP >= TOP_DP * fontScale,
        // The relative-time line goes first, for height and at large text.
        showSub = fontScale < BIG_FONT && heightDp - REST_DP >= (TOP_DP + SUB_DP) * fontScale,
        // One cell holds the buttons only, so the edge gives way before they are cut.
        padding = ((heightDp - BUTTON_DP) / 2).coerceIn(0, PADDING_DP),
        oneLine = heightDp - REST_DP < (TOP_DP + TURN_DP) * fontScale,
    )

    /**
     * [signedIn] is false until setup finished. [live] is whatever the app last wrote from its capabilities.
     * [locked] is true when the host is the lock screen: run titles are then hidden.
     */
    fun build(
        signedIn: Boolean,
        live: Boolean,
        locked: Boolean,
        automations: List<Automation>,
        now: ZonedDateTime,
        turnCount: Int = 0,
        turnOverdue: Int = 0,
        /** The next booking, as its kind, its day and its time. Never a name, a place or a number. */
        booked: DayList.Next? = null,
    ): WidgetModel {
        if (!signedIn) return WidgetModel(WidgetKind.SIGNED_OUT, "", "Set up Caboose", "", "", WidgetLamp.NONE, showEntry = false, showVoice = false)
        val turnLine = ActionRules.widgetLine(turnCount, turnOverdue)
        val hasOverdue = turnCount > 0 && turnOverdue > 0
        fun model(kind: WidgetKind, label: String, title: String, time: String, sub: String, lamp: WidgetLamp = WidgetLamp.NONE) =
            WidgetModel(kind, label, title, time, sub, lamp, showEntry = true, showVoice = live, turnLine = turnLine, turnOverdue = hasOverdue)
        fun name(a: Automation) = if (locked || a.name.isBlank()) SCHEDULED else a.name.trim()

        automations.filter { it.enabled && it.lastStatus == "fault" }.maxByOrNull { it.lastRun }?.let {
            return model(WidgetKind.FAULT, "FAILED", name(it), "", "Open to retry", WidgetLamp.RED)
        }
        if (booked != null) return model(WidgetKind.BOOKED, if (booked.tomorrow) TOMORROW else "TODAY", booked.kind, booked.time, "")
        val nexts = automations.map { Plan.nextRun(it.kind, it.hour, it.minute, it.onceAt, it.enabled, now) }
        val i = Plan.nextIndex(nexts)
        if (i >= 0) {
            val t = nexts[i]!!
            return model(WidgetKind.NEXT, "NEXT RUN", name(automations[i]), clock(t), relative(Duration.between(now, t).toMinutes()))
        }
        val paused = automations.any { !it.enabled && !(it.kind == Repeat.ONCE && it.lastRun > 0) }
        return if (paused) model(WidgetKind.PAUSED, "TIMETABLE", "The timetable is paused", "", "")
        else model(WidgetKind.EMPTY, "TIMETABLE", "No runs scheduled", "", "Add one")
    }

    fun clock(t: ZonedDateTime): String =
        t.dayOfWeek.short() + " %02d:%02d".format(t.hour, t.minute)

    private fun DayOfWeek.short() = getDisplayName(TextStyle.SHORT, Locale.ENGLISH).uppercase(Locale.ENGLISH)

    fun relative(minutes: Long): String = when {
        minutes < 1 -> "in under 1 min"
        minutes < 60 -> "in $minutes min"
        minutes < 48 * 60 -> "in ${minutes / 60} h"
        else -> "in ${minutes / (24 * 60)} days"
    }
}
