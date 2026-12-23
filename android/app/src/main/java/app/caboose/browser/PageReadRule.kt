package app.caboose.browser

/**
 * The one rule for a hidden page read: nothing is said only when the asked page itself loaded and stood without words,
 * sign-in or form for the full longer wait with every look answered, or when the load ended with a definite answer
 * (a refusal status, no such host, connection refused, or a file that is no page). Every other end stays did not run.
 */
internal class PageReadRule(private val still: Int = 8) {
    enum class End { DidNotRun, Nothing }
    var end: End = End.DidNotRun
        private set
    var shown = false
        private set
    var loaded = false
        private set
    var movedOn = false
        private set
    var sawContent = false
        private set
    private var startedAny = false
    private var quietLooks = 0
    private var lookFailed = false

    /** A main-frame navigation started. A move after the asked page was there is moving on. */
    fun started() {
        startedAny = true
        if (shown || loaded || sawContent) movedOn = true
    }

    /** The asked page itself was committed. */
    fun committed() {
        if (shown) movedOn = true
        shown = true
    }

    /** The load ended. Without any navigation it is an aborted load, a file that is no page. */
    fun finished() {
        if (loaded) movedOn = true
        loaded = true
        if (!startedAny) definite()
    }

    fun sawContent() { sawContent = true }

    /** (b) The load ended with a definite answer. Only before the asked page was there. */
    fun definite() {
        if (!movedOn && !sawContent) end = End.Nothing
    }

    /** One look after the load. True when the page stood without words, sign-in or form for the full longer wait, every look answered. */
    fun look(answered: Boolean, quiet: Boolean, same: Boolean): Boolean {
        if (!loaded) return false
        if (!answered) { lookFailed = true; quietLooks = 0; return false }
        if (!shown || movedOn) return false
        if (lookFailed || !quiet || !same) { quietLooks = 0; return false }
        quietLooks++
        if (quietLooks >= still) { end = End.Nothing; return true }
        return false
    }
}
