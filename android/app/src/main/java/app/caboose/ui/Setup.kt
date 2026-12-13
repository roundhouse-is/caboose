package app.caboose.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.*
import app.caboose.net.Checked
import app.caboose.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/**
 * The restore step, shared by setup and Settings: a "Backup found" card read from the file header (no passphrase needed),
 * the passphrase, a progress track, and the "Welcome back" summary. [onFinish] runs from the summary or from "Start fresh".
 */
@Composable
fun RestorePanel(file: File, finishLabel: String, cancelLabel: String, onCancel: () -> Unit, onFinish: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val parsed = remember(file) { runCatching { BackupCodec.parseHeader(file) } }
    val header = parsed.getOrNull()
    val sealed = remember(file) { BackupCodec.isSealed(file) }
    val size = remember(file) { file.length() }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf(parsed.exceptionOrNull()?.message.orEmpty()) }
    var refused by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf<RestoreStage?>(null) }
    var report by remember { mutableStateOf<RestoreReport?>(null) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val r = report
        if (r != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.green); Stencil("Restored from backup") }
            Display("Welcome back", 44)
            Text("${r.counts()} are on this phone. Tools reconnect on first use.", style = T.body, color = C.text2)
            Panel(border = C.amber) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Stencil("What did not come back")
                    r.notRestored.forEach { Text(it, style = T.small, color = C.text) }
                }
            }
            PrimaryButton(finishLabel, Modifier.fillMaxWidth(), onClick = onFinish)
        } else if (stage != null) {
            Stencil("Restoring"); Spacer(Modifier.height(2.dp))
            val all = RestoreStage.values()
            Track {
                all.forEach { st ->
                    val c = when { st.ordinal < stage!!.ordinal -> C.green; st == stage -> C.amber; else -> C.line }
                    TrackStop(c) { Text(st.label, style = T.bold, color = if (st.ordinal <= stage!!.ordinal) C.text else C.text3) }
                }
            }
            Text("${stage!!.ordinal * 100 / all.size}%", style = T.monoB, color = C.text2)
            if (err.isNotBlank()) Text(err, style = T.small, color = C.accentText)
        } else {
            Panel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(if (header != null || sealed) C.green else C.accent); Stencil("Backup found") }
                    if (header != null) {
                        Text("Saved " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(header.createdAt)) + " · " + humanSize(size), style = T.mono.copy(fontSize = 12.5.sp), color = C.text2)
                        Text("Holds " + header.counts(), style = T.bold, color = C.text)
                        Text(if (header.mediaIncluded && header.mediaFiles > 0) "With ${header.mediaFiles} generated files · ${humanSize(header.mediaBytes)}" else if (header.mediaIncluded) "No generated files to include" else "Without generated files", style = T.small, color = C.text2)
                        if (header.device.isNotBlank()) Text("From ${header.device}", style = T.small, color = C.text3)
                    } else if (parsed.isSuccess) {
                        Text("Saved " + humanSize(size) + ". An older backup: what it holds shows after you unlock it.", style = T.small, color = C.text2)
                    }
                    if (sealed) Text("Locked with a passphrase or a 64-character key. Neither Roundhouse, Caboose nor the place it was kept in can recover it for you.", style = T.small, color = C.text3)
                }
            }
            Text("This replaces the chats, memory and automations on this phone. The keys of your model servers stay as they are.", style = T.small, color = C.text2)
            if (sealed) Field(pass, "Passphrase or 64-character key", secret = true, mono = true) { pass = it; err = "" }
            if (err.isNotBlank()) Text(err, style = T.small, color = C.accentText)
            if (sealed && refused) Text("Forgotten it? Then this file stays shut for good: there is no reset and no copy of the passphrase. If the phone it came from still works, set a new passphrase there and back up again. Otherwise start fresh.", style = T.small, color = C.text2)
            PrimaryButton("Restore", Modifier.fillMaxWidth(), enabled = parsed.isSuccess && (!sealed || pass.isNotBlank())) {
                err = ""; stage = RestoreStage.Unlock
                scope.launch {
                    try {
                        val rep = withContext(Dispatchers.IO) { Backup.restore(ctx, file, pass.ifBlank { null }) { stage = it } }
                        Scheduler.rescheduleAll(ctx); report = rep; file.delete()
                    } catch (e: Exception) { err = e.message ?: "Could not restore."; refused = err == BackupCodec.WRONG_PASS; stage = null }
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction(cancelLabel, C.text2, onCancel) }
        }
    }
}

