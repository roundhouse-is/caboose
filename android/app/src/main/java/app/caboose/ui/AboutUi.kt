package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.BuildConfig
import app.caboose.agent.Telemetry
import app.caboose.agent.TurnStats

/** The last answer in figures, for someone looking into speed or cost. The only place that counts in tokens. */
internal fun diagnostics(t: TurnStats): List<Pair<String, String>> = listOf(
    "Model" to t.model,
    "Read" to "${t.prompt} tokens" + if (t.room > 0) ", ${t.prompt * 100L / t.room}% of what fits" else "",
    "Read before" to "${if (t.prompt > 0) t.cached * 100 / t.prompt else 0}%",
    "Tools offered" to "${t.tools}, ${t.tier.name.lowercase()} set, picked by ${t.plan}",
)

/** Settings, About: the version, what the server offers, and the figures of the last answer. */
@Composable
fun AboutSection(caps: CapsReport) {
    Text("Caboose ${BuildConfig.VERSION_NAME}", style = T.bold, color = C.text)
    Text("Chats, memory and files are stored on this phone only.", style = T.small, color = C.text2)
    Stencil("Your server", modifier = Modifier.padding(top = 14.dp))
    caps.lines().forEach { Text(it, style = T.small, color = C.text2) }
    val last by Telemetry.last.collectAsStateWithLifecycle()
    Stencil("The last answer, in figures", modifier = Modifier.padding(top = 14.dp))
    last?.let { t ->
        diagnostics(t).forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(k, style = T.small, color = C.text2, modifier = Modifier.weight(0.4f))
                Text(v, style = T.mono, color = C.text, modifier = Modifier.weight(0.6f))
            }
        }
    } ?: Text("Nothing sent since the app was opened.", style = T.small, color = C.text2)
}
