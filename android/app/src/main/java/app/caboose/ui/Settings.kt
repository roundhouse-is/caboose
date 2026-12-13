package app.caboose.ui

import app.caboose.agent.PyRuntime
import app.caboose.browser.BrowserStore
import app.caboose.mem.MemHub
import app.caboose.skills.SkillPrefs
import app.caboose.agent.Router
import app.caboose.automation.ScreenLane
import app.caboose.calls.CallLane
import app.caboose.browser.BrowserSettings
import app.caboose.agent.Tri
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
import app.caboose.messages.canListen
import app.caboose.messages.messagesState
import app.caboose.messages.openMessages
import app.caboose.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

@Composable
private fun Section(title: String, state: String = "", alert: Boolean = false, open: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    if (!sectionShown(title, SectionInfo(state, alert, open))) return
    // The bar above names the section.
    Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}

/** A state read from outside Compose, read again when the user comes back from the screen that changes it. */
@Composable
private fun onReturn(read: () -> String): String {
    var v by remember { mutableStateOf(read()) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { v = read(); onPauseOrDispose { } }
    return v
}

@Composable
fun SettingsScreen(app: AppVm, onBack: () -> Unit, onServer: (String) -> Unit, onPick: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by app.settings.collectAsStateWithLifecycle()
    val models by app.models.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var restoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var passDialog by remember { mutableStateOf(false) }
    val progress by Backup.progress.collectAsStateWithLifecycle()
    val caps by app.caps.collectAsStateWithLifecycle()
    var mediaBytes by remember { mutableStateOf(0L) }
    LaunchedEffect(s.lastBackup) { mediaBytes = withContext(Dispatchers.IO) { Backup.mediaSize(ctx) } }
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
        // Beside the section list the bar names the section, and the list has the way back.
        val ix = LocalSettingsIndex.current
        val only = ix?.shown.orEmpty()
        val listScroll = rememberScrollState()
        ScreenBar(only.ifEmpty { "Settings" }, leading = if (ix?.beside == true) null else ({ IconBtn(Ic.Back, "Back", onClick = onBack) }))
        Column(Modifier.weight(1f).verticalScroll(if (only.isEmpty()) listScroll else key(only) { rememberScrollState() }).padding(horizontal = 16.dp).navigationBarsPadding().imePadding()) {
            if (ix != null && only.isEmpty()) SettingsList(ix, onPick)
            val links by GatewayLink.all.collectAsStateWithLifecycle()
            val (modelsState, modelsFault) = ServerLogic.summary(s, links)
            Section("Models", modelsState, alert = modelsFault) { ModelsSettings(app, onServer) }

            Section("Your instructions", if (s.instructions.isBlank()) "None" else "Set") {
                Text("Caboose reads this before every new chat.", style = T.small, color = C.text2)
                Field(instr, "How should Caboose talk to you? What should it always know?", singleLine = false) { instr = it }
                if (instr != s.instructions) PrimaryButton("Save instructions", Modifier.fillMaxWidth()) { app.prefs.update { it.copy(instructions = instr) } }
            }

            val skills by remember { SkillPrefs.get(ctx) }.on.collectAsStateWithLifecycle()
            Section("Skills", if (caps.skills && skills) "On" else "Off") { SkillsSettings(caps) }

            val mem by MemHub.status.collectAsStateWithLifecycle()
            val memFault = s.memOn && ConnectionsLogic.memLine(mem).first == LampTone.Red
            Section("Nowledge Mem", if (!s.memOn) "Off" else if (memFault) "Not working" else "On", alert = memFault) { MemSection(app.prefs, s) }

            Section("Web search", searchState(s)) { SearchSettings(app.prefs, s) }

            if (caps.drafting && canListen(ctx)) Section("Messages", onReturn { messagesState(ctx) }, open = { openMessages(ctx) }) { MessagesEntry() }
            if (CallLane.available) Section("Calls", onReturn { CallLane.state(ctx) }, open = { CallLane.open(ctx) }) { CallLane.SettingsRow() }
            if (caps.research) {
                val sites by remember { BrowserStore.get(ctx) }.sites.collectAsStateWithLifecycle()
                Section("Browser", if (sites.isEmpty()) "No sites" else plural(sites.size, "site")) { BrowserSettings() }
                if (ScreenLane.available) Section("Screen control", onReturn { ScreenLane.state(ctx) }, open = { ScreenLane.open(ctx) }) { ScreenLane.SettingsRow() }
            }
            Section("Python", onReturn { if (PyRuntime(ctx.applicationContext).installed()) "Installed" else "Not installed" }) { PythonSettings() }

            Section("Look", s.theme.replaceFirstChar { it.uppercase() }) { Segmented(listOf("System", "Dark", "Light"), s.theme.replaceFirstChar { it.uppercase() }) { v -> app.prefs.update { it.copy(theme = v.lowercase()) } } }

            Section("Backup", if (s.lastBackup > 0) SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(s.lastBackup)) else "Not backed up") {
                Panel {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Lamp(if (busy.isNotBlank()) C.amber else if (s.lastBackup > 0) C.green else C.text3, 10.dp)
                            Display(if (busy.isNotBlank()) "Backing up" + (progress?.let { " $it%" } ?: "") else if (s.lastBackup > 0) "Backed up" else "Not backed up", 26)
                        }
                        Text(if (s.lastBackup > 0) "Last backup ${SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(s.lastBackup))}" + (if (s.lastBackupSize > 0) " · ${humanSize(s.lastBackupSize)}" else "") else "Chats, memory, automations and settings live only on this phone.", style = T.small, color = C.text2)
                        if (s.lastBackup > 0 && s.lastBackupCounts.isNotBlank()) Text(s.lastBackupCounts, style = T.small, color = C.text2)
                        if (msg.isNotBlank()) Text(msg, style = T.small, color = C.text)
                    }
                    Rule()
                    Row(Modifier.fillMaxWidth().clickable(enabled = busy.isBlank()) { if (s.backupUri.isBlank()) folder.launch(null) else backupNow() }.padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center) {
                        Text(if (s.backupUri.isBlank()) "Choose a backup folder" else if (busy.isNotBlank()) "Backing up" else "Back up now", style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.accentText)
                    }
                }
                // Nothing below means anything until there is a folder to write to.
                if (s.backupUri.isBlank()) Text("Any folder on this phone, or one a cloud drive app shows. Caboose never signs in to anything.", style = T.small, color = C.text3)
                else BackupOptions(ctx, app.prefs, s, folderName, mediaBytes, onFolder = { folder.launch(null) }, onPassphrase = { passDialog = true })
                OutlineButton("Restore from a backup file", Modifier.fillMaxWidth()) { pickFile.launch(arrayOf("*/*")) }
            }

            Section("About") { AboutSection(capsReport(models, caps)) }
        }
    }

    restoreBytes?.let { bytes ->
        AlertDialog(onDismissRequest = { restoreBytes = null }, containerColor = C.surface, title = {}, confirmButton = {},
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { RestorePanel(bytes, finishLabel = "Done", cancelLabel = "Cancel", onCancel = { restoreBytes = null }, onFinish = { restoreBytes = null }) } })
    }
    if (passDialog) PassphraseDialog(s.backupPass.isNotEmpty(), onSave = { app.prefs.update { st -> st.copy(backupPass = it, backupEncrypt = true) }; passDialog = false }, onClose = { passDialog = false })
}

