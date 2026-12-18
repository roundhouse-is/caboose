package app.caboose.automation

/** What the overlay, the notification and the task card in chat show. */
enum class ScreenMode(val tag: String) {
    Idle("READY"), Running("WORKING"), Waiting("NEEDS OK"), Yours("YOUR TURN"), Stopped("STOPPED"), Off("OFF"), Done("DONE");
    val active get() = this == Running || this == Waiting || this == Yours
}

data class Choice(val id: String, val label: String, val main: Boolean = false)

/** A card the app draws over the other app. Every word comes from the real call and the real screen, never from the agent. */
data class ScreenCard(val title: String, val app: String, val lines: List<String>, val consequence: String, val choices: List<Choice>)

data class ScreenStep(val verb: String, val target: String, val state: String = "running", val ms: Long = 0) {
    fun label(): String = when {
        verb.isBlank() -> target
        target.isBlank() -> verb
        else -> "$verb: $target"
    }
}

enum class RouteKind(val tag: String) { Direct("DIRECT ROUTE"), Fallback("USED THE SCREEN"), Screen("USED THE SCREEN") }
data class ScreenRoute(val kind: RouteKind, val line: String)

data class ScreenUi(
    val mode: ScreenMode = ScreenMode.Idle, val app: String = "", val step: Int = 0, val trace: List<ScreenStep> = emptyList(),
    val card: ScreenCard? = null, val attention: Attention? = null, val sent: List<String> = emptyList(), val startedAt: Long = 0,
    /** The chat waits for an answer from the user, for a tool that has nothing to do with the screen. */
    val question: Boolean = false,
    /** When the user last chose on a card, in `SystemClock.uptimeMillis()`. */
    val choseAt: Long = 0,
    val route: ScreenRoute? = null,
    val chat: String = "",
) {
    fun showCard(chatId: String = ""): Boolean =
        mode.active || (mode == ScreenMode.Done && route?.kind == RouteKind.Direct && (chat.isEmpty() || chatId.isEmpty() || chat == chatId))

    val cardDone: Boolean get() = mode == ScreenMode.Done || (route?.kind == RouteKind.Direct && trace.lastOrNull()?.state == "done")
    val cardTag: String get() = if (cardDone) ScreenMode.Done.tag else mode.tag
    val showStop: Boolean get() = mode.active && !cardDone

    /** The last line of a task says what did and did not happen. */
    fun endLine(): String {
        val did = if (sent.isEmpty()) "Nothing was sent." else "Already done: " + sent.joinToString(", ") + "."
        val n = "$step step" + if (step == 1) "" else "s"
        return when (mode) {
            ScreenMode.Stopped -> "Stopped. $n done. $did"
            ScreenMode.Off -> "Screen control is off in Android. Turn it on to continue. $n done. $did"
            else -> "Done in $n."
        }
    }
}

/** What stays on the glass for a moment when a task is over and the user is still in another app. */
enum class Ending(val text: String) {
    Answer("Done. See the answer"),
    /** The turn ended, for example because the gateway was lost, and wrote no answer. */
    NoAnswer("Ended without an answer. See why"),
    Stopped("Stopped. Open Caboose"),
}

sealed interface ScreenEvent {
    data class Begin(val at: Long, val chat: String = "") : ScreenEvent
    data class Using(val app: String) : ScreenEvent
    data class Step(val verb: String, val target: String) : ScreenEvent
    data class StepEnd(val state: String, val ms: Long = 0, val target: String? = null, val verb: String? = null) : ScreenEvent
    data class Route(val route: ScreenRoute) : ScreenEvent
    data class Ask(val card: ScreenCard) : ScreenEvent
    data object Answered : ScreenEvent
    /** The user touched the screen while the agent was driving. */
    data object Touched : ScreenEvent
    /** The user chose on a card, at this uptime. */
    data class Chose(val at: Long) : ScreenEvent
    /** Android says a touch landed outside the pill, at this uptime. The tap on a card's button is reported too, and sometimes after the card was answered. */
    data class Outside(val at: Long) : ScreenEvent
    data class Need(val what: Attention) : ScreenEvent
    /** The user closed the "your turn" card to act. The agent stays paused. */
    data object TakeOver : ScreenEvent
    data object HandBack : ScreenEvent
    data class Question(val open: Boolean) : ScreenEvent
    data class Acted(val what: String) : ScreenEvent
    data object Stop : ScreenEvent
    data object Revoked : ScreenEvent
    data object Finish : ScreenEvent
}

private const val MAX_TRACE = 60

/** The whole life of a task. An event that makes no sense in the present mode changes nothing. */
fun ScreenUi.on(e: ScreenEvent): ScreenUi {
    fun end(m: ScreenMode, left: String) = if (!mode.active) this else copy(mode = m, card = null, attention = null, question = false, trace = trace.map { if (it.state == "running") it.copy(state = left) else it })
    return when (e) {
        is ScreenEvent.Begin -> if (mode.active) this else ScreenUi(ScreenMode.Running, startedAt = e.at, chat = e.chat)
        is ScreenEvent.Using -> copy(app = e.app)
        is ScreenEvent.Step -> if (mode != ScreenMode.Running) this else copy(step = step + 1, trace = (trace + ScreenStep(e.verb, e.target)).takeLast(MAX_TRACE))
        is ScreenEvent.StepEnd -> copy(trace = trace.mapIndexed { i, s -> if (i == trace.lastIndex && s.state == "running") s.copy(verb = e.verb ?: s.verb, state = e.state, ms = e.ms, target = e.target ?: s.target) else s })
        is ScreenEvent.Route -> if (mode.active) copy(route = e.route) else this
        is ScreenEvent.Ask -> if (mode == ScreenMode.Running) copy(mode = ScreenMode.Waiting, card = e.card) else this
        ScreenEvent.Answered -> if (mode == ScreenMode.Waiting) copy(mode = ScreenMode.Running, card = null) else this
        // While the chat asks, nothing is being driven, and the user has to touch the phone to answer.
        ScreenEvent.Touched -> if (mode == ScreenMode.Running && !question) copy(mode = ScreenMode.Yours) else this
        is ScreenEvent.Chose -> copy(choseAt = maxOf(choseAt, e.at))
        is ScreenEvent.Outside -> if (e.at <= choseAt) this else on(ScreenEvent.Touched)
        is ScreenEvent.Need -> if (mode == ScreenMode.Running || mode == ScreenMode.Yours) copy(mode = ScreenMode.Yours, attention = e.what) else this
        ScreenEvent.TakeOver -> copy(attention = null)
        ScreenEvent.HandBack -> if (mode == ScreenMode.Yours) copy(mode = ScreenMode.Running, attention = null) else this
        is ScreenEvent.Question -> if (mode.active) copy(question = e.open) else this
        is ScreenEvent.Acted -> copy(sent = sent + e.what)
        ScreenEvent.Stop -> end(ScreenMode.Stopped, "stopped")
        ScreenEvent.Revoked -> end(ScreenMode.Off, "stopped")
        ScreenEvent.Finish -> end(ScreenMode.Done, "done")
    }
}
