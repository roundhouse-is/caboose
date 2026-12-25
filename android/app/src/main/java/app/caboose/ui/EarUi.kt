package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.speech.*

private const val OFFER = "This phone can write down what you say. It understands German, English and 23 more languages, and your voice stays here."

/** Nobody hears yet, and a person has to say who should: nothing was begun. */
internal fun choosing(at: EarState.At) = at == EarState.At.None || at == EarState.At.Broken
internal fun earTitle(at: EarState.At) = if (choosing(at)) "How should Caboose listen?" else "Listen on this phone"

/** The two ways to be heard when no server listens, side by side until one is taken. [then] is what the person came for, [onService] adds a server. */
@Composable
internal fun EarChoice(s: Settings, then: String, onService: () -> Unit, onThen: () -> Unit) {
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    if (!choosing(ear.at)) { EarOffer("", then, onThen); return }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(ServerLogic.deaf(s), style = T.body, color = C.text2)
        Way("With a voice service") {
            Text("Add a server that can listen and speak. Your voice then goes to it, and it may cost money.", style = T.body, color = C.text2)
            OutlineButton("Add a voice service", Modifier.fillMaxWidth(), onClick = onService)
        }
        Way("On this phone") {
            Text("Your voice stays here, at no extra cost. It knows German, English and 23 more languages.", style = T.body, color = C.text2)
            if (ear.at == EarState.At.Broken) {
                Text(ear.note, style = T.body, color = C.accentText, modifier = Told)
                if (ear.complete) {
                    Text("The download is on this phone, but it did not start.", style = T.body, color = C.text2)
                    OutlineButton("Delete download", Modifier.fillMaxWidth()) { PhoneEar.delete() }
                } else EarLoad(ear.done, brief = true)
            } else EarLoad(ear.done, brief = true)
        }
    }
}

@Composable
private fun Way(title: String, content: @Composable ColumnScope.() -> Unit) = Panel {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(title, style = T.bold, color = C.text, modifier = Modifier.semantics { heading() }); content() }
}

/** The size, and the buttons that begin the download. [done] bytes are here already. [brief] is beside the other way: the size stands there once, and neither button stands out. */
@Composable
private fun EarLoad(done: Long, brief: Boolean = false) {
    val size = megabytes(EarModel.bytes)
    if (!brief || PhoneEar.metered() || done in 1 until EarModel.bytes) Text("One download of $size" + if (done in 1 until EarModel.bytes) ", ${megabytes(done)} of it is here." else ".", style = T.body, color = C.text)
    if (PhoneEar.metered()) {
        Text("You are on mobile data.", style = T.body, color = C.text)
        ButtonPair { OutlineButton("Wait for Wi-Fi") { PhoneEar.load(mobile = false) }; PrimaryButton("Use mobile data") { PhoneEar.load(mobile = true) } }
    } else if (brief) OutlineButton("Download $size", Modifier.fillMaxWidth()) { PhoneEar.load(mobile = false) }
    else PrimaryButton("Download $size", Modifier.fillMaxWidth()) { PhoneEar.load(mobile = false) }
}

