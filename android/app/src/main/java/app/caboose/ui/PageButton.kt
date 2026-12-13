package app.caboose.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.agent.ToolStep
import app.caboose.browser.QuietRead
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Whether the line under the button says all there is to know about [url]. If not, a tap shows the whole address first, as for any link. */
internal fun plainAddress(url: String): Boolean = url.toHttpUrlOrNull()?.let { u -> u.isHttps && u.username.isEmpty() && u.password.isEmpty() && u.host.split('.').none { it.startsWith("xn--") } && !shownUrl(url).endsWith("…") } == true

/** The pages an answer was asked to open. The app opens none by itself, so the tap is the person's. */
@Composable
internal fun PageButtons(steps: List<ToolStep>, answer: String, modifier: Modifier = Modifier) {
    val urls = remember(steps, answer) { QuietRead.links(steps, answer) }
    if (urls.isEmpty()) return
    val ctx = LocalContext.current
    var ask by remember { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        urls.forEach { url ->
            val host = shownUrl(url).substringBefore('/')
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Two pages of one site have the same word on the button, so a screen reader says the address under it too.
                OutlineButton("Open $host", Modifier.semantics { contentDescription = "Open ${shownUrl(url)}" }) {
                    if (!plainAddress(url) || runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) ask = url
                }
                if (shownUrl(url) != host) Text(shownUrl(url), Modifier.clearAndSetSemantics {}, style = T.small, color = C.text3)
            }
        }
    }
    ask?.let { OpenLink(it) { ask = null } }
}
