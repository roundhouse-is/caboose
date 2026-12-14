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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.speech.*

private const val OFFER = "This phone can write down what you say. It understands German, English and 23 more languages, and your voice stays here."

/** The download of the hearing of the phone, from the offer to the end of it. [then] is what the person came for. */
@Composable
internal fun EarOffer(why: String, then: String, onThen: (() -> Unit)?) {
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    val size = megabytes(EarModel.bytes)
    fun far() = "${megabytes(ear.done).removeSuffix(" MB")} of $size"
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (ear.at) {
            EarState.At.Unfit -> Text(ear.note, style = T.body, color = C.text2)
            EarState.At.None, EarState.At.Broken -> {
                if (ear.at == EarState.At.Broken) Text(ear.note, style = T.body, color = C.accentText, modifier = Told)
                else Text(if (why.isEmpty()) OFFER else "$why $OFFER", style = T.body, color = C.text2)
                Text("One download of $size" + if (ear.done in 1 until EarModel.bytes) ", ${megabytes(ear.done)} of it is here." else ".", style = T.body, color = C.text)
                if (PhoneEar.metered()) {
                    Text("You are on mobile data.", style = T.body, color = C.text)
                    ButtonPair { OutlineButton("Wait for Wi-Fi") { PhoneEar.load(mobile = false) }; PrimaryButton("Use mobile data") { PhoneEar.load(mobile = true) } }
                } else PrimaryButton("Download $size", Modifier.fillMaxWidth()) { PhoneEar.load(mobile = false) }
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
internal fun EarSheet(onClose: () -> Unit, onDictate: () -> Unit) =
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Display("Listen on this phone", 26)
            EarOffer("Your server cannot listen.", "Dictate", onDictate)
        }
    }

/** Who writes down what is said, for Voice in Settings. */
@Composable
internal fun WhoListens(app: AppVm, s: Settings) {
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    val ready = ear.at == EarState.At.Ready
    val server = Jobs.use(s, ModelJob.Stt, lists) != null
    val by = WhoHears.now(s, lists, ready, down = false).firstOrNull()
    Section("Who listens", Modifier.padding(top = 12.dp, bottom = 2.dp))
    val name = s.of(ModelJob.Stt).name
    if (server && ready) Column(Modifier.selectableGroup()) {
        PickRow(by == Who.Server, "Your server", "Your voice goes to $name.") { app.prefs.update { it.copy(phoneHears = false) } }
        Rule()
        PickRow(by == Who.Phone, "This phone", "Your voice stays here.") { app.prefs.update { it.copy(phoneHears = true) } }
    } else if (server || ready) Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(if (ready) "This phone" else "Your server", style = T.body, color = C.text)
        Text(if (ready) "Your voice stays here. $name does not listen." else "Your voice goes to $name.", style = T.small, color = C.text2)
    }
    if (ready) Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("${megabytes(EarModel.bytes)} on this phone.", style = T.small, color = C.text2, modifier = Modifier.weight(1f))
        OutlineButton("Delete", spoken = "Delete the download for listening") { app.prefs.update { it.copy(phoneHears = false) }; PhoneEar.delete() }
    } else if (server && ear.at == EarState.At.Unfit) Text(ear.note, style = T.small, color = C.text2)
    else { if (server) Spacer(Modifier.height(8.dp)); EarOffer(if (server) "" else "$name does not listen.", "", null) }
}
