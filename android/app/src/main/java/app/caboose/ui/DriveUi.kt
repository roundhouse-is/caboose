package app.caboose.ui

import app.caboose.net.told
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.humanSize
import app.caboose.drive.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

object DriveLogic {
    /** What the card says while a backup to Drive runs, or blank. Packing has its own percentage. */
    fun doing(s: DriveBackup.Status): String = when (s) {
        DriveBackup.Status.Checking, DriveBackup.Status.Packing -> "Backing up"
        is DriveBackup.Status.Sending -> "Uploading ${s.percent}%"
        else -> ""
    }

    fun title(f: DriveBackupFile): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(f.at))
    fun detail(f: DriveBackupFile): String = humanSize(f.size) + if (f.device.isNotBlank()) " · from ${f.device}" else ""

    fun none(email: String) = "No Caboose backup found for $email. Caboose sees only files it made itself. If you once removed Caboose from your Google account, " +
        "Google may hide the older ones from it: look in Drive for the folder ${DriveApi.FOLDER}, download the file and choose it here."
}

@Composable
private fun SignInState() {
    when (val st = DriveSignIn.status.collectAsStateWithLifecycle().value) {
        DriveSignIn.Status.Waiting -> Text("Waiting for the browser to come back.", style = T.small, color = C.text2)
        DriveSignIn.Status.Working -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(C.amber, 10.dp, pulse = true); Text("Checking the account", style = T.body, color = C.text) }
        is DriveSignIn.Status.Failed -> Text(st.line, style = T.small, color = C.accentText)
        DriveSignIn.Status.Idle -> {}
    }
}

/** The Google Drive side of "Save to" in Settings. [waiting]: backups go to the folder until the sign-in is done. */
@Composable
fun DrivePlace(view: DriveView?, waiting: Boolean) {
    val ctx = LocalContext.current
    var ask by remember { mutableStateOf(false) }
    if (view == null) Text("Caboose keeps its backups in a folder of your Drive, \"${DriveApi.FOLDER}\". It can open only files it made itself and nothing else in your Drive." + if (waiting) " Backups go to your folder until you sign in." else "", style = T.small, color = C.text3)
    else {
        ActionRow("Google account", view.email.ifBlank { "Signed in" }, "Disconnect") { ask = true }
        if (view.ended.isNotBlank()) Text(view.ended, style = T.small, color = C.accentText)
        else Text("In the folder \"${DriveApi.FOLDER}\". The newest three from this phone are kept.", style = T.small, color = C.text3)
    }
    SignInState()
    if (ask) AlertDialog(onDismissRequest = { ask = false }, containerColor = C.surface, title = { Text("Disconnect Google Drive?", style = T.bold, color = C.text) },
        text = { Text("Caboose forgets this sign-in and stops backing up to Drive. The backups already there stay, and mail is not touched.\n\nGoogle goes on listing Caboose under the apps connected to your account. If you remove it there, Google ends every Caboose sign-in of that account, mail too.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Disconnect") { ask = false; DriveSignIn.reset(); DriveBackup.disconnect(ctx) } },
        dismissButton = { TextAction("Cancel", C.text2) { ask = false } })
}

/** Sign in, see the backups in the Drive, fetch one. Shared by setup and Settings. [onFile] gets the fetched file. */
@Composable
fun DriveRestore(onFile: (File) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val view by remember { DriveStore.get(ctx) }.view.collectAsStateWithLifecycle()
    var list by remember(view) { mutableStateOf<List<DriveBackupFile>?>(null) }
    var err by remember(view) { mutableStateOf("") }
    var tries by remember { mutableIntStateOf(0) }
    var percent by remember { mutableStateOf<Int?>(null) }
    val v = view
    LaunchedEffect(v, tries) {
        if (v == null || v.ended.isNotBlank()) return@LaunchedEffect
        err = ""; list = null
        try { list = withContext(Dispatchers.IO) { DriveBackup.api(ctx).backups() } } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.told("Google Drive did not answer as expected. Try again.") }
    }
    fun fetch(f: DriveBackupFile) {
        err = ""; percent = 0
        scope.launch {
            try { onFile(withContext(Dispatchers.IO) { DriveBackup.fetch(ctx, f) { percent = it } }) } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.told("Google Drive did not answer as expected. Try again.") }
            percent = null
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (v == null || v.ended.isNotBlank()) {
            if (v != null) Text(v.ended, style = T.small, color = C.accentText)
            PrimaryButton(if (v == null) "Find it in Google Drive" else "Sign in again", Modifier.fillMaxWidth()) { DriveSignIn.begin(ctx, v?.email.orEmpty()) }
        } else {
            val l = list; val p = percent
            if (p != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(C.amber, 10.dp, pulse = true); Text("Fetching $p%", style = T.body, color = C.text) }
            else if (l == null && err.isBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(C.amber, 10.dp, pulse = true); Text("Looking in ${v.email}", style = T.body, color = C.text) }
            else if (l != null && l.isEmpty()) Text(DriveLogic.none(v.email), style = T.small, color = C.text2)
            else if (l != null) {
                Text("In the Drive of ${v.email}", style = T.small, color = C.text2)
                l.forEach { f ->
                    Panel(Modifier.clickable(role = Role.Button) { fetch(f) }) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(DriveLogic.title(f), style = T.bold, color = C.text)
                            Text(DriveLogic.detail(f), style = T.small, color = C.text2)
                        }
                    }
                }
            }
            if (err.isNotBlank()) { Text(err, style = T.small, color = C.accentText); OutlineButton("Try again", Modifier.fillMaxWidth()) { tries++ } }
            if (p == null) TextAction("Use another Google account", C.text2) { DriveSignIn.begin(ctx) }
        }
        SignInState()
    }
}
