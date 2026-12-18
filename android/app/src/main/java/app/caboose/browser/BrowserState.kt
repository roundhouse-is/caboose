package app.caboose.browser

enum class Mode(val tag: String) {
    Idle("READY"), Running("WORKING"), Queued("WAITS ITS TURN"), Waiting("NEEDS OK"), Yours("YOUR TURN"), Stopped("STOPPED");
    /** A reply is using the browser. */
    val active get() = this != Idle && this != Stopped
    /** It goes on only when the person does something. */
    val needsYou get() = this == Waiting || this == Yours
}

/** The card the app draws from the real call. [act] is null when it is about opening a site. [head] is what a notification says first. */
data class Approval(val title: String, val host: String, val lines: List<String>, val consequence: String, val act: Act?, val always: Boolean, val head: String = lines.firstOrNull().orEmpty()) {
    /** What [head] does not say yet. The first line of a press names the button, as the head does. */
    val rest get() = if (act != null) lines.drop(1) else lines - head
    /** For a notification: what would happen, then the rest of the card. */
    fun summary() = (listOf(head) + rest + consequence).joinToString("\n")
}

data class TraceStep(val verb: String, val target: String, val state: String)

/** [turn]: why it is the user's turn, or null when they took over by themselves. [wait]: what stands in the way. [drawn]: the view shows a page. */
data class BrowserUi(
    val mode: Mode = Mode.Idle, val url: String = "", val title: String = "",
    val step: Int = 0, val trace: List<TraceStep> = emptyList(), val approval: Approval? = null,
    val turn: YourTurn? = null, val wait: Wait? = null, val drawn: Boolean = false,
    val privateTask: Boolean = false,
) {
    val host: String get() = url.substringAfter("://").substringBefore('/').substringBefore('?')
    /** The site to name on a card: the one that is asked for or waited for, before the page is there. */
    val site: String get() = approval?.host ?: (wait as? Wait.Site)?.site ?: host.ifBlank { trace.lastOrNull { it.verb == "Open" }?.target.orEmpty() }

    /** One line for the chat: what the agent does now, or what it waits for. */
    fun doing(): String = when (mode) {
        Mode.Yours -> turn?.copy("page", "tap Continue") ?: DRIVING
        Mode.Waiting -> approval?.head ?: "Needs your OK."
        Mode.Queued -> if (wait is Wait.Site) "Another task is using this site. This one goes on after it." else "Other browser tasks are running. This one goes on after them."
        Mode.Running -> trace.lastOrNull()?.let { (it.verb + ": " + it.target).take(120) + if (it.state == "running") "" else ", ${it.state}" } ?: "Starting."
        Mode.Idle -> "Ready."
        Mode.Stopped -> "Stopped. Nothing more will be done."
    }

    companion object { const val DRIVING = "You have the page. Caboose goes on when you tap Hand back or close it." }
}

// Every change of state. One that makes no sense in the present mode changes nothing, so Stop always wins.

private fun BrowserUi.cut(state: String) = trace.map { if (it.state == "running") it.copy(state = state) else it }

/** A reply starts to use the browser. This is also what ends an earlier Stop. */
fun BrowserUi.begin() = copy(mode = Mode.Running, step = 0, trace = emptyList(), approval = null, turn = null, wait = null)
/** The reply that used the browser is over. */
fun BrowserUi.finish() = if (mode.active) copy(mode = Mode.Idle, approval = null, turn = null, wait = null, trace = cut("stopped")) else this
fun BrowserUi.stop() = copy(mode = Mode.Stopped, approval = null, turn = null, wait = null, trace = cut("stopped"))
fun BrowserUi.touched() = if (mode == Mode.Running) copy(mode = Mode.Yours) else this
fun BrowserUi.need(t: YourTurn) = if (mode == Mode.Running) copy(mode = Mode.Yours, turn = t) else this
fun BrowserUi.handedBack() = if (mode == Mode.Yours) copy(mode = Mode.Running, turn = null) else this
fun BrowserUi.ask(a: Approval) = if (mode == Mode.Stopped) this else copy(mode = Mode.Waiting, approval = a)
fun BrowserUi.answered() = if (mode == Mode.Waiting) copy(mode = Mode.Running, approval = null) else copy(approval = null)
fun BrowserUi.queued(w: Wait) = if (mode == Mode.Running || mode == Mode.Queued) copy(mode = Mode.Queued, wait = w) else this
fun BrowserUi.admitted() = if (mode == Mode.Queued) copy(mode = Mode.Running, wait = null) else copy(wait = null)
/** The reply works in its browser again after its parts. */
fun BrowserUi.woken() = if (mode == Mode.Idle) copy(mode = Mode.Running) else this
/** A page is there to see. Until the first one the view is empty, and white in a dark theme. */
fun BrowserUi.drew() = copy(drawn = true)
/** The page is gone, after a crash or at the end. */
fun BrowserUi.emptied() = copy(drawn = false, url = "", title = "")
