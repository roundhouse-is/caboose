package app.caboose.ui

import app.caboose.net.told
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.caboose.agent.PyRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Python is opt in: it is downloaded from here and nowhere else. */
@Composable
fun PythonSettings() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val py = remember { PyRuntime(ctx.applicationContext) }
    var installed by remember { mutableStateOf(py.installed()) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    Text(
        if (installed) "Installed. Scripts run on this phone, with no network and no access to your files."
        else "Lets Caboose run Python on this phone, for sums and data. A one-time download of 6.4 MB that takes 13.5 MB of space. Without it Caboose uses JavaScript, which can do less.",
        style = T.small, color = C.text3)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (installed) OutlineButton("Remove Python") { scope.launch { py.remove(); installed = py.installed(); msg = "" } }
        else OutlineButton(if (busy) "Downloading" else "Download Python", enabled = !busy) {
            busy = true; msg = ""
            scope.launch {
                try { py.install() } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.told("The download failed. Try again.") }
                installed = py.installed(); busy = false
            }
        }
        if (busy) Lamp(C.amber, 10.dp, pulse = true)
    }
    if (msg.isNotBlank()) Text(msg, style = T.small, color = C.accentText)
}
