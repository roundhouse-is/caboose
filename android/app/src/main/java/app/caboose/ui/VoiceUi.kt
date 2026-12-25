package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.RtRoutes
import app.caboose.agent.SavedList
import app.caboose.audio.PcmStream
import app.caboose.audio.ReadAloud
import app.caboose.audio.Speaker
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.VoiceNames
import app.caboose.net.Rh
import app.caboose.net.RhModel
import app.caboose.net.Unreachable
import app.caboose.net.Voice
import app.caboose.net.Voices
import app.caboose.speech.LocalVoice
import app.caboose.speech.PhoneVoice
import app.caboose.speech.PhoneVoices
import app.caboose.speech.Who
import app.caboose.speech.WhoSpeaks
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** More voices than this get a search field, and the rest stands behind a button. */
private const val FEW = 12
private const val FEW_OF_PHONE = 5
private const val SAMPLE = "Hello. This is how your answers will sound."

/** The name of the voice that reads aloud now, for the list of settings. */
@Composable
internal fun voiceState(s: Settings, models: List<RhModel>): String {
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val phone by PhoneVoice.voices.collectAsStateWithLifecycle()
    return remember(s, models, lists, phone) { if (WhoSpeaks.now(s, lists, phone.isNotEmpty(), down = false).firstOrNull() == Who.Phone) "This phone" else Voices.name(s, s.ttsVoice) }
}

/** The voice that is being tried: one at a time, whoever it belongs to. */
private class Trying(private val scope: CoroutineScope) {
    private val speaker = Speaker()
    private var job: Job? = null
    var id by mutableStateOf(""); private set
    private var playing by mutableStateOf(false)
    var fault by mutableStateOf("")

    fun state(v: String) = if (id != v) "" else if (playing) "Playing" else "Getting the sound"
    fun stop() { job?.cancel(); speaker.stop(); id = ""; playing = false }

    /** Plays [v], or stops it when it is the one that plays. [make] gets its sound, [wrong] has the words for a fault. */
    fun hear(v: String, speed: Float, make: suspend () -> PcmStream, wrong: (Exception) -> String) {
        val again = id == v
        stop(); fault = ""
        if (again) return
        id = v
        job = scope.launch {
            try { val stream = make(); speaker.play(stream, speed) { playing = true }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { fault = wrong(e) }
            if (id == v) { id = ""; playing = false }
        }
    }
}

/** Who reads aloud, in which voice, and who listens. A tap picks a voice and plays it, so it is heard before it is needed. [voices] are those of the phone. */
@Composable
fun VoiceSettings(app: AppVm, voices: StateFlow<List<LocalVoice>> = PhoneVoice.voices) {
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val phone by voices.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val trying = remember { Trying(scope) }
    // The person may come back from the settings of the phone with another voice.
    LifecycleResumeEffect(Unit) { PhoneVoice.look(); onPauseOrDispose { } }
    DisposableEffect(Unit) { onDispose { trying.stop() } }
    val can = WhoSpeaks.now(s, lists, phone.isNotEmpty(), down = false)
    val by = can.firstOrNull()

    // Where nobody can speak there is no speed and no voice to set, only who listens.
    Talks(app, s, lists)
    if (by != null) Speaking(app, s, lists, phone, can, trying)
    WhoListens(app, s)
}

/** The words of the Voice page that depend on what the servers can do. */
internal object VoiceWords {
    const val ANYTIME = "Hears you and answers by voice. What you choose below is for dictation and for reading answers aloud."
    const val CHOSE_TURNS = "You chose One at a time in Live, so it uses your chat model and what you choose below."
    const val TURNS = "Goes one at a time: it hears you, asks your chat model and reads the answer aloud, with what you choose below."
    const val NOBODY_HEARS = "Live cannot hear you yet. Choose who listens below."
    /** [hears]: somebody writes down what is said, which Live needs where no model [talks]. */
    fun live(talks: Boolean, way: LiveWay, hears: Boolean) = if (talks && way != LiveWay.Turns) ANYTIME else if (!hears) NOBODY_HEARS else if (talks) CHOSE_TURNS else TURNS

