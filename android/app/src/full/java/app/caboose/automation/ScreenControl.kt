package app.caboose.automation

import app.caboose.browser.Act
import app.caboose.browser.Control
import app.caboose.browser.ControlJudge

/** An element of another app's screen as a [Control], and the few presses that need no judging. */
object ScreenControl {
    fun control(e: ScreenEl, s: Shot, enter: Boolean) = Control(
        s.app, s.title.takeIf { it.isNotBlank() && it != s.app } ?: s.texts.firstOrNull().orEmpty(),
        when { enter -> "Enter key in this field"; e.kind == "item" -> "entry in a list or menu"; else -> e.kind.substringBefore(" (") },
        if (e.label == "no label") "" else e.label, e.near,
        s.els.any { it.kind == "field" && it.secret == null && it.value.isNotBlank() },
    )

    /**
     * One of several rows with a sender, a subject and a time, or the like. A row opens, and its words are somebody
     * else's: a mail about a payment is not a payment. A row with an amount is judged all the same.
     */
    fun isRow(e: ScreenEl, s: Shot): Boolean {
        fun many(x: ScreenEl) = x.kind == "item" && x.label.count { it == ',' } >= 2
        return many(e) && !ScreenPolicy.money.containsMatchIn(e.label) && s.els.count(::many) >= 3
    }

    suspend fun act(judge: ControlJudge, e: ScreenEl, s: Shot, enter: Boolean): Act? = when {
        // A tap into a field only moves the cursor.
        !enter && e.kind == "field" -> null
        !enter && isRow(e, s) -> null
        else -> judge.act(control(e, s, enter), if (enter) ScreenPolicy.classifyEnter(e) else ScreenPolicy.classify(e, s))
    }
}
