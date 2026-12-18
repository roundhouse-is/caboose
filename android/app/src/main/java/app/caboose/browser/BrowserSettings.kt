package app.caboose.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.caboose.data.Prefs
import app.caboose.ui.C
import app.caboose.ui.Field
import app.caboose.ui.Lamp
import app.caboose.ui.OutlineButton
import app.caboose.ui.Rule
import app.caboose.ui.Stencil
import app.caboose.ui.SwitchRow
import app.caboose.ui.T

/** Sites the agent may browse, with sign-out per site and a way to clear the whole jar. */
@Composable
fun BrowserSettings() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    val settings by prefs.flow.collectAsState()
    val store = remember { BrowserStore.get(ctx) }
    val sites by store.sites.collectAsState()
    val trusted by store.trustedSites.collectAsState()
    var add by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Caboose opens only sites on this list, and asks before it opens another. Sign-ins stay in Caboose's own browser, not in Chrome.", style = T.small, color = C.text2)
        SwitchRow(
            "Private tasks",
            settings.privateBrowser,
            "Start every browser task with an empty jar, no saved sign-ins, and discard its cookies and storage when it ends.",
        ) { v -> prefs.update { it.copy(privateBrowser = v) } }
        Rule()
        sites.forEach { h ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(C.text3)
                Text(h, style = T.mono, color = C.text, modifier = Modifier.weight(1f))
                OutlineButton("Sign out") { store.signOut(h); note = "Signed out of $h" }
                OutlineButton("Remove") { store.remove(h) }
            }
        }
        trusted.forEach { h ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("$h: submits, buys and sends without asking", style = T.small, color = C.text, modifier = Modifier.weight(1f))
                OutlineButton("Ask again") { store.untrust(h) }
            }
        }
        Field(add, "Add a site, like example.org") { add = it }
        OutlineButton("Add site", Modifier.fillMaxWidth(), enabled = SiteList.host(add) != null) { SiteList.host(add)?.let { store.add(it); add = "" } }
        Rule()
        OutlineButton("Clear all sign-ins", Modifier.fillMaxWidth()) { store.clearAll(); note = "Cleared all sign-ins" }
        if (note.isNotBlank()) Text(note, style = T.small, color = C.text2)
    }
}
