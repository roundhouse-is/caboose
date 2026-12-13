package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppDb
import app.caboose.data.McpServer
import app.caboose.net.BeginResult
import app.caboose.net.McpAuth
import kotlinx.coroutines.launch

/** The servers to say something about: in use, and signed out without the user asking for it. */
internal fun signedOut(servers: List<McpServer>, lost: Set<String>, key: (String) -> String) =
    servers.filter { it.enabled && it.permission != "off" && key(it.url) in lost }

/** A server's sign-in ended, so the chat is without its tools. Says so where it is felt, with the way back. */
@Composable
fun SignInAgain(say: (String) -> Unit) {
    val ctx = LocalContext.current
    val auth = remember { McpAuth.get(ctx) }
    val servers by remember { AppDb.get(ctx).dao().servers() }.collectAsStateWithLifecycle(emptyList())
    val lost by auth.lost.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    signedOut(servers, lost, auth::key).forEach { s ->
        key(s.id) {
            var busy by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().background(C.amber.copy(alpha = 0.16f)).padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(C.amber, pulse = busy)
                Text("Sign-in expired for ${s.name}.", style = T.small, color = C.text, modifier = Modifier.weight(1f))
                TextAction("Sign in again") {
                    if (!busy) scope.launch {
                        busy = true
                        try {
                            when (val r = auth.begin(s.url)) {
                                BeginResult.Launched -> {}
                                BeginResult.NoAuthRequired -> auth.dismiss(s.url)
                                is BeginResult.NeedsClientId -> say("${s.name} needs one more thing from you. Open it in Tools to sign in.")
                                is BeginResult.Failed -> say("Could not start the sign-in. " + r.reason)
                            }
                        } finally { busy = false }
                    }
                }
                IconBtn(Ic.Close, "Dismiss", C.text2) { auth.dismiss(s.url) }
            }
        }
    }
}