/** The download of the hearing of the phone, from the offer to the end of it. [then] is what the person came for. */
@Composable
internal fun EarOffer(why: String, then: String, onThen: (() -> Unit)?) {
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    val size = megabytes(EarModel.bytes)
    fun far() = "${megabytes(ear.done).removeSuffix(" MB")} of $size"
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (ear.at) {
            EarState.At.Unfit -> Text(ear.note, style = T.body, color = C.text2)
            EarState.At.None -> {
                Text(if (why.isEmpty()) OFFER else "$why $OFFER", style = T.body, color = C.text2)
                EarLoad(ear.done)
            }
            EarState.At.Broken -> {
                Text(ear.note, style = T.body, color = C.accentText, modifier = Told)
                if (ear.complete) {
                    Text("The download is on this phone, but it did not start.", style = T.body, color = C.text2)
                    OutlineButton("Delete download", Modifier.fillMaxWidth()) { PhoneEar.delete() }
                } else {
                    EarLoad(ear.done)
                    if (ear.done > 0) OutlineButton("Delete download", Modifier.fillMaxWidth()) { PhoneEar.delete() }
                }
            }
            EarState.At.Waiting -> {
                Text("Waiting for ${if (PhoneEar.metered()) "Wi-Fi" else "a connection"}, ${far()}. It goes on by itself.", style = T.body, color = C.text, modifier = Told)
                ButtonPair { OutlineButton("Stop") { PhoneEar.stop() }; if (PhoneEar.metered()) PrimaryButton("Use mobile data") { PhoneEar.load(mobile = true) } }
            }
            EarState.At.Loading, EarState.At.Checking -> {
                val checks = ear.at == EarState.At.Checking
                Text(if (checks) "Downloaded. Starting it once to see that it works." else "Downloading, ${far()}", style = T.body, color = C.text)
                if (checks) LinearProgressIndicator(Modifier.fillMaxWidth(), color = C.accent, trackColor = C.line)
                else LinearProgressIndicator({ ear.done.toFloat() / EarModel.bytes }, Modifier.fillMaxWidth().semantics { contentDescription = "Download" }, color = C.accent, trackColor = C.line)
                if (!checks) { Text("You can leave Caboose meanwhile.", style = T.small, color = C.text2); OutlineButton("Stop") { PhoneEar.stop() } }
            }
            EarState.At.Ready -> {
                Text("This phone is ready to listen.", style = T.body, color = C.text, modifier = Told)
                if (onThen != null) PrimaryButton(then, Modifier.fillMaxWidth(), onClick = onThen)
            }
        }
    }
}

/** Opened by the microphone in a chat when nobody can hear yet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EarSheet(s: Settings, onClose: () -> Unit, onService: () -> Unit, onDictate: () -> Unit) {
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Display(earTitle(ear.at), 26)
            EarChoice(s, "Dictate", onService, onDictate)
        }
    }
}

/** What Voice in Settings says of the server that listens. A server without a name is "your server". */
internal object WhoListensWords {
    fun goes(name: String) = "Your voice goes to ${name.ifBlank { "your server" }}."
}

/** Who listens now, or null while nobody does. */
@Composable
internal fun hearer(s: Settings, lists: Map<String, SavedList>): Who? {
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    val system by SystemEar.availableFlow.collectAsStateWithLifecycle()
    return WhoHears.now(s, lists, phone = ear.at == EarState.At.Ready, fits = ear.at != EarState.At.Unfit, system = system, down = false).firstOrNull()
}

/** Who writes down what is said, for Voice in Settings. */
@Composable
internal fun WhoListens(app: AppVm, s: Settings) {
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    val system by SystemEar.availableFlow.collectAsStateWithLifecycle()
    val fits = ear.at != EarState.At.Unfit
    val ready = ear.at == EarState.At.Ready
    val own = if (fits) ready else system
    val server = Jobs.use(s, ModelJob.Stt, lists) != null
    val by = hearer(s, lists)
    Section("Who listens", Modifier.padding(top = 12.dp, bottom = 2.dp))
    val name = s.of(ModelJob.Stt).name
    val deaf = VoiceWords.deaf(s, lists)
    val label = if (fits) "This phone" else SystemEar.NAME
    val phoneWho = if (fits) Who.Phone else Who.System
    if (server && own) Column(Modifier.selectableGroup()) {
        PickRow(by == Who.Server, "Your server", WhoListensWords.goes(name)) { app.prefs.update { it.copy(phoneHears = false) } }
        Rule()
        PickRow(by == phoneWho, label, if (fits) "Your voice stays here." else SystemEar.GOES) { app.prefs.update { it.copy(phoneHears = true) } }
    } else if (server || own) Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(if (own) label else "Your server", style = T.body, color = C.text)
        Text(
            when {
                own && fits -> "Your voice stays here. $deaf".trim()
                own -> "${SystemEar.GOES} $deaf".trim()
                else -> WhoListensWords.goes(name)
            },
            style = T.small, color = C.text2,
        )
    }
    if (fits && ready) Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("${megabytes(EarModel.bytes)} on this phone.", style = T.small, color = C.text2, modifier = Modifier.weight(1f))
        OutlineButton("Delete", spoken = "Delete the download for listening") { app.prefs.update { it.copy(phoneHears = false) }; PhoneEar.delete() }
    } else if (fits) { if (server) Spacer(Modifier.height(8.dp)); EarOffer(if (server) "" else deaf, "", null) }
    else if (!system) {
        if (server) Text(ear.note, style = T.small, color = C.text2)
        else EarOffer(deaf, "", null)
    }
}
