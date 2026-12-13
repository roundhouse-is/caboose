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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.agent.Caps
import app.caboose.data.*
import app.caboose.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

/**
 * The restore step, shared by setup and Settings: a "Backup found" card read from the file header (no passphrase needed),
 * the passphrase, a progress track, and the "Welcome back" summary. [onFinish] runs from the summary or from "Start fresh".
 */
@Composable
fun RestorePanel(bytes: ByteArray, finishLabel: String, cancelLabel: String, onCancel: () -> Unit, onFinish: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val parsed = remember(bytes) { runCatching { Backup.header(bytes) } }
    val header = parsed.getOrNull()
    val sealed = remember(bytes) { Backup.isSealed(bytes) }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf(parsed.exceptionOrNull()?.message.orEmpty()) }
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
                        Text("Saved " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(header.createdAt)) + " · " + humanSize(bytes.size.toLong()), style = T.mono.copy(fontSize = 12.5.sp), color = C.text2)
                        Text("Holds " + header.counts(), style = T.bold, color = C.text)
                        Text(if (header.mediaIncluded && header.mediaFiles > 0) "With ${header.mediaFiles} generated files · ${humanSize(header.mediaBytes)}" else if (header.mediaIncluded) "No generated files to include" else "Without generated files", style = T.small, color = C.text2)
                        if (header.device.isNotBlank()) Text("From ${header.device}", style = T.small, color = C.text3)
                    } else if (parsed.isSuccess) {
                        Text("Saved " + humanSize(bytes.size.toLong()) + ". An older backup: what it holds shows after you unlock it.", style = T.small, color = C.text2)
                    }
                    if (sealed) Text("Locked with a passphrase or a 64-character key. Neither Roundhouse nor Caboose can recover it for you.", style = T.small, color = C.text3)
                }
            }
            Text("This replaces the chats, memory and automations on this phone. Your Roundhouse key stays as it is.", style = T.small, color = C.text2)
            if (sealed) Field(pass, "Passphrase or 64-character key", secret = true, mono = true) { pass = it; err = "" }
            if (err.isNotBlank()) Text(err, style = T.small, color = C.accentText)
            PrimaryButton("Restore", Modifier.fillMaxWidth(), enabled = parsed.isSuccess && (!sealed || pass.isNotBlank())) {
                err = ""; stage = RestoreStage.Unlock
                scope.launch {
                    try {
                        val rep = withContext(Dispatchers.IO) { Backup.restore(ctx, bytes, pass.ifBlank { null }) { stage = it } }
                        Scheduler.rescheduleAll(ctx); report = rep
                    } catch (e: Exception) { err = e.message ?: "Could not restore."; stage = null }
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction(cancelLabel, C.text2, onCancel) }
        }
    }
}

@Composable
fun SetupScreen(app: AppVm, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableStateOf("welcome") }
    var url by rememberSaveable { mutableStateOf(app.prefs.value.url) }
    var key by rememberSaveable { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var ok by remember { mutableStateOf("") }
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var pickErr by remember { mutableStateOf("") }

    fun finish() { app.prefs.update { it.copy(onboarded = true) }; app.refresh(); onDone() }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { runCatching { withContext(Dispatchers.IO) { Backup.readFile(ctx, uri) } }.onSuccess { bytes = it; pickErr = "" }.onFailure { pickErr = "Could not read that file." } }
    }

    Column(Modifier.fillMaxSize().background(C.bg).systemBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
        when (step) {
            "welcome" -> {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    ArchMark(110.dp)
                    Spacer(Modifier.height(24.dp))
                    Display("Caboose", 104)
                    Spacer(Modifier.height(16.dp))
                    Text("Your assistant, on your phone. Chats and memory stay here. Roundhouse does the thinking.", style = T.body.copy(fontSize = 19.sp, lineHeight = 26.sp), color = C.text2)
                }
                PrimaryButton("Get started", Modifier.fillMaxWidth()) { step = "connect" }
            }
            "connect" -> {
                Stencil("Step 1 of 2 · Connect")
                Spacer(Modifier.height(10.dp))
                Display("Connect Roundhouse", 52)
                Text("Caboose sends each turn to your Roundhouse for models, images, speech and Live voice.", style = T.body, color = C.text2, modifier = Modifier.padding(top = 12.dp))
                Spacer(Modifier.height(24.dp))
                Stencil("Server"); Spacer(Modifier.height(6.dp))
                Field(url, "https://roundhouse.example.net", mono = true) { url = it; err = ""; ok = "" }
                Spacer(Modifier.height(16.dp))
                Stencil("Key"); Spacer(Modifier.height(6.dp))
                Field(key, "rh_…", secret = true, mono = true) { key = it; err = ""; ok = "" }
                Spacer(Modifier.height(16.dp))
                if (err.isNotBlank()) Row(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.accent, CardShape).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) { Lamp(C.accent); Text(err, style = T.small, color = C.text) }
                if (ok.isNotBlank()) Row(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.green, CardShape).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.green); Text(ok, style = T.monoB, color = C.text) }
                Text("Make a key with `rh keys mint` on your gateway. It stays on this phone, sealed by Android's keystore.", style = T.small.copy(fontSize = 13.sp), color = C.text3, modifier = Modifier.padding(top = 12.dp))
                Spacer(Modifier.weight(1f))
                if (ok.isBlank()) PrimaryButton(if (checking) "Checking" else "Connect", Modifier.fillMaxWidth(), enabled = url.isNotBlank() && key.isNotBlank() && !checking) {
                    checking = true; err = ""
                    scope.launch {
                        var u = url.trim(); if (!u.startsWith("http")) u = "https://$u"
                        app.verify(u, key).onSuccess { m -> url = u; ok = connectedLine(m, Caps.of(m, app.prefs.value)) }.onFailure { err = it.message ?: "Could not connect." }
                        checking = false
                    }
                } else PrimaryButton("Continue", Modifier.fillMaxWidth()) {
                    app.prefs.update { it.copy(url = url, key = key) }; app.refresh(); step = "restore"
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction("Back", C.text2) { step = "welcome" } }
            }
            else -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Stencil("Step 2 of 2 · Restore")
                Spacer(Modifier.height(10.dp))
                val b = bytes
                if (b == null) {
                    Display("Restore a backup?", 52)
                    Text("If you saved a backup to a folder, pick the file and your chats, memory and automations come back. Otherwise start fresh.", style = T.body, color = C.text2, modifier = Modifier.padding(top = 12.dp, bottom = 24.dp))
                    PrimaryButton("Choose backup file", Modifier.fillMaxWidth()) { pick.launch(arrayOf("*/*")) }
                    if (pickErr.isNotBlank()) Text(pickErr, style = T.small, color = C.accentText, modifier = Modifier.padding(top = 8.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction("Start fresh instead", C.text) { finish() } }
                } else {
                    Display("Restore a backup?", 40)
                    Spacer(Modifier.height(16.dp))
                    RestorePanel(b, finishLabel = "Open Caboose", cancelLabel = "Start fresh instead", onCancel = { bytes = null; finish() }, onFinish = { finish() })
                }
            }
        }
    }
}
