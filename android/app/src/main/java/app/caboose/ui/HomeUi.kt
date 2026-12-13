package app.caboose.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import app.caboose.net.HomeProgram
import app.caboose.net.HomeServer
import app.caboose.net.RhModel
import kotlinx.coroutines.launch
import java.util.Locale

/** What Caboose says about a program on one's own computer. */
object HomeWords {
    /** What was found on the typed computer, or what to do about it. */
    fun card(c: Checked, typed: String, program: HomeProgram? = null): ServerLogic.Card {
        val name = program?.label ?: "The server"
        return when {
            c is Checked.Listed && program != null && ServerLogic.options(ModelServer("", ""), c.list, ModelJob.Chat).isEmpty() ->
                ServerLogic.Card(LampTone.Amber, "Found $name, but no model to chat with", "Get a chat model in $name on the computer, then connect again.")
            c is Checked.Listed -> ServerLogic.Card(LampTone.Green, "Found ${program?.label ?: "it"} at ${typed.substringAfter("://")}", ServerLogic.card(c).body)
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

    /** A model whose window on that computer is so small that Caboose has to leave things out. */
    data class Tight(val program: HomeProgram, val model: String, val ctx: Int)

    /** Only what is loaded says which window it has, so an idle model is no reason to worry. */
    fun tight(s: Settings, lists: Map<String, SavedList>): Tight? {
        val use = Jobs.use(s, ModelJob.Chat, lists) ?: return null
        val list = lists[use.server.id] ?: return null
        val m = list.models.firstOrNull { it.id == use.model } ?: return null
        return Tight(list.program ?: return null, m.id, m.ctx).takeIf { m.loaded == true && m.ctx > 0 && Budget.forCtx(m.ctx).tier == Tier.Minimal }
    }

    /** The whole of it, for Settings. A word takes about one and a half tokens. */
    fun room(t: Tight): String = String.format(Locale.ENGLISH, "This model got room for about %,d words on your computer. Caboose sums up long chats early and offers it fewer tools. ", t.ctx * 2 / 3 / 100 * 100) + when (t.program) {
        HomeProgram.Lemonade -> "For more, run there:\nlemonade load ${t.model} --ctx-size 32768 --save-options"
        HomeProgram.Ollama -> "For more, open Settings in the Ollama app and set the context length to 32k or higher. Without the app, start it with OLLAMA_CONTEXT_LENGTH=32768."
        HomeProgram.LmStudio -> "For more, unload the model there, then load it with a context length of 32768 or higher."
    }
    const val TIGHT = "Your computer gives this model little room for long chats."
}

/** Said over the chat until it is closed, once for each model and window. Settings keeps saying it. */
@Composable
fun TightNote(s: Settings, lists: Map<String, SavedList>, onHow: () -> Unit) {
    val t = remember(s, lists) { HomeWords.tight(s, lists) } ?: return
    val ctx = LocalContext.current
    val sp = remember { ctx.getSharedPreferences("learned", Context.MODE_PRIVATE) }
    val key = "room:${s.of(ModelJob.Chat).url}:${t.model}:${t.ctx}"
    var seen by remember(key) { mutableStateOf(sp.getBoolean(key, false)) }
    if (seen) return
    fun close() { seen = true; sp.edit().putBoolean(key, true).apply() }
    val back = Modifier.fillMaxWidth().background(C.amber.copy(alpha = 0.16f)).padding(start = 16.dp, top = 2.dp, bottom = 2.dp)
    val words = @Composable { m: Modifier -> Row(m, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(C.amber); Text(HomeWords.TIGHT, style = T.small, color = C.text) } }
    val doing = @Composable { Row(verticalAlignment = Alignment.CenterVertically) { TextAction("Change") { close(); onHow() }; IconBtn(Ic.Close, "Dismiss", C.text2) { close() } } }
    if (rememberWin().bigFont) Column(back, horizontalAlignment = Alignment.End) { words(Modifier.fillMaxWidth().padding(end = 16.dp, top = 6.dp)); doing() }
    else Row(back, verticalAlignment = Alignment.CenterVertically) { words(Modifier.weight(1f)); doing() }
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
        app.forms.of(ADD_SERVER, null).also { it.url = f.at; it.key = f.key.trim(); it.at = f.at
            val twin = s.servers.firstOrNull { o -> Address.same(o.url, f.at) }
            if (twin != null) it.twin = twin.id else { it.found = f.found; it.offer(s, Catalog.lists.value) } }
        app.forms.close(SERVICE_PAGE + HOME); onFound()
    }
}
