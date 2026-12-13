package app.caboose.ui

import app.caboose.agent.Router
import app.caboose.automation.ScreenLane
import app.caboose.calls.CallLane
import app.caboose.browser.BrowserSettings
import app.caboose.agent.Tri
import app.caboose.agent.Telemetry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.*
import app.caboose.messages.MessagesEntry
import app.caboose.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Stencil(title); content() }
}

@Composable
private fun ModelPick(label: String, current: String, options: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { open = true }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = T.body, color = C.text, modifier = Modifier.weight(1f))
        Text(current, style = T.monoB, color = C.text2)
        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Chevron), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text3), modifier = Modifier.padding(start = 6.dp).size(18.dp))
    }
    if (open) AlertDialog(onDismissRequest = { open = false }, containerColor = C.surface, title = { Text(label, style = T.bold, color = C.text) },
        text = { Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
            (if (options.isEmpty()) listOf(current) else options).forEach { o ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onPick(o); open = false }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Lamp(if (o == current) C.accent else C.line, 10.dp); Text(o, style = T.mono.copy(fontSize = 14.sp), color = C.text)
                }
            }
        } }, confirmButton = { TextAction("Close", C.text2) { open = false } })
}

@Composable
fun SettingsScreen(app: AppVm, onBack: () -> Unit, onSignedOut: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by app.settings.collectAsStateWithLifecycle()
    val models by app.models.collectAsStateWithLifecycle()
    val link by app.link.collectAsStateWithLifecycle()
    var url by remember(s.url) { mutableStateOf(s.url) }
    var key by remember { mutableStateOf("") }
    var verifyMsg by remember { mutableStateOf("") }
    var verifying by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var restoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var passDialog by remember { mutableStateOf(false) }
    val progress by Backup.progress.collectAsStateWithLifecycle()
    val caps by app.caps.collectAsStateWithLifecycle()
    var mediaBytes by remember { mutableStateOf(0L) }
    LaunchedEffect(s.lastBackup) { mediaBytes = withContext(Dispatchers.IO) { Backup.mediaSize(ctx) } }
    var confirmSignOut by remember { mutableStateOf(false) }
    var instr by remember(s.instructions) { mutableStateOf(s.instructions) }

    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            app.prefs.update { it.copy(backupUri = uri.toString()) }; Scheduler.scheduleBackup(ctx)
        }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { runCatching { withContext(Dispatchers.IO) { Backup.readFile(ctx, uri) } }.onSuccess { restoreBytes = it }.onFailure { msg = "Could not read that file." } }
    }
    fun backupNow() {
        busy = "Backing up"; msg = ""
        if (s.backupUri.isBlank()) { busy = ""; return }
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { Backup.build(ctx, if (s.backupEncrypt) s.backupPass else null) }
                val name = withContext(Dispatchers.IO) { Backup.writeToFolder(ctx, Uri.parse(s.backupUri), bytes) }
                app.prefs.update { it.copy(lastBackup = System.currentTimeMillis()) }
                msg = "Saved $name · ${humanSize(bytes.size.toLong())}" + (runCatching { Backup.header(bytes)?.counts() }.getOrNull()?.let { "\n$it" } ?: "")
            } catch (e: Exception) { msg = e.message ?: "Backup failed." }
            busy = ""
        }
    }
    val folderName = remember(s.backupUri) { runCatching { Uri.decode(Uri.parse(s.backupUri).lastPathSegment.orEmpty()).substringAfterLast(':').ifBlank { "Chosen folder" } }.getOrDefault("") }

    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Settings", leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).imePadding()) {
            Section("Account") {
                Text("Caboose talks to one Roundhouse gateway. There is no other account.", style = T.small, color = C.text3)
                Field(url, "https://your-gateway", mono = true) { url = it }
                Field(key, if (s.key.isNotBlank()) "Key saved. Paste a new one to replace." else "Gateway key", secret = true, mono = true) { key = it }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton(if (verifying) "Checking" else "Save and check", enabled = !verifying && url.isNotBlank()) {
                        verifying = true; verifyMsg = ""
                        scope.launch {
                            val k = key.ifBlank { s.key }
                            app.verify(url, k).onSuccess { app.prefs.update { it.copy(url = url, key = k) }; app.refresh(); key = ""; verifyMsg = "Connected · ${it.size} models" }.onFailure { verifyMsg = it.message ?: "Failed" }
                            verifying = false
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lamp(when (link) { Link.Ok -> C.green; Link.Checking -> C.amber; Link.Unknown -> C.text3; else -> C.accent })
                        Text(verifyMsg.ifBlank { when (link) { Link.Ok -> "Connected"; Link.Down -> "Unreachable"; Link.Refused -> "Key refused"; else -> "" } }, style = T.small, color = C.text2)
                    }
                }
                val stats by Telemetry.last.collectAsStateWithLifecycle()
                stats?.let { t ->
                    val pct = if (t.prompt > 0) t.cached * 100 / t.prompt else 0
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lamp(if (pct >= 70) C.green else if (t.cached > 0) C.amber else C.text3)
                        Text("Last turn · ${t.model} · ${t.prompt} in, $pct% cached · ${t.tools} tools · ${t.tier.name.lowercase()} · ${t.plan}", style = T.mono.copy(fontSize = 11.5.sp), color = C.text2)
                    }
                }
                Rule()
                ModelPick("Chat model", s.chatModel, models.filter { it.modality == "text" }.sortedWith(compareBy({ !it.alias }, { it.id })).map { it.id }) { v -> app.prefs.update { it.copy(chatModel = v) } }
                val imageIds = models.filter { it.modality == "image_generation" }.map { it.id }
                val sttIds = models.filter { it.modality == "audio" }.map { it.id }
                val ttsIds = models.filter { it.modality == "speech" }.map { it.id }
                // Only offer what this server actually has. Before the list loads (or if it fails) show everything so settings stay reachable.
                val loaded = models.isNotEmpty()
                if (!loaded || imageIds.isNotEmpty()) { Rule(); ModelPick("Image model", s.imageModel, imageIds) { v -> app.prefs.update { it.copy(imageModel = v) } } }
                if (!loaded || sttIds.isNotEmpty()) { Rule(); ModelPick("Speech to text", s.sttModel, sttIds) { v -> app.prefs.update { it.copy(sttModel = v) } } }
                if (!loaded || ttsIds.isNotEmpty()) { Rule(); ModelPick("Text to speech", s.ttsModel, ttsIds) { v -> app.prefs.update { it.copy(ttsModel = v) } } }
                var voices by remember { mutableStateOf(listOf<String>()) }
                LaunchedEffect(s.url, s.key) { if (s.key.isNotBlank()) voices = runCatching { app.voices() }.getOrDefault(emptyList()) }
                if (!loaded || ttsIds.isNotEmpty()) { Rule(); ModelPick("Voice", s.ttsVoice, voices) { v -> app.prefs.update { it.copy(ttsVoice = v) } } }
                Rule()
                OutlineButton("Sign out", Modifier.fillMaxWidth(), color = C.accentText) { confirmSignOut = true }
            }

            Section("Capabilities") {
                capsReport(models, caps).lines().forEach { Text(it, style = T.small, color = C.text2) }
            }

            if (caps.drafting) Section("Messages") { MessagesEntry() }
            if (CallLane.available) Section("Calls") { CallLane.SettingsRow() }
            if (caps.research) Section("Browser") {
                BrowserSettings()
                ScreenLane.SettingsRow()
            }
            SkillsSettings(caps)
            Section("Python") { PythonSettings() }

            Section("Look") { Segmented(listOf("System", "Dark", "Light"), s.theme.replaceFirstChar { it.uppercase() }) { v -> app.prefs.update { it.copy(theme = v.lowercase()) } } }

            Section("Your instructions") {
                Field(instr, "How should Caboose talk to you? What should it always know?", singleLine = false) { instr = it }
                if (instr != s.instructions) PrimaryButton("Save instructions", Modifier.fillMaxWidth()) { app.prefs.update { it.copy(instructions = instr) } }
            }

            Section("Nowledge Mem") { MemSection(app.prefs, s) }

            Section("Backup") {
                Panel {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Lamp(if (busy.isNotBlank()) C.amber else if (s.lastBackup > 0) C.green else C.text3, 10.dp)
                            Display(if (busy.isNotBlank()) "Backing up" + (progress?.let { " $it%" } ?: "") else if (s.lastBackup > 0) "Backed up" else "Not backed up", 26)
                        }
                        Text(if (s.lastBackup > 0) "Last backup ${SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(s.lastBackup))}" + (if (s.lastBackupSize > 0) " · ${humanSize(s.lastBackupSize)}" else "") else "Chats, memory, automations and settings live only on this phone.", style = T.mono.copy(fontSize = 12.5.sp), color = C.text2)
                        if (s.lastBackup > 0 && s.lastBackupCounts.isNotBlank()) Text(s.lastBackupCounts, style = T.small, color = C.text2)
                        if (msg.isNotBlank()) Text(msg, style = T.small, color = C.text)
                    }
                    Rule()
                    Row(Modifier.fillMaxWidth().clickable(enabled = busy.isBlank()) { if (s.backupUri.isBlank()) folder.launch(null) else backupNow() }.padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center) {
                        Text(if (s.backupUri.isBlank()) "Choose a backup folder" else if (busy.isNotBlank()) "Backing up" else "Back up now", style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.accentText)
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { folder.launch(null) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Backup to a folder you pick", style = T.body, color = C.text); Text(if (s.backupUri.isBlank()) "Any folder on this phone, or one a cloud drive app shows. Caboose never signs in to anything." else folderName, style = T.small, color = C.text3, maxLines = 2) }
                    Text(if (s.backupUri.isBlank()) "Choose" else "Change", style = T.bold, color = C.accentText)
                }
                Stencil("Automatically")
                Segmented(listOf("Off", "Daily", "Weekly", "Monthly"), s.backupFreq.replaceFirstChar { it.uppercase() }) { v -> app.prefs.update { it.copy(backupFreq = v.lowercase()) }; Scheduler.scheduleBackup(ctx) }
                Text(when (s.backupFreq) { "daily" -> "Runs about once a day, while charging."; "weekly" -> "Runs about once a week, while charging."; "monthly" -> "Runs about once a month, while charging."; else -> "Only when you tap Back up now." } + if (s.backupUri.isBlank() && s.backupFreq != "off") " Choose a folder first." else "", style = T.small.copy(fontSize = 13.sp), color = C.text3)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Wi-Fi only", style = T.body, color = C.text); Text("Skip mobile data for automatic backups", style = T.small, color = C.text3) }
                    CabooseSwitch(s.backupWifiOnly, "Wi-Fi only") { v -> app.prefs.update { it.copy(backupWifiOnly = v) }; Scheduler.scheduleBackup(ctx) }
                }
                Rule()
                Stencil("Include")
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Generated images and files", style = T.body, color = C.text); Text("Chats, memory and automations always back up · ${humanSize(mediaBytes)}", style = T.small, color = C.text3) }
                    CabooseSwitch(s.backupMedia, "Include generated images and files") { v -> app.prefs.update { it.copy(backupMedia = v) } }
                }
                Rule()
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Encrypt the backup", style = T.body, color = C.text); Text("Recommended. Only your passphrase or key opens it.", style = T.small, color = C.text3) }
                    CabooseSwitch(s.backupEncrypt, "Encrypt backup") { v -> app.prefs.update { it.copy(backupEncrypt = v) }; if (v && s.backupPass.isEmpty()) passDialog = true }
                }
                if (s.backupEncrypt) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { passDialog = true }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("Change passphrase", style = T.body, color = C.text); Text(if (s.backupPass.isEmpty()) "Not set. Backups need one." else "Set. It is kept on this phone, sealed by Android's keystore, and is never in a backup.", style = T.small, color = if (s.backupPass.isEmpty()) C.accentText else C.text3) }
                        Text(if (s.backupPass.isEmpty()) "Set" else "Change", style = T.bold, color = C.accentText)
                    }
                    Text("If you lose the passphrase or key nobody can restore the backup, including us. Your Roundhouse key is never included.", style = T.small.copy(fontSize = 13.sp), color = C.text3)
                } else Panel(border = C.amber) { Text("Without encryption, anyone who can open this folder can read your chats and memory.", style = T.small, color = C.text, modifier = Modifier.padding(12.dp)) }
                OutlineButton("Restore from a backup file", Modifier.fillMaxWidth()) { pickFile.launch(arrayOf("*/*")) }
            }

            Section("This phone") {
                Text("Caboose 0.1.0 · Chats, memory and files are stored on this phone only.", style = T.small.copy(fontSize = 12.5.sp), color = C.text3, modifier = Modifier.padding(bottom = 32.dp))
            }
        }
    }

    restoreBytes?.let { bytes ->
        AlertDialog(onDismissRequest = { restoreBytes = null }, containerColor = C.surface, title = {}, confirmButton = {},
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { RestorePanel(bytes, finishLabel = "Done", cancelLabel = "Cancel", onCancel = { restoreBytes = null }, onFinish = { restoreBytes = null }) } })
    }
    if (passDialog) PassphraseDialog(onSave = { app.prefs.update { st -> st.copy(backupPass = it, backupEncrypt = true) }; passDialog = false }, onClose = { passDialog = false })
    if (confirmSignOut) AlertDialog(onDismissRequest = { confirmSignOut = false }, containerColor = C.surface, title = { Text("Sign out?", style = T.bold, color = C.text) },
        text = { Text("The Roundhouse key is removed from this phone. Chats and memory stay.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Sign out", C.accentText) { app.prefs.update { it.copy(key = "", onboarded = false) }; confirmSignOut = false; onSignedOut() } },
        dismissButton = { TextAction("Cancel", C.text2) { confirmSignOut = false } })
}

