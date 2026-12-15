package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.agent.ToolStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/** The example acts out a short read before it asks, so that its order can be followed. */
private const val EXAMPLE_READS_MS = 1_200L

/**
 * A short chat to look at before there is a server. Every word is fixed here. It is drawn with the parts of the real chat and has nothing
 * behind it: no model, no tool and no storage, so it does nothing on the phone and leaves nothing.
 */
object Example {
    const val NOTE = "This is an example. The words are fixed, no model wrote them, and nothing happens on your phone."
    const val ASK = "When is my dentist appointment? And set a timer for 20 minutes."
    const val SUMMARY = "Start a 20 minute timer"
    const val END = "End of the example. Your calendar was not read and no timer was set. The real Caboose asks like this before it changes something on your phone or in a connected service, or sends a message."
    enum class At { Reading, Asking, Allowed, Skipped }

    private val read = ToolStep("1", "calendar.read", """{"from":"today"}""", "done", "Dentist, Thursday 15:00 to 15:30", ms = 400)
    private val timer = ToolStep("2", "timer.set", """{"seconds_n":1200}""", "waiting", risk = "phone")
    fun steps(at: At): List<ToolStep> = when (at) {
        At.Reading -> listOf(read.copy(status = "running", result = "", ms = 0)); At.Asking -> listOf(read, timer)
        At.Allowed -> listOf(read, timer.copy(status = "done", decision = "once", ms = 200)); At.Skipped -> listOf(read, timer.copy(status = "denied", decision = "skipped"))
    }
    fun answer(at: At): String = when (at) {
        At.Allowed -> "Your dentist appointment is on **Thursday at 15:00**. The timer for 20 minutes is in your clock app."
        At.Skipped -> "Your dentist appointment is on **Thursday at 15:00**. I did not set the timer, because you said no."
        else -> ""
    }
    val gate get() = GateReq(timer, SUMMARY, CompletableDeferred())
}

@Composable
fun ColumnScope.ExampleChat() {
    var at by rememberSaveable { mutableStateOf(Example.At.Reading) }
    LaunchedEffect(at) { if (at == Example.At.Reading) { delay(EXAMPLE_READS_MS); at = Example.At.Asking } }
    val steps = Example.steps(at)
    Panel(border = C.amber) { Text(Example.NOTE, style = T.small, color = C.text, modifier = Modifier.padding(12.dp)) }
    Box(Modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.CenterEnd) { UserBubble(Example.ASK) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AnswerMark()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Stencil("Example answer", C.accentText)
            StepsView(steps, startOpen = true, live = Example.answer(at).isEmpty())
            if (at == Example.At.Asking) GateCard(remember { Example.gate }, onAllow = { at = Example.At.Allowed }, onDeny = { at = Example.At.Skipped })
            if (Example.answer(at).isNotEmpty()) {
                Receipt(steps.last(), if (at == Example.At.Skipped) ({ at = Example.At.Asking }) else null)
                Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) { Markdown(Example.answer(at)) }
            }
        }
    }
    if (Example.answer(at).isNotEmpty()) Text(Example.END, style = T.small, color = C.text2)
}