private const val SETUP = "setup"

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SetupScreen(app: AppVm, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableStateOf("welcome") }
    val f = app.forms.of(SETUP, app.prefs.value.main)
    val s by app.settings.collectAsStateWithLifecycle()
    var found by remember { mutableStateOf<File?>(null) }
    var pickErr by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current

    fun connect() { focus.clearFocus(); scope.launch { f.check(s, s.main.id) } }
    fun finish() { app.prefs.update { it.copy(onboarded = true) }; app.refresh(); onDone() }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { runCatching { withContext(Dispatchers.IO) { Backup.readFile(ctx, uri) } }.onSuccess { found = it; pickErr = "" }.onFailure { pickErr = "Could not read that file." } }
    }

    Column(Modifier.fillMaxSize().background(C.bg).systemBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
        when (step) {
            "welcome" -> {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    ArchMark(110.dp)
                    Spacer(Modifier.height(24.dp))
                    // As large as the width allows, on one line.
                    BoxWithConstraints {
                        val at100 = rememberTextMeasurer().measure("CABOOSE", T.display(100), maxLines = 1, softWrap = false).size.width
                        Display("Caboose", (99 * constraints.maxWidth / at100).coerceAtMost(104), maxLines = 1)
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("Your assistant, on your phone. Chats and memory stay here. Roundhouse does the thinking.", style = T.body.copy(fontSize = 19.sp, lineHeight = 26.sp), color = C.text2)
                }
                PrimaryButton("Get started", Modifier.fillMaxWidth()) { step = "connect" }
            }
            "connect" -> {
                // Scrolls by itself, so the button stays above the keyboard.
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Stencil("Step 1 of 2 · Connect")
                Spacer(Modifier.height(10.dp))
                Display("Connect Roundhouse", 52)
                Text("Caboose sends each turn to your Roundhouse for models, images, speech and Live voice.", style = T.body, color = C.text2, modifier = Modifier.padding(top = 12.dp))
                Spacer(Modifier.height(24.dp))
                Stencil("Server"); Spacer(Modifier.height(6.dp))
                Field(f.url, "https://roundhouse.example.net", mono = true, label = "Server address") { f.url = it; f.edited() }
                Spacer(Modifier.height(16.dp))
                Stencil("Key, if it needs one"); Spacer(Modifier.height(6.dp))
                Field(f.key, "rh_…", secret = true, mono = true, label = "Key") { f.key = it; f.edited() }
                Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    f.found?.let { CheckCard(ServerLogic.card(it, f.guessed)) }
                    if (f.found == Checked.NoAnswer && f.guessed) OutlineButton("Use http instead", Modifier.fillMaxWidth()) { f.url = Address.http(f.at); connect() }
                    if (f.list?.let { ServerLogic.asksChat(s.chatModel, s.main.takeIf { sv -> sv.url == f.at }, it) } == true) AskChatModel(f, f.key.trim())
                    if (f.list == null) Text(buildAnnotatedString { append("Make a key on your server with "); withStyle(SpanStyle(fontFamily = Mono)) { append("rh keys mint") }; append(". It stays on this phone, sealed by Android's keystore.") }, style = T.small.copy(fontSize = 13.sp), color = C.text2)
                }
                }
                Spacer(Modifier.height(12.dp))
                if (f.list == null || f.found == Checked.Empty) PrimaryButton(if (f.busy) "Checking" else "Connect", Modifier.fillMaxWidth(), enabled = f.url.isNotBlank() && !f.busy) { connect() }
                else PrimaryButton("Continue", Modifier.fillMaxWidth(), enabled = !f.busy && chatReady(f, s)) { app.saveServer(f, f.key.trim()); app.forms.close(SETUP); step = "restore" }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction("Back", C.text2) { step = "welcome" } }
            }
            else -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Stencil("Step 2 of 2 · Restore")
                Spacer(Modifier.height(10.dp))
                val b = found
                if (b == null) {
                    Display("Restore a backup?", 52)
                    Text("Sign in to Google if your backup is in Google Drive, or pick the file if you saved it to a folder. Your chats, memory and automations come back. Otherwise start fresh.", style = T.body, color = C.text2, modifier = Modifier.padding(top = 12.dp, bottom = 24.dp))
                    DriveRestore { found = it; pickErr = "" }
                    Spacer(Modifier.height(12.dp))
                    OutlineButton("Choose backup file", Modifier.fillMaxWidth()) { pick.launch(arrayOf("*/*")) }
                    if (pickErr.isNotBlank()) Text(pickErr, style = T.small, color = C.accentText, modifier = Modifier.padding(top = 8.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction("Start fresh instead", C.text) { finish() } }
                } else {
                    Display("Restore a backup?", 40)
                    Spacer(Modifier.height(16.dp))
                    RestorePanel(b, finishLabel = "Open Caboose", cancelLabel = "Start fresh instead", onCancel = { b.delete(); found = null; finish() }, onFinish = { finish() })
                }
            }
        }
    }
}
