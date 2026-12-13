package app.caboose.browser

enum class Mode(val tag: String) {
    Idle("READY"), Running("WORKING"), Waiting("NEEDS OK"), Yours("YOUR TURN"), Stopped("STOPPED");
    /** A reply is using the browser. */
    val active get() = this == Running || this == Waiting || this == Yours
}

/** The card the app draws from the real call. [act] is null for a site approval. */
data class Approval(val title: String, val host: String, val lines: List<String>, val consequence: String, val act: Act?, val always: Boolean)

data class TraceStep(val verb: String, val target: String, val state: String)

/** [turn]: why it is the user's turn, or null when they took over by themselves. [tucked]: they closed the panel while the agent works. [drawn]: the view shows a page. */
data class BrowserUi(
    val visible: Boolean = false, val mode: Mode = Mode.Idle, val url: String = "", val title: String = "",
    val step: Int = 0, val trace: List<TraceStep> = emptyList(), val approval: Approval? = null,
    val turn: YourTurn? = null, val tucked: Boolean = false, val drawn: Boolean = false,
) {
    val host: String get() = url.substringAfter("://").substringBefore('/').substringBefore('?')

    /** One line for the chat: what the agent does now, or what it waits for. */
    fun doing(): String = when (mode) {
        Mode.Yours -> turn?.copy("page", "tap Continue") ?: "You are driving. Hand back when you are done."
        Mode.Waiting -> approval?.let { "Open it to answer: " + it.title.substringBefore(" - ").lowercase() + "." } ?: "Needs your OK."
        Mode.Running -> trace.lastOrNull()?.let { (it.verb + ": " + it.target).take(120) + if (it.state == "running") "" else ", ${it.state}" } ?: "Starting."
        Mode.Idle -> "Ready."
        Mode.Stopped -> "Stopped. Nothing more will be done."
    }
}

// Every change of state. One that makes no sense in the present mode changes nothing, so Stop always wins.

private fun BrowserUi.cut(state: String) = trace.map { if (it.state == "running") it.copy(state = state) else it }

/** A reply starts to use the browser. This is also what ends an earlier Stop. */
fun BrowserUi.begin() = copy(mode = Mode.Running, step = 0, trace = emptyList(), approval = null, turn = null, tucked = false)
/** The reply that used the browser is over. The page stays open for the user. */
fun BrowserUi.finish() = if (mode.active) copy(mode = Mode.Idle, approval = null, turn = null, trace = cut("stopped"), tucked = false) else copy(tucked = false)
fun BrowserUi.stop() = copy(mode = Mode.Stopped, approval = null, turn = null, trace = cut("stopped"), tucked = false)
fun BrowserUi.touched() = if (mode == Mode.Running) copy(mode = Mode.Yours) else this
fun BrowserUi.need(t: YourTurn) = if (mode == Mode.Running) copy(mode = Mode.Yours, turn = t, visible = true, tucked = false) else this
fun BrowserUi.handedBack() = if (mode == Mode.Yours) copy(mode = Mode.Running, turn = null) else this
fun BrowserUi.ask(a: Approval) = if (mode == Mode.Stopped) this else copy(mode = Mode.Waiting, approval = a, visible = true, tucked = false)
fun BrowserUi.answered() = if (mode == Mode.Waiting) copy(mode = Mode.Running, approval = null) else copy(approval = null)
fun BrowserUi.opened() = copy(visible = true, tucked = false)
/** The agent opened a page. A panel the user closed stays closed. */
fun BrowserUi.paged() = if (tucked) this else copy(visible = true)
/** A page is there to see. Until the first one the view is empty, and white in a dark theme. */
fun BrowserUi.drew() = copy(drawn = true)
fun BrowserUi.closed() = copy(visible = false, tucked = mode.active)
