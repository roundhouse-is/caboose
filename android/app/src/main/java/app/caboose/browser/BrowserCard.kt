package app.caboose.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.caboose.ui.C
import app.caboose.ui.Lamp
import app.caboose.ui.OutlineButton
import app.caboose.ui.Panel
import app.caboose.ui.PrimaryButton
import app.caboose.ui.Stencil
import app.caboose.ui.T

/** The browser as the chat shows it while a reply uses it. The steps also stay in the thread as tool steps. */
@Composable
fun BrowserCard() {
    val ui by Browser.ui.collectAsState()
    if (!ui.mode.active) return
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), border = C.amber) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; contentDescription = "Browser. ${ui.mode.tag}" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(C.amber, pulse = ui.mode == Mode.Running)
                Stencil("Browser", color = C.text, modifier = Modifier.weight(1f))
                Stencil(ui.mode.tag)
            }
            if (ui.host.isNotBlank()) Text(ui.host, style = T.mono, color = C.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ui.doing(), style = T.small, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("Open", Modifier.weight(1f)) { Browser.show() }
                PrimaryButton("Stop", Modifier.weight(1f).semantics { contentDescription = "Stop Caboose" }) { Browser.stop() }
            }
        }
    }
}
