package app.caboose.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.caboose.agent.Catalog
import app.caboose.computer.ComputerDesk
import app.caboose.computer.ComputerPageWords
import app.caboose.computer.ComputerAsServer
import app.caboose.computer.ComputerWords
import app.caboose.computer.Standing
import app.caboose.computer.WhoAnswers
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** The computer that the chats run on, as the chat on the screen shows it. */
internal class ComputerChat(val desk: ComputerDesk, val name: String, val who: WhoAnswers, val waits: Standing?) {
    /** The question who answers is open, and says all that there is to say. */
    val asks get() = who is WhoAnswers.NotSeen
}

/** Null when the chats run elsewhere. As long as the chat is on the screen it hears the computer, so a question that waits goes out when it can. */
@Composable
internal fun rememberComputerChat(app: AppVm, s: Settings, live: LiveTurn?): ComputerChat? {
    val sv = s.of(ModelJob.Chat)
    val desk = remember(sv.computer) { sv.computer?.let(ComputerAsServer.desk) } ?: return null
    val view by desk.view.collectAsStateWithLifecycle()
    val turn by desk.turn.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(desk, sv.id, sv.name, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { desk.view.drop(1).collect { app.watch.hears(sv, ComputerAsServer.stands(it, sv.name, System.currentTimeMillis() / 1000)) } }
            desk.watch()
        }
    }
    val who = view.computer?.let(WhoAnswers::of) ?: return null
    // The quiet line has been there for one whole answer. With the next question the person has had time to read it.
    val quietly = (who as? WhoAnswers.Known)?.quietly?.service?.service
    var read by rememberSaveable(quietly) { mutableStateOf(false) }
    LaunchedEffect(live != null, quietly) { if (live != null && quietly != null) { if (read) desk.told(quietly) else read = true } }
    val waits = if (live == null || live.text.isNotEmpty()) null else view.standing(true, System.currentTimeMillis() / 1000, turn)?.takeIf { it is Standing.GettingReady || it is Standing.Busy }
    return ComputerChat(desk, sv.name, who, waits)
}

/** Above the message field: who answers, and why an answer takes its time. That one can ask already is no news to somebody who did. */
@Composable
internal fun ComputerInChat(c: ComputerChat, /** For the card. */ room: Boolean = true) {
    val scope = rememberCoroutineScope()
    var going by remember(c.desk) { mutableStateOf(false) }
    var said by remember(c.who) { mutableStateOf<ComputerDesk.Said?>(null) }
    fun go(f: suspend () -> Unit) { if (going) return; going = true; scope.launch { try { f() } finally { going = false } } }
    fun notThis(service: String) = go { said = c.desk.use(service, yes = false) }
    Column(Modifier.fillMaxWidth()) {
        val not = c.who as? WhoAnswers.NotSeen
        if (not != null && room) Column(Modifier.holdsTouch().padding(horizontal = 16.dp, vertical = 8.dp)) { ComputerAnswers(not, c.name, enabled = !going, onNotThis = { notThis(not.service.service) }, onGoOn = { go { c.desk.sees(not.service.service) } }) }
        (c.who as? WhoAnswers.Known)?.quietly?.let { by ->
            val line = ComputerWords.answers(by.service, c.name)
            Quiet(line.title, line.rest) { if (by.mayRefuse) TextAction(ComputerWords.NOT_THIS) { notThis(by.service.service) } }
        }
        c.waits?.let { ComputerWords.line(it, c.name, ownAi = false, System.currentTimeMillis() / 1000) }?.let { Quiet(it.title, if (c.waits is Standing.Busy) it.rest else "") {} }
        said?.let { ComputerPageWords.said(it, c.name, System.currentTimeMillis() / 1000) }?.let { Quiet(it.title, it.rest) {} }
    }
}

@Composable
private fun Quiet(title: String, rest: String, action: @Composable RowScope.() -> Unit) = Box(Modifier.floats(C.surface)) { Notice(C.surface, C.green, {
    Column(Told.padding(vertical = 6.dp)) { Text(listOf(title, rest).filter { it.isNotEmpty() }.joinToString(" "), style = T.small, color = C.text) }
}, action) }

/** Its page among the servers. */
@Composable
internal fun ComputerServerPage(app: AppVm, sv: ModelServer, link: LinkNote?, onBack: () -> Unit) {
    val desk = remember(sv.computer) { sv.computer?.let(ComputerAsServer.desk) }
    val s by app.settings.collectAsStateWithLifecycle()
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    ServerPage(sv.name, onBack) {
        RecheckAway(app)
        // Nobody asked it as a server yet, and its line may be open all the same.
        val here = desk?.view?.collectAsStateWithLifecycle()?.value?.reach == ComputerDesk.Reach.Here
        val (tone, words) = ServerLogic.status(s, sv, link?.takeIf { it.link != Link.Unknown } ?: LinkNote(if (here) Link.Ok else Link.Checking).takeIf { ComputerAsServer.answersChats(s, sv.computer!!) }, network, lists)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(lampColor(tone), 10.dp); Text(words, style = T.body, color = C.text) }
        if (desk != null) { val view by desk.view.collectAsStateWithLifecycle(); ComputerChats(desk, view, sv.name) }
    }
}
