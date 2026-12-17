package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.caboose.agent.SearchFault
import app.caboose.agent.SearchHub
import app.caboose.agent.SearchKind
import app.caboose.agent.SearchProvider
import app.caboose.connections.SearchStatusKind
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun searchState(s: Settings): String = s.searchKind.let { if (it.needsKey && s.searchLogin(it).key.isEmpty()) "${it.label}, no key" else it.label }

/** What is said under the choice, before anything is typed. */
internal fun searchAbout(k: SearchKind): String = when (k) {
    SearchKind.BuiltIn -> "Needs no account. It is sometimes turned away, and then only Wikipedia is searched."
    SearchKind.Searxng -> "A SearXNG you run or may use. Its settings must allow the json format."
    else -> "Caboose uses ${k.label} for every web search, in chats, runs and research. ${k.label} bills each one to your account."
}

/** Only a whole address is taken. Blank means the usual one, for a service that has one. */
internal fun searchReady(k: SearchKind, url: String, hasKey: Boolean): Boolean =
    (if (url.isBlank()) k.base.isNotEmpty() else ConnectionsLogic.validUrl(url)) && (hasKey || !k.needsKey)

/** Picking the built-in search takes effect at once. A service does so once its login is saved. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchSettings(prefs: Prefs, s: Settings) {
    val scope = rememberCoroutineScope()
    var kind by remember(s.searchBy) { mutableStateOf(s.searchKind) }
    val saved = s.searchLogin(kind)
    Text("Who answers when Caboose searches the web.", style = T.small, color = C.text2)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SearchKind.entries.forEach { k -> Chip(k.label, k == kind) { kind = k; if (k == SearchKind.BuiltIn) { prefs.update { it.copy(searchBy = "") }; SearchHub.reset() } } }
    }
    Text(searchAbout(kind), style = T.small, color = C.text2)
    if (kind != SearchKind.BuiltIn) key(kind) {
        var url by remember { mutableStateOf(saved.url) }
        var typed by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var said by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
        Stencil(if (kind.needsKey) "Key" else "Key, if it needs one")
        Field(typed, if (saved.key.isNotEmpty()) "Key saved. Paste a new one to replace." else "Key", secret = true, mono = true, label = "Key") { typed = it; said = null }
        Stencil(if (kind.base.isEmpty()) "Address" else "Address (optional)")
        Field(url, kind.base.ifEmpty { "https://search.example.org" }, mono = true, label = "Address") { url = it; said = null }
        val inUse = s.searchKind == kind
        val (lamp, line) = when {
            busy -> C.amber to "Checking"
            said != null -> (if (said!!.first) C.green else C.accent) to said!!.second
            inUse -> C.green to "In use"
            else -> C.text3 to "Not in use"
        }
        ButtonWithStatus("Save and check", line, lamp, enabled = !busy && searchReady(kind, url, typed.isNotBlank() || saved.key.isNotEmpty()), pulse = busy) {
            val login = SearchLogin(url.trim().trimEnd('/'), typed.trim().ifEmpty { saved.key }); val k = kind
            busy = true
            SearchHub.checking()
            scope.launch {
                said = try {
                    val n = SearchProvider(k, login).hits("railway turntable").size
                    SearchHub.record(SearchStatusKind.Ok)
                    true to if (n == 0) "It answers, with no results for the test" else "In use, it answers"
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    val sf = e as? SearchFault
                    SearchHub.record(if (sf?.refused == true) SearchStatusKind.KeyRefused else SearchStatusKind.Failed)
                    false to (sf?.why ?: "it gave an error").replaceFirstChar { it.uppercase() } + ". Not in use."
                }
                // Saved only when it works, so a typing mistake never replaces a search that does.
                if (said!!.first) { prefs.update { it.copy(searchBy = k.id, searchLogins = it.searchLogins + (k.id to login)) }; typed = "" }
                busy = false
            }
        }
        Text("The check is one search." + (if (kind.billed) " ${kind.label} bills it." else "") + " If ${kind.label} fails later, the built-in search answers and says so. The key stays locked on this phone and never in a backup.", style = T.small, color = C.text3)
        if (saved.key.isNotEmpty() || saved.url.isNotEmpty()) TextAction("Remove ${kind.label}", C.accentText) {
            val k = kind; prefs.update { it.copy(searchBy = if (it.searchBy == k.id) "" else it.searchBy, searchLogins = it.searchLogins - k.id) }; kind = SearchKind.BuiltIn; SearchHub.reset()
        }
    }
}