@Composable
private fun BackupOptions(ctx: android.content.Context, prefs: app.caboose.data.Prefs, s: app.caboose.data.Settings, folderName: String, mediaBytes: Long, onFolder: () -> Unit, onPassphrase: () -> Unit) {
    ActionRow("Folder", folderName, "Change", onClick = onFolder)
    Stencil("Automatically", modifier = Modifier.padding(top = 18.dp, bottom = 2.dp))
    Segmented(listOf("Off", "Daily", "Weekly", "Monthly"), s.backupFreq.replaceFirstChar { it.uppercase() }) { v -> prefs.update { it.copy(backupFreq = v.lowercase()) }; Scheduler.scheduleBackup(ctx) }
    if (s.backupFreq != "off") {
        Text("While the phone is charging.", style = T.small, color = C.text3)
        SwitchRow("Wi-Fi only", s.backupWifiOnly) { v -> prefs.update { it.copy(backupWifiOnly = v) }; Scheduler.scheduleBackup(ctx) }
    }
    Stencil("What is saved", modifier = Modifier.padding(top = 18.dp, bottom = 2.dp))
    SwitchRow("Generated images and files", s.backupMedia, "Chats, memory and automations are always saved. This adds ${humanSize(mediaBytes)}.") { v -> prefs.update { it.copy(backupMedia = v) } }
    SwitchRow("Encrypt the backup", s.backupEncrypt, "Recommended. Only your passphrase or key opens it.") { v -> prefs.update { it.copy(backupEncrypt = v) }; if (v && s.backupPass.isEmpty()) onPassphrase() }
    if (s.backupEncrypt) {
        val set = s.backupPass.isNotEmpty()
        ActionRow("Passphrase", if (set) "Set. Kept on this phone and never in a backup. If you lose it, nobody can open the backup." else "Not set. Backups need one.", if (set) "Change" else "Set", alert = !set, onClick = onPassphrase)
    } else Panel(border = C.amber) { Text("Without encryption, anyone who can open this folder can read your chats and memory.", style = T.small, color = C.text, modifier = Modifier.padding(12.dp)) }
}

@Composable
private fun ActionRow(title: String, detail: String, action: String, alert: Boolean = false, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TitleAndDetail(title, detail, Modifier.weight(1f), alert = alert)
        Text(action, style = T.bold, color = C.accentText)
    }

/** Set the backup passphrase: type one, or generate a 64-character key. A generated key is shown here once, with a copy button. */
@Composable
private fun PassphraseDialog(set: Boolean, onSave: (String) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf("Passphrase") }
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    val gen = remember { BackupKey.generate() }
    var copied by remember { mutableStateOf(false) }
    val problem = BackupKey.saveProblem(p1, p2)
    var tried by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text(if (set) "Change passphrase" else "Set a passphrase", style = T.bold, color = C.text) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Segmented(listOf("Passphrase", "Generated key"), mode) { mode = it }
            if (mode == "Passphrase") {
                Field(p1, "New passphrase", secret = true) { p1 = it }
                Field(p2, "Type it again", secret = true) { p2 = it }
                val why = problem.takeIf { tried || (p1.isNotEmpty() && BackupKey.passphraseProblem(p1) != null) || (p2.isNotEmpty() && p1 != p2) }
                Text(why ?: if (set) "New backups use it. Older backups still need the passphrase they were made with." else "You need it to restore on another phone.", style = T.small, color = if (why != null) C.accentText else C.text3)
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
            if (mode != "Passphrase") onSave(gen) else if (problem == null) onSave(p1) else tried = true
        } },
        dismissButton = { TextAction("Cancel", C.text2, onClose) })
}