    const val READS = "Reads your answers aloud."
    /**
     * Who else could read aloud, each with its model: on the server of that job what talks in Live and has voices, or the way back from it,
     * and the other servers where that one does not do it.
     */
    fun others(s: Settings, lists: Map<String, SavedList>): List<Pair<ModelServer, String>> {
        val own = s.of(ModelJob.Tts); val used = Jobs.use(s, ModelJob.Tts, lists)?.model
        val here = lists[own.id]?.takeIf { own.ready }?.let { l ->
            val back = if (l.models.any { it.id == used && it.speaks }) Jobs.usual(ModelJob.Tts, l) else null
            (listOfNotNull(back) + l.offered(ModelJob.Tts).filter { it.speaks }.map { it.id }).filter { it != used }.map { own to it }
        }.orEmpty()
        return if (used != null) here else here + s.servers.filter { it.id != own.id && it.ready }.mapNotNull { sv -> (lists[sv.id]?.offered(ModelJob.Tts)?.firstOrNull()?.id ?: sv.typedFor(ModelJob.Tts).firstOrNull())?.let { sv to it } }
    }
    /** Said of the phone where no server that is set up can do it. */
    fun mute(s: Settings) = "$READS " + if (s.servers.size == 1) "${s.main.name.ifBlank { "Your server" }} has no voice for that." else "None of your servers has a voice for that."
    /** The same for writing down what is said. Blank where one of them can. */
    fun deaf(s: Settings, lists: Map<String, SavedList>) = when {
        s.servers.any { sv -> sv.id != s.of(ModelJob.Stt).id && lists[sv.id]?.forJob(ModelJob.Stt)?.isNotEmpty() == true } -> ""
        s.servers.size > 1 -> "None of your servers writes down speech."
        else -> "${s.main.name.ifBlank { "Your server" }} does not write down speech."
    }
}

/** What Live talks with. The choice is that of Models, and opens here too. */
@Composable
private fun Talks(app: AppVm, s: Settings, lists: Map<String, SavedList>) {
    val live = s.of(ModelJob.Live)
    val given = ServerLogic.shown(s, ModelJob.Live, lists)
    // Before its list has come nothing is said about it.
    if (!given && lists[live.id] == null) return
    var picking by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val use = Jobs.use(s, ModelJob.Live, lists)
    Section("Live", Modifier.padding(bottom = 2.dp))
    if (given) ValueRow("Talks with", ServerLogic.shows(ModelJob.Live, use, lists), under = if (use != null && s.servers.size > 1) live.name else "", note = ServerLogic.gone(s, ModelJob.Live, use, lists)) { note = ""; picking = true }
    Text(VoiceWords.live(RtRoutes.pick(s, lists) != null, LiveWays.chosen(s), hearer(s, lists) != null), style = T.small, color = C.text2)
    Spoken(note)
    if (picking) JobPicker(app, ModelJob.Live, live, say = { note = it }) { picking = false }
}

@Composable
private fun Speaking(app: AppVm, s: Settings, lists: Map<String, SavedList>, phone: List<LocalVoice>, can: List<Who>, trying: Trying) {
    val by = can.first(); val sv = s.of(ModelJob.Tts)
    val scope = rememberCoroutineScope()
    val others = remember(s, lists) { VoiceWords.others(s, lists) }
    Section("Speed", Modifier.padding(top = 12.dp, bottom = 2.dp))
    Segmented(SpeechSpeed.all.map { it.first }, SpeechSpeed.name(s.ttsSpeed)) { n -> app.prefs.update { it.copy(ttsSpeed = SpeechSpeed.of(n)) } }
    // The model of Talk anytime speaks at its own pace.
    val alone = RtRoutes.pick(s, lists) != null && LiveWays.chosen(s) == LiveWay.Anytime
    Text((if (alone) "Read aloud." else "Read aloud and Live.") + if (Who.Server in can) " Clips keep their normal speed." else "", style = T.small, color = C.text2)
    Section("Who speaks", Modifier.padding(top = 12.dp, bottom = 2.dp))
    val languages = remember(phone) { PhoneVoices.languages(phone, PhoneVoice.own()) }
    if (can.size > 1 || others.isNotEmpty()) Column(Modifier.selectableGroup()) {
        fun choose(v: Boolean) { trying.stop(); trying.fault = ""; app.prefs.update { it.copy(phoneSpeaks = v) } }
        fun title(sv: ModelServer, m: String) = lists[sv.id]?.title(m) ?: m
        if (Who.Server in can) {
            // Beside another model of the same server its own name tells them apart.
            if (others.isEmpty()) PickRow(by == Who.Server, "Your server", sv.name) { choose(false) }
            else PickRow(by == Who.Server, sv.name, title(sv, Jobs.use(s, ModelJob.Tts, lists)?.model.orEmpty())) { choose(false) }
        }
        others.forEachIndexed { i, (o, m) ->
            if (i > 0 || Who.Server in can) Rule()
            PickRow(false, o.name, title(o, m)) { trying.stop(); trying.fault = ""; app.prefs.update { it.choose(ModelJob.Tts, m, o.id).copy(phoneSpeaks = false) }; scope.launch { Voices.settle(app.prefs) } }
        }
        if (Who.Phone in can) {
            Rule()
            PickRow(by == Who.Phone, "This phone", if (Who.Server !in can) VoiceWords.READS else languages.take(FEW_LANGUAGES).joinToString(", ") { languageName(it) } + if (languages.size > FEW_LANGUAGES) " and more" else "") { choose(true) }
        }
    } else Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(if (by == Who.Phone) "This phone" else "Your server", style = T.body, color = C.text)
        Text(if (by == Who.Phone) VoiceWords.mute(s) else sv.name, style = T.small, color = C.text2)
    }
    Section("Voice", Modifier.padding(top = 12.dp, bottom = 2.dp))
    if (by == Who.Phone) PhoneVoiceList(app, s, phone, languages, Who.Server in can, trying) else ServerVoiceList(app, s, trying)
    Spoken(trying.fault)
}