/** Set the backup passphrase: type one, or generate a 64-character key. A generated key is shown here once, with a copy button. */
@Composable
private fun PassphraseDialog(onSave: (String) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf("Passphrase") }
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    val gen = remember { BackupKey.generate() }
    var copied by remember { mutableStateOf(false) }
    val problem = BackupKey.passphraseProblem(p1)
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text("Change passphrase", style = T.bold, color = C.text) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Segmented(listOf("Passphrase", "Generated key"), mode) { mode = it }
            if (mode == "Passphrase") {
                Field(p1, "New passphrase", secret = true) { p1 = it }
                Field(p2, "Type it again", secret = true) { p2 = it }
                Text(if (p1.isNotEmpty() && problem != null) problem else if (p2.isNotEmpty() && p1 != p2) "The two do not match." else "New backups use it. Older backups still need the passphrase they were made with.", style = T.small, color = if (p1.isNotEmpty() && problem != null || p2.isNotEmpty() && p1 != p2) C.accentText else C.text3)
            } else {
                Panel { Text(BackupKey.format(gen), style = T.monoB, color = C.text, modifier = Modifier.padding(12.dp)) }
                OutlineButton(if (copied) "Copied" else "Copy key") {
                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Caboose backup key", gen).apply {
                        description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                    })
                    copied = true
                }
                Text("This key is shown once. Save it in a password manager now. Without it nobody can restore the backup, including us.", style = T.small, color = C.text3)
            }
        } },
        confirmButton = { TextAction(if (mode == "Passphrase") "Save passphrase" else "I saved the key") {
            if (mode == "Passphrase") { if (problem == null && p1 == p2) onSave(p1) } else if (copied) onSave(gen)
        } },
        dismissButton = { TextAction("Cancel", C.text2, onClose) })
}
