package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.caboose.net.ServerKey
import app.caboose.agent.Budget
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.SavedList
import app.caboose.agent.Tier
import app.caboose.data.Address
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.Checked
import app.caboose.net.HomeBeacon
import app.caboose.net.HomeProgram
import app.caboose.net.HomeServer
import app.caboose.net.RhModel
import app.caboose.speech.EarCan
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import app.caboose.speech.SystemEar
import kotlinx.coroutines.launch
import java.util.Locale

/** What Caboose says about a program on one's own computer. */
object HomeWords {
    /** What was found on the typed computer, or what to do about it. */
    fun card(c: Checked, typed: String, program: HomeProgram? = null, phoneSpeaks: Boolean = PhoneVoice.ready, ear: EarCan = PhoneEar.can, system: Boolean = SystemEar.available): ServerLogic.Card {
        val name = program?.label ?: "The server"
        return when {
            c is Checked.Listed && program != null && ServerLogic.options(ModelServer("", ""), c.list, ModelJob.Chat).isEmpty() ->
                ServerLogic.Card(LampTone.Amber, "Found $name, but no model to chat with", "Get a chat model in $name on the computer, then connect again.")
            c is Checked.Listed -> ServerLogic.Card(LampTone.Green, "Found ${program?.label ?: "it"} at ${typed.substringAfter("://")}", ServerLogic.card(c, phoneSpeaks = phoneSpeaks, ear = ear, system = system).body)
            c == Checked.Empty -> ServerLogic.Card(LampTone.Amber, "$name has no models yet", if (program == HomeProgram.LmStudio) "Load a chat model in LM Studio on the computer, then connect again." else "Get a chat model on the computer, then connect again.")
            c in nobody && HomeServer.isPhone(typed) -> ServerLogic.Card(LampTone.Red, "That address means this phone", "localhost and 127.0.0.1 only work on the computer itself. Use its address on your Wi-Fi.")
            c == Checked.Shut -> ServerLogic.Card(LampTone.Red, "The computer is there, but keeps the phone out", "The program is not running, or it only answers its own computer. Do step 1 there, then connect again.")
            c == Checked.NoAnswer -> ServerLogic.Card(LampTone.Red, "The computer does not answer", "Is it switched on, and is the phone on the same Wi-Fi? Is the address right? The computer's firewall can also block the phone.")
            c == Checked.NotAServer -> ServerLogic.Card(LampTone.Red, "Another program answered", if (HomeServer.hasPort(typed)) "It does not run models. Check the port in the program you want to use." else "It does not run models. Check the address, and that step 1 is done.")
            c == Checked.NeedsKey -> ServerLogic.Card(LampTone.Amber, "Found it, and it needs a key", "Type the key that was set on the computer, then connect again.")
            else -> ServerLogic.card(c)
        }
    }
    private val nobody = setOf(Checked.NoAnswer, Checked.NotAServer, Checked.Shut)

    /** What [m] can do, for the list of chat models. Blank for a server that is not one of these programs. */
    fun about(list: SavedList?, m: RhModel): String = listOfNotNull(
        when { list?.program == null || m.modality != ModelJob.Chat.kind -> null
            m.vision == true && m.tools == true -> "Sees photos and uses tools"; m.vision == true -> "Sees photos"; m.tools == true -> "Uses tools"; else -> null },
        "Not loaded yet".takeIf { m.loaded == false }).joinToString(". ")

    /** Stated facts for the Research model list: tools, window, price, and self-searching. Never inferred from name or size. */
    fun aboutResearch(m: RhModel): String {
        val ctx = when {
            m.ctx >= 1_000_000 -> "${m.ctx / 1_000_000}M window"
            m.ctx >= 1_000 -> "${m.ctx / 1_000}k window"
            m.ctx > 0 -> "${m.ctx} window"
            else -> null
        }
        val price = m.price?.let { p ->
            if (p.input == 0.0 && (p.output ?: 0.0) == 0.0) "Free"
            else {
                fun fmt(v: Double) = if (v == v.toLong().toDouble()) "$${v.toLong()}" else String.format(Locale.ENGLISH, "$%.2f", v)
                if (p.output != null) "${fmt(p.input)} / ${fmt(p.output)} per 1M" else "${fmt(p.input)} per 1M"
            }
        }
        return listOfNotNull(
            "Searches by itself".takeIf { m.searches },
            when (m.tools) { true -> "Uses tools"; false -> "No tools"; null -> null },
            ctx,
            price,
        ).joinToString(" · ")
    }

    /** A model whose window on that computer is so small that Caboose has to leave things out. */
    data class Tight(val program: HomeProgram, val model: String, val ctx: Int)

    /** Only what is loaded says which window it has, so an idle model is no reason to worry. */
    fun tight(s: Settings, lists: Map<String, SavedList>): Tight? {
        val use = Jobs.use(s, ModelJob.Chat, lists) ?: return null
        val list = lists[use.server.id] ?: return null
        val m = list.models.firstOrNull { it.id == use.model } ?: return null
        // In Ollama the next warm-up may still find more.
        if (list.program == HomeProgram.Ollama && m.id !in list.room) return null
        return Tight(list.program ?: return null, m.id, m.ctx).takeIf { m.loaded == true && m.ctx > 0 && Budget.forCtx(m.ctx).tier == Tier.Minimal }
    }

    /** The whole of it, for Settings. A word takes about one and a half tokens. */
    fun room(t: Tight): String = String.format(Locale.ENGLISH, "This model has room for about %,d words, so long chats are summed up early. ", t.ctx * 2 / 3 / 100 * 100) + when (t.program) {
        HomeProgram.Lemonade -> "For more, run there:\nlemonade load ${t.model} --ctx-size 32768 --save-options"
        HomeProgram.Ollama -> "For more, open Settings in the Ollama app and set the context length to 32k or higher. Without the app, start it with OLLAMA_CONTEXT_LENGTH=32768."
        HomeProgram.LmStudio -> "For more, unload the model there, then load it with a context length of 32768 or higher."
    }
}

/** The computer at home, from Settings. What it finds is handed to the form for a new server, which asks what it is for. */
@Composable
fun ColumnScope.AddHome(app: AppVm, onFound: () -> Unit) {
    val f = app.forms.of(SERVICE_PAGE + HOME, null)
    val s by app.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var others by remember { mutableStateOf(emptyList<String>()) }
    fun find() { focus.clearFocus(); scope.launch { others = f.findHome() } }
    HomeComputer(f, others) { f.url = it; find() }
    if (f.list == null || f.found == Checked.Empty) PrimaryButton(if (f.busy) "Looking" else "Connect", Modifier.fillMaxWidth(), enabled = f.url.isNotBlank() && !f.busy) { find() }
    else PrimaryButton("Continue", Modifier.fillMaxWidth(), enabled = !f.busy) {
        app.forms.close(ADD_SERVER)
        app.forms.of(ADD_SERVER, null).also { it.url = f.at; it.key = ServerKey.clean(f.key); it.at = f.at
            val twin = s.servers.firstOrNull { o -> Address.same(o.url, f.at) }
            if (twin != null) it.twin = twin.id else { it.found = f.found; it.offer(s, Catalog.lists.value) } }
        app.forms.close(SERVICE_PAGE + HOME); onFound()
    }
}

/** The computers that say where they are, while this is on screen. Nothing is shown before there is one. */
@Composable
fun OnWifi(enabled: Boolean, onPick: (String) -> Unit) {
    val ctx = LocalContext.current; val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var there by remember { mutableStateOf(emptyList<HomeBeacon.Heard>()) }
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { HomeBeacon.listen(ctx).collect { there = it } } }
    if (there.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Found on your Wi-Fi", style = T.bold, color = C.text)
        Panel { there.forEachIndexed { i, h ->
            if (i > 0) Rule()
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).focusRing(CardShape).clickable(enabled, onClickLabel = "Connect", role = Role.Button) { onPick(h.url) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) { Text(h.name, style = T.bold, color = C.text); Text(h.at, style = T.mono, color = C.text2) }
                Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
            }
        } }
    }
}