private const val FEW_LANGUAGES = 4
private fun languageName(code: String) = Locale(code).getDisplayLanguage(Locale.ENGLISH)

/** A sentence to try a voice of the phone with. The name of the language and the date are words the phone has in every language. */
private fun sample(language: Locale) = if (language.language == "en") SAMPLE else
    language.getDisplayLanguage(language) + ". " + LocalDate.now().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(language)) + "."

/** One language at a time, because an answer is read in the voice of its language. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhoneVoiceList(app: AppVm, s: Settings, phone: List<LocalVoice>, languages: List<String>, clips: Boolean, trying: Trying) {
    var language by rememberSaveable { mutableStateOf("") }
    val now = language.takeIf { it in languages } ?: languages.firstOrNull() ?: return
    var whole by rememberSaveable(now) { mutableStateOf(false) }
    Text((if (languages.size > 1) "Each answer is read in its own language. Tap a voice to use it and hear it." else "Tap a voice to use it and hear it.") + (if (clips) " Clips keep the voice of your server." else ""), style = T.small, color = C.text2)
    val own = remember(phone) { PhoneVoice.own() }
    // Voices of one region are told apart by the pitch heard, asked once for a short vowel.
    LaunchedEffect(now, phone) {
        val needs = phone.filter { it.language == now }.groupBy { it.locale.country }.filter { it.value.size > 1 }.values.flatten().filter { it.pitch <= 0f }
        if (needs.isNotEmpty()) PhoneVoice.keepPitch(PhoneVoice.measure(needs))
    }
    // A phone can have voices for dozens of languages, and few people read in more than those the phone is set to.
    var every by rememberSaveable { mutableStateOf(false) }
    val few = languages.filterIndexed { i, l -> i == 0 || l == now || l in s.phoneVoices || own.any { it.language == l } }
    if (languages.size > 1) FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { (if (every) languages else few).forEach { l -> Chip(languageName(l), l == now) { language = l } } }
    if (!every && few.size < languages.size) TextAction("All ${languages.size} languages") { every = true }
    val all = remember(phone, now) { PhoneVoices.named(phone, now, own) }
    val used = remember(phone, now, s.phoneVoices) { PhoneVoices.pick(phone, Locale(now), own, s.phoneVoices)?.id }
    // The one in use is always among those on show.
    val shown = if (whole) all else all.take(FEW_OF_PHONE).let { l -> l + all.filter { it.id == used && it !in l } }
    Column(Modifier.selectableGroup()) {
        shown.forEachIndexed { i, v ->
            if (i > 0) Rule()
            PickRow(v.id == used, v.name, listOf(v.about, "On this phone").filter { it.isNotEmpty() }.joinToString(" \u00B7 "), trying.state(v.id)) {
                app.prefs.update { it.copy(phoneVoices = it.phoneVoices + (now to v.id)) }
                val voice = phone.first { it.id == v.id }
                trying.hear(v.id, s.ttsSpeed, { PhoneVoice.speech(sample(voice.locale), voice).let { PcmStream.of(it.first, it.second) } }) { ReadAloud.why(it, "") }
            }
        }
    }
    if (shown.size < all.size) TextAction("All ${all.size} ${languageName(now)} voices") { whole = true }
}

/** A choice with a line below it, and what it is doing now at the end. */
@Composable
internal fun PickRow(on: Boolean, name: String, about: String, state: String = "", pick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).selectable(on, role = Role.RadioButton, onClick = pick)
        .semantics { if (state.isNotEmpty()) stateDescription = state }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioMark(on)
        Column(Modifier.weight(1f)) {
            Text(name, style = T.body, color = C.text)
            if (about.isNotEmpty()) Text(about, style = T.small, color = C.text2)
        }
        if (state.isNotEmpty()) Text(state, style = T.small, color = C.text2)
    }

