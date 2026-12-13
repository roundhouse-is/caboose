package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Jobs
import app.caboose.audio.ReadAloud
import app.caboose.audio.Speaker
import app.caboose.data.ModelJob
import app.caboose.net.VoiceNames
import app.caboose.net.Rh
import app.caboose.net.Unreachable
import app.caboose.net.Voice
import app.caboose.net.Voices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** More voices than this get a search field, and the rest stands behind a button. */
private const val FEW = 12
private const val SAMPLE = "Hello. This is how your answers will sound."

/** The one voice of Read aloud, Audio mode and Live. A tap picks a voice and plays it, so it is heard before it is needed. */
@Composable
fun VoiceSettings(app: AppVm) {
    val s by app.settings.collectAsStateWithLifecycle()
    val sv = s.of(ModelJob.Tts)
    val model = Jobs.use(s, ModelJob.Tts)?.model.orEmpty()
    val links by GatewayLink.all.collectAsStateWithLifecycle()
    val away = links[sv.id]?.takeIf { it.link == Link.Down || it.link == Link.Refused }?.note.orEmpty()
    val scope = rememberCoroutineScope()
    val speaker = remember { Speaker() }
    var voices by remember(sv.id, sv.url, model) { mutableStateOf(Voices.known(sv, model)) }
    var loading by remember(sv.id, sv.url, model) { mutableStateOf(voices.isEmpty()) }
    var trying by remember { mutableStateOf("") }
    var playing by remember { mutableStateOf(false) }
    var fault by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var typed by remember { mutableStateOf("") }
    var words by remember { mutableStateOf("") }
    var whole by remember(sv.id, model) { mutableStateOf(false) }

    LaunchedEffect(sv.url, sv.key, model, away.isEmpty()) {
        Voices.load(sv, model).let { if (it.isNotEmpty()) { voices = it; Voices.settle(app.prefs, it) } }
        loading = false
    }
    DisposableEffect(Unit) { onDispose { speaker.stop() } }

    /** Plays [v]. A typed name is kept only once the server has spoken in it. */
    fun hear(v: String, keep: Boolean) {
        val again = trying == v
        job?.cancel(); speaker.stop(); trying = ""; playing = false; fault = ""
        if (again) return
        trying = v
        job = scope.launch {
            try {
                val now = app.prefs.value
                val (pcm, rate) = Rh(now, ModelJob.Tts).speech(SAMPLE, Jobs.use(now, ModelJob.Tts)?.model.orEmpty(), v)
                if (keep) { app.prefs.update { it.copy(ttsVoice = v) }; typed = "" }
                playing = true
                speaker.play(pcm, rate, now.ttsSpeed)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { if (e is Unreachable) GatewayLink.down(e) else fault = ReadAloud.why(e, v).let { if (it == ReadAloud.UNREADABLE) "The server could not speak in the voice ${Voices.name(s, v)}.${if (keep) " Check its name." else ""}" else it } }
            if (trying == v) { trying = ""; playing = false }
        }
    }

    Stencil("Speed", modifier = Modifier.padding(bottom = 2.dp).semantics { heading() })
    Segmented(SpeechSpeed.all.map { it.first }, SpeechSpeed.name(s.ttsSpeed)) { n -> app.prefs.update { it.copy(ttsSpeed = SpeechSpeed.of(n)) } }
    Text("Read aloud and Live. Clips from Audio mode keep their normal speed.", style = T.small, color = C.text2)
    Stencil("Voice", modifier = Modifier.padding(top = 12.dp, bottom = 2.dp).semantics { heading() })
    Text("For Read aloud, Audio mode and Live. Tap a voice to use it and hear it.", style = T.small, color = C.text2)
    val language = java.util.Locale.getDefault().language
    // The order is made once, so that a tap does not move the rows.
    val all = remember(voices, language) { VoiceNames.order(VoiceNames.of(voices.ifEmpty { listOf(Voice(s.ttsVoice)) }), language, s.ttsVoice) }
    val long = all.size > FEW
    if (long) SearchField(words, "Find a voice", Modifier.padding(vertical = 4.dp)) { words = it }
    val found = if (long && words.isNotBlank()) VoiceNames.find(all, words) else all
    val shown = if (long && !whole && words.isBlank()) all.take(FEW) else found
    Column(Modifier.selectableGroup()) {
        shown.forEachIndexed { i, v ->
            if (i > 0) Rule()
            val on = v.id == s.ttsVoice
            val state = if (trying != v.id) "" else if (playing) "Playing" else "Getting the sound"
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape)
                .selectable(on, role = Role.RadioButton) { if (trying != v.id) app.prefs.update { it.copy(ttsVoice = v.id) }; hear(v.id, keep = false) }
                .semantics { if (state.isNotEmpty()) stateDescription = state }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RadioMark(on)
                Column(Modifier.weight(1f)) {
                    // The line below says what tells two of the same name apart.
                    Text(if (v.about.isNotEmpty() && v.name.endsWith(", ${v.about}", true)) v.name.dropLast(v.about.length + 2) else v.name, style = T.body, color = C.text)
                    if (v.about.isNotEmpty()) Text(v.about, style = T.small, color = C.text2)
                }
                if (state.isNotEmpty()) Text(state, style = T.small, color = C.text2)
            }
        }
    }
    if (shown.isEmpty()) Text("No voice has that name.", style = T.small, color = C.text)
    if (long && !whole && words.isBlank()) TextAction("All ${all.size} voices") { whole = true }
    if (away.isNotEmpty()) Text(away, style = T.small, color = C.text2)
    else if (voices.isEmpty() && !loading) {
        Text("This server does not list its voices. Type the name of one it has.", style = T.small, color = C.text2)
        Field(typed, "Voice name", mono = true, label = "Voice name") { typed = it }
        PrimaryButton(if (trying.isNotEmpty() && trying == typed.trim()) "Stop" else "Try it and use it", Modifier.fillMaxWidth(), enabled = typed.isNotBlank()) { hear(typed.trim(), keep = true) }
    }
    Spoken(fault)
}

/** The player changes the speed and keeps the pitch, because speech servers differ in what they accept. */
object SpeechSpeed {
    val all = listOf("0.8x" to 0.8f, "1x" to 1f, "1.25x" to 1.25f, "1.5x" to 1.5f)
    fun name(v: Float) = all.minBy { kotlin.math.abs(it.second - v) }.first
    fun of(name: String) = all.firstOrNull { it.first == name }?.second ?: 1f
}