@Composable
private fun ServerVoiceList(app: AppVm, s: Settings, trying: Trying) {
    val sv = s.of(ModelJob.Tts)
    val model = Jobs.use(s, ModelJob.Tts)?.model.orEmpty()
    val links by GatewayLink.all.collectAsStateWithLifecycle()
    val away = links[sv.id]?.takeIf { it.link == Link.Down || it.link == Link.Refused }?.note.orEmpty()
    var voices by remember(sv.id, sv.url, model) { mutableStateOf(Voices.known(sv, model)) }
    var loading by remember(sv.id, sv.url, model) { mutableStateOf(voices.isEmpty()) }
    var typed by remember { mutableStateOf("") }
    var words by remember { mutableStateOf("") }
    var whole by remember(sv.id, model) { mutableStateOf(false) }

    LaunchedEffect(sv.url, sv.key, model, away.isEmpty()) {
        Voices.load(sv, model).let { if (it.isNotEmpty()) { voices = it; Voices.settle(app.prefs, it) } }
        loading = false
    }

    /** Plays [v]. A typed name is kept only once the server has spoken in it. */
    fun hear(v: String, keep: Boolean) = trying.hear(v, s.ttsSpeed, {
        val now = app.prefs.value
        Rh(now, ModelJob.Tts).speechStream(SAMPLE, Jobs.use(now, ModelJob.Tts)?.model.orEmpty(), v).also { if (keep) { app.prefs.update { it.copy(ttsVoice = v) }; typed = "" } }
    }) { e -> if (e is Unreachable) { GatewayLink.down(e); "" } else ReadAloud.why(e, v).let { if (it == ReadAloud.UNREADABLE) "The server could not speak in the voice ${Voices.name(s, v)}.${if (keep) " Check its name." else ""}" else it } }

    Text("For everything your server reads aloud. Tap a voice to use it and hear it.", style = T.small, color = C.text2)
    val language = LocalLocale.current.platformLocale.language
    // The order is made once, so that a tap does not move the rows.
    val all = remember(voices, language) { VoiceNames.order(VoiceNames.of(voices.ifEmpty { listOf(Voice(s.ttsVoice)) }), language, s.ttsVoice) }
    val long = all.size > FEW
    if (long) SearchField(words, "Find a voice", Modifier.padding(vertical = 4.dp)) { words = it }
    val found = if (long && words.isNotBlank()) VoiceNames.find(all, words) else all
    val shown = if (long && !whole && words.isBlank()) all.take(FEW) else found
    Column(Modifier.selectableGroup()) {
        shown.forEachIndexed { i, v ->
            if (i > 0) Rule()
            // The line below says what tells two of the same name apart.
            PickRow(v.id == s.ttsVoice, if (v.about.isNotEmpty() && v.name.endsWith(", ${v.about}", true)) v.name.dropLast(v.about.length + 2) else v.name, v.about, trying.state(v.id)) {
                if (trying.id != v.id) app.prefs.update { it.copy(ttsVoice = v.id) }
                hear(v.id, keep = false)
            }
        }
    }
    if (shown.isEmpty()) Text("No voice has that name.", style = T.small, color = C.text)
    if (long && !whole && words.isBlank()) TextAction("All ${all.size} voices") { whole = true }
    if (away.isNotEmpty()) Text(away, style = T.small, color = C.text2)
    else if (voices.isEmpty() && !loading) {
        Text("This server does not list its voices. Type the name of one it has.", style = T.small, color = C.text2)
        Field(typed, "Voice name", mono = true, label = "Voice name") { typed = it }
        PrimaryButton(if (trying.id.isNotEmpty() && trying.id == typed.trim()) "Stop" else "Try it and use it", Modifier.fillMaxWidth(), enabled = typed.isNotBlank()) { hear(typed.trim(), keep = true) }
    }
}

/** The player changes the speed and keeps the pitch, because speech servers differ in what they accept. */
object SpeechSpeed {
    val all = listOf("0.8x" to 0.8f, "1x" to 1f, "1.25x" to 1.25f, "1.5x" to 1.5f)
    fun name(v: Float) = all.minBy { kotlin.math.abs(it.second - v) }.first
    fun of(name: String) = all.firstOrNull { it.first == name }?.second ?: 1f
}
