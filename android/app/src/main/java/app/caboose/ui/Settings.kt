package app.caboose.ui

import app.caboose.drive.trouble
import app.caboose.net.Voices
import app.caboose.net.told
import app.caboose.agent.PyRuntime
import app.caboose.data.AppLock
import app.caboose.folders.HealthWords
import app.caboose.browser.BrowserStore
import app.caboose.mem.MemHub
import app.caboose.shop.GiftDesk
import app.caboose.shop.GiftStop
import app.caboose.actions.ActionsStore
import app.caboose.skills.SkillPrefs
import app.caboose.agent.Router
import app.caboose.scan.ScanWords
import app.caboose.forms.FormModelRole
import app.caboose.forms.FormModelRoles
import app.caboose.forms.FormParallelism
import app.caboose.forms.FormSay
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import android.app.Activity
import android.content.Intent
import android.net.Uri
import app.caboose.agent.Catalog
import app.caboose.agent.SearchHub
import app.caboose.connections.ConnRules
import app.caboose.connections.ConnSnapshot
import app.caboose.mail.MailHub
import app.caboose.net.McpAuth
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
import app.caboose.drive.DriveAuth
import app.caboose.drive.DriveBackup
import app.caboose.drive.DriveSignIn
import app.caboose.drive.DriveStore
import app.caboose.folders.FolderWatch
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
private fun Section(title: String, state: String = "", alert: Boolean = false, amber: Boolean = false, green: Boolean = false, open: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    if (!sectionShown(title, SectionInfo(state, alert, amber, green, open))) return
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
fun SettingsScreen(app: AppVm, onBack: () -> Unit, onServer: (String) -> Unit, onPick: (String) -> Unit = {}, onConnections: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by app.settings.collectAsStateWithLifecycle()
    val models by app.models.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var restoreFile by remember { mutableStateOf<java.io.File?>(null) }
    var driveRestore by remember { mutableStateOf(false) }
    var passDialog by remember { mutableStateOf(false) }
    val progress by Backup.progress.collectAsStateWithLifecycle()
    val caps by app.caps.collectAsStateWithLifecycle()
    var mediaBytes by remember { mutableStateOf(0L) }
    LaunchedEffect(s.lastBackup) { mediaBytes = withContext(Dispatchers.IO) { Backup.mediaSize(ctx) } }
    var instr by remember(s.instructions) { mutableStateOf(s.instructions) }
    var picking by remember { mutableStateOf(false) }

    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            app.prefs.update { it.copy(backupUri = uri.toString(), backupDrive = false, backupFailedAt = 0, backupFault = "") }; Scheduler.scheduleBackup(ctx, soon = true)
        }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { runCatching { withContext(Dispatchers.IO) { Backup.readFile(ctx, uri) } }.onSuccess { restoreFile = it }.onFailure { msg = "Could not read that file." } }
    }
    fun backupNow() {
        busy = "Backing up"; msg = ""
        if (s.backupUri.isBlank()) { busy = ""; return }
        scope.launch {
            try {
                val b = withContext(Dispatchers.IO) { Backup.toFolder(ctx) }
                msg = "Saved ${b.name} · ${humanSize(b.size)}\n${b.counts}"
            } catch (e: Exception) { msg = e.told("The backup was not saved. Is there room left in that folder?") }
            busy = ""
        }
    }
    val folderName = remember(s.backupUri) { runCatching { Uri.decode(Uri.parse(s.backupUri).lastPathSegment.orEmpty()).substringAfterLast(':').ifBlank { "Chosen folder" } }.getOrDefault("") }

    Column(Modifier.fillMaxSize().background(C.bg)) {
        // Beside the section list the bar names the section, and the list has the way back.
        val ix = LocalSettingsIndex.current
        val only = ix?.shown.orEmpty()
        val listScroll = rememberScrollState()
        val links by GatewayLink.all.collectAsStateWithLifecycle()
        val network by GatewayLink.network.collectAsStateWithLifecycle()
        val lists by Catalog.lists.collectAsStateWithLifecycle()
        val dao = remember { AppDb.get(ctx).dao() }
        val mcpServers by dao.servers().collectAsStateWithLifecycle(emptyList())
        val auth = remember { McpAuth.get(ctx) }
        val mcpStatuses by remember { auth.statuses(dao.servers()) }.collectAsStateWithLifecycle(emptyMap())
        val mails = remember { MailHub.accounts(ctx) }
        val mailAccounts by mails.flow.collectAsStateWithLifecycle()
        val mailStates = mailAccounts.map { key(it.id) { it.store.flow.collectAsStateWithLifecycle().value } }
        val searchStatus by SearchHub.status.collectAsStateWithLifecycle()
        val memStatus by MemHub.status.collectAsStateWithLifecycle()
        val memLastStatus by MemHub.lastStatus.collectAsStateWithLifecycle()
        val memCheckedAt by MemHub.checkedAt.collectAsStateWithLifecycle()
        val connRows = remember(s, caps, lists, links, network, searchStatus, memStatus, memLastStatus, memCheckedAt, mailAccounts, mailStates, mcpServers, mcpStatuses) {
            ConnSnapshot.rows(ctx, ctx as? Activity, s, caps, lists, links, network, searchStatus, memStatus, memLastStatus, memCheckedAt, mailAccounts, mcpServers, mcpStatuses, emptyMap())
        }
        val (ptrText, ptrAmber) = remember(connRows) { ConnRules.settingsPointer(ConnRules.needsYouCount(connRows)) }
        ScreenBar(only.ifEmpty { "Settings" }, calm = true, leading = if (ix?.beside == true) null else ({ IconBtn(Ic.Back, "Back", onClick = onBack) }))
        Column(Modifier.weight(1f).verticalScroll(if (only.isEmpty()) listScroll else key(only) { rememberScrollState() }).padding(horizontal = 16.dp).navigationBarsPadding().imePadding()) {
            if (ix != null && only.isEmpty()) SettingsList(ix, onPick)
            Section("Tools", ptrText, amber = ptrAmber, green = !ptrAmber, open = onConnections) {}
            val (modelsState, modelsFault) = ServerLogic.summary(s, links)
            Section("Models", modelsState, alert = modelsFault) { ModelsSettings(app, onServer) }

            if (caps.voicePage) Section("Voice", if (caps.tts) SettingsQuiet.state(voiceState(s, models)) else "") { VoiceSettings(app) }

            Section("Your instructions", SettingsQuiet.state(if (s.instructions.isBlank()) "None" else "Set")) {
                ActionRow("Language", languageLine(s.language), "Change") { picking = true }
                Text("Caboose writes to you in it, whatever language a mail or letter is in.", style = T.small, color = C.text2)
                Rule()
                Text("Caboose reads this before every new chat.", style = T.small, color = C.text2)
                Field(instr, "How should Caboose talk to you?", singleLine = false) { instr = it }
                if (instr != s.instructions) PrimaryButton("Save instructions", Modifier.fillMaxWidth()) { app.prefs.update { it.copy(instructions = instr) } }
            }

            val skills by remember { SkillPrefs.get(ctx) }.on.collectAsStateWithLifecycle()
            Section("Skills", SettingsQuiet.state(if (caps.skills && skills) "On" else "Off")) { SkillsSettings(caps) }

            Section("Bank app", SettingsQuiet.state(s.bank.name.ifEmpty { "Not picked" })) { BankSettings(app.prefs, s.bank) }

            Section(ScanWords.SECTION, SettingsQuiet.state(if (s.googleScanner) "On" else "Off")) {
                SwitchRow(ScanWords.TITLE, s.googleScanner, ScanWords.DETAIL) { v ->
                    app.prefs.update { it.copy(googleScanner = v) }
                }
            }

            Section(FormSay.SETTINGS_SECTION, SettingsQuiet.state(if (s.formsOnDevice) "On device" else "Server only")) {
                SwitchRow(FormSay.ON_DEVICE_TITLE, s.formsOnDevice, FormSay.ON_DEVICE_DETAIL) { v ->
                    app.prefs.update { it.copy(formsOnDevice = v) }
                }
                if (s.servers.isNotEmpty()) {
                    var advancedForms by rememberSaveable { mutableStateOf(false) }
                    Rule()
                    s.servers.forEach { sv ->
                        val chosen = s.formParallelism[sv.id]
                        val options = listOf(FormSay.PARALLELISM_AUTO, "1", "2", "3", "4", "5")
                        val current = chosen?.toString() ?: FormSay.PARALLELISM_AUTO
                        val label = if (s.servers.size > 1) "${FormSay.PARALLELISM_TITLE} (${sv.name})" else FormSay.PARALLELISM_TITLE
                        Text(label, style = T.bold, color = C.text)
                        Segmented(options, current) { v ->
                            app.prefs.update { st ->
                                val next = if (v == FormSay.PARALLELISM_AUTO) st.formParallelism - sv.id
                                else st.formParallelism + (sv.id to FormParallelism.clamp(v.toIntOrNull() ?: FormParallelism.AUTO_GATEWAY))
                                st.copy(formParallelism = next)
                            }
                        }
                    }
                    Text(FormSay.PARALLELISM_DETAIL, style = T.small, color = C.text2)
                    TextAction(if (advancedForms) "Less" else "Advanced", C.text2) { advancedForms = !advancedForms }
                    if (advancedForms) {
                        val activeSv = s.of(ModelJob.Chat)
                        val activeList = lists[activeSv.id]
                        val resolvedTranslate = FormModelRoles.resolve(FormModelRole.TranslateText, s, lists)
                        val activeModel = resolvedTranslate?.modelId?.ifBlank { null } ?: s.chatModel
                        if (activeModel.isNotBlank()) {
                            val mKey = FormParallelism.modelKey(activeSv.id, activeModel)
                            val mVal = s.formModelParallelism[mKey]
                            val mOpts = listOf(FormSay.PARALLELISM_AUTO, "1", "2", "3", "4", "5")
                            Text("${FormSay.MODEL_PARALLELISM_TITLE}: $activeModel", style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = C.text)
                            Segmented(mOpts, mVal?.toString() ?: FormSay.PARALLELISM_AUTO) { v ->
                                app.prefs.update { st ->
                                    val next = if (v == FormSay.PARALLELISM_AUTO) st.formModelParallelism - mKey
                                    else st.formModelParallelism + (mKey to FormParallelism.clamp(v.toIntOrNull() ?: FormParallelism.AUTO_GATEWAY))
                                    st.copy(formModelParallelism = next)
                                }
                            }
                        }
                        if (activeList != null && activeList.models.isNotEmpty()) {
                            var rolePick by remember { mutableStateOf<FormModelRole?>(null) }
                            Text(FormSay.MODEL_ROLES_TITLE, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = C.text)
                            val overrides = s.formRoleOverrides[activeSv.id].orEmpty()
                            FormModelRole.entries.forEach { role ->
                                ValueRow(role.label, overrides[role.key]?.ifBlank { null } ?: FormSay.PARALLELISM_AUTO) {
                                    rolePick = role
                                }
                            }
                            rolePick?.let { role ->
                                val modelIds = activeList.models.filter { it.modality == ModelJob.Chat.kind }.map { it.id }
                                PickSheet(
                                    title = role.label,
                                    groups = listOf(PickGroup(activeSv.id, "", "", modelIds)),
                                    current = JobPick(activeSv.id, overrides[role.key].orEmpty()),
                                    none = FormSay.PARALLELISM_AUTO,
                                    onClose = { rolePick = null },
                                ) { picked ->
                                    app.prefs.update { st ->
                                        val curMap = st.formRoleOverrides[activeSv.id].orEmpty()
                                        val updatedMap = if (picked.model.isBlank()) curMap - role.key else curMap + (role.key to picked.model)
                                        val nextAll = if (updatedMap.isEmpty()) st.formRoleOverrides - activeSv.id else st.formRoleOverrides + (activeSv.id to updatedMap)
                                        st.copy(formRoleOverrides = nextAll)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val hasScreenLock = onReturn { AppLock.hasScreenLock(ctx).toString() } == "true"
            val lockState = when { !hasScreenLock -> HealthWords.LOCK_STATE_NO_SCREEN; s.lockOn -> HealthWords.LOCK_STATE_ON; else -> HealthWords.LOCK_STATE_OFF }
            Section(HealthWords.LOCK_SECTION, SettingsQuiet.state(lockState)) {
                if (!hasScreenLock) {
                    Text(HealthWords.SET_LOCK_FIRST, style = T.body, color = C.text)
                    OutlineButton(HealthWords.OPEN_SETTINGS, Modifier.fillMaxWidth()) { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } }
                } else {
                    SwitchRow(HealthWords.LOCK_SWITCH, s.lockOn, HealthWords.LOCK_NOTE) { on ->
                        if (on) app.prefs.update { it.copy(lockOn = true) }
                        else AppLockUi.ask(ctx, HealthWords.LOCK_OFF_REASON) { ok ->
                            if (ok) { AppLock.forgetOpen(); app.prefs.update { it.copy(lockOn = false) } }
                        }
                    }
                }
            }

            if (caps.drafting && canListen(ctx)) Section("Reply help", onReturn { messagesState(ctx) }, open = { openMessages(ctx) }) { MessagesEntry() }
            if (CallLane.available) Section("Calls", onReturn { CallLane.state(ctx) }, open = { CallLane.open(ctx) }) { CallLane.SettingsRow() }
            if (caps.research) {
                val sites by remember { BrowserStore.get(ctx) }.sites.collectAsStateWithLifecycle()
                val browserState = when {
                    sites.isEmpty() && s.privateBrowser -> "Private"
                    sites.isEmpty() -> "No sites"
                    s.privateBrowser -> "${plural(sites.size, "site")}, private"
                    else -> plural(sites.size, "site")
                }
                Section("Browser", SettingsQuiet.state(browserState)) { BrowserSettings() }
                if (ScreenLane.available) Section("Control this screen", onReturn { ScreenLane.state(ctx) }, open = { ScreenLane.open(ctx) }) { ScreenLane.SettingsRow() }
            }
            Section("Run code", SettingsQuiet.state(onReturn { if (PyRuntime(ctx.applicationContext).installed()) "Installed" else "Not installed" })) { PythonSettings() }

            Section("Suggestions", SettingsQuiet.state(if (s.suggestionsOn) "On" else "Off")) {
                SwitchRow(
                    "Suggestions",
                    s.suggestionsOn,
                    "Show one quiet card under an answer when a missing ability would have helped. Off turns every suggestion card off.",
                ) { v -> app.prefs.update { it.copy(suggestionsOn = v) } }
            }

            Section("Your bills", SettingsQuiet.state(if (s.resolveMerchantsAuto) "Auto lookup on" else "Tap only")) {
                SwitchRow(
                    "Resolve new merchants automatically",
                    s.resolveMerchantsAuto,
                    "When your bills, orders, mail, About me and people do not say what a merchant sells, Caboose may search the web once using only the merchant name and country code. Amounts, IBANs, invoice numbers, addresses and mail text are never sent. Delicate and medical bills never leave this phone.",
                ) { v -> app.prefs.update { it.copy(resolveMerchantsAuto = v) } }
            }

            Section("Your shopping", SettingsQuiet.state(if (s.shopGifts) "On" else "Off")) {
                SwitchRow(
                    "Birthday and end-of-year reminders",
                    s.shopGifts,
                    "Birthdays come to Your turn two weeks ahead, end-of-year gifts from 1 December. Off ends the steps; your gift lists stay.",
                ) { v ->
                    app.prefs.update { it.copy(shopGifts = v) }
                    scope.launch(Dispatchers.IO) { FolderWatch.refresh(ctx) }
                    if (v && s.giftCalendars.isEmpty()) GiftDesk.calendarSheet.value = true
                }
                ActionRow("Calendars for birthdays", when (s.giftCalendars.size) { 0 -> "None"; 1 -> "1 chosen"; else -> "${s.giftCalendars.size} chosen" }, "Choose") {
                    GiftDesk.calendarSheet.value = true
                }
                StoppedGifts()
            }

            Section("Look", s.theme.replaceFirstChar { it.uppercase() }) { Segmented(listOf("System", "Dark", "Light"), s.theme.replaceFirstChar { it.uppercase() }) { v -> app.prefs.update { it.copy(theme = v.lowercase()) } } }

            val drive by remember { DriveStore.get(ctx) }.view.collectAsStateWithLifecycle()
            val driveTrouble = if (s.backupDrive) drive.trouble() else null
            val trouble = BackupPlan.trouble(s)
            Section("Backup", SettingsQuiet.state(driveTrouble ?: BackupPlan.state(s) ?: if (s.lastBackup > 0) SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(s.lastBackup)) else "Not backed up"), alert = driveTrouble != null || trouble != null) {
                val sending by DriveBackup.status.collectAsStateWithLifecycle()
                var pickDrive by remember(s.backupDrive) { mutableStateOf(s.backupDrive) }
                val offerDrive = DriveAuth.offered(drive != null); val toDrive = pickDrive && offerDrive
                val ready = if (toDrive) drive?.ended == "" else s.backupUri.isNotBlank()
                val doing = busy.ifBlank { DriveLogic.doing(sending) }
                Panel {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Lamp(if (doing.isNotBlank()) C.amber else if (BackupPlan.fails(s)) C.accent else if (s.lastBackup > 0) C.green else C.text3, 10.dp)
                            Display(if (doing.isNotBlank()) doing + (progress?.let { " $it%" } ?: "") else if (BackupPlan.fails(s)) "Not working" else if (s.lastBackup > 0) "Backed up" else "Not backed up", 26)
                        }
                        Text(if (s.lastBackup > 0) "Last backup ${SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(s.lastBackup))}" + (if (s.lastBackupSize > 0) " · ${humanSize(s.lastBackupSize)}" else "") + (if (s.lastBackupTo.isNotBlank()) " · ${s.lastBackupTo}" else "") else "Chats, About me, the timetable and settings live only on this phone.", style = T.small, color = C.text2)
                        if (s.lastBackup > 0 && s.lastBackupCounts.isNotBlank()) Text(s.lastBackupCounts, style = T.small, color = C.text2)
                        if (driveTrouble == null && trouble != null) Text(trouble, style = T.small, color = C.accentText)
                        if (msg.isNotBlank()) Text(msg, style = T.small, color = C.text)
                        if (toDrive && drive?.ended == "") (sending as? DriveBackup.Status.Failed)?.let { Text(it.line, style = T.small, color = C.accentText) }
                    }
                    Rule()
                    Row(Modifier.fillMaxWidth().clickable(enabled = doing.isBlank(), role = Role.Button) {
                        if (ready && BackupPlan.needsKey(s)) passDialog = true
                        else if (toDrive) { if (ready) { msg = ""; DriveBackup.now(ctx) } else if (drive?.notNow == true) scope.launch(Dispatchers.IO) { DriveStore.get(ctx).reopen() } else DriveSignIn.begin(ctx, drive?.email.orEmpty()) }
                        else if (ready) backupNow() else folder.launch(null)
                    }.padding(horizontal = 14.dp, vertical = 16.dp), horizontalArrangement = Arrangement.Center) {
                        Text(if (doing.isNotBlank()) "Backing up" else if (ready && BackupPlan.needsKey(s)) "Set a passphrase" else if (ready) "Back up now" else if (!toDrive) "Choose a backup folder" else if (drive == null) "Sign in with Google" else if (drive?.notNow == true) "Try again" else "Sign in again", style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.accentText)
                    }
                }
                Section("Save to", modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                if (offerDrive) Segmented(listOf("Folder", "Google Drive"), if (toDrive) "Google Drive" else "Folder") { v ->
                    pickDrive = v == "Google Drive"
                    // A place that is not set up yet takes over only once it is.
                    if (if (pickDrive) drive != null else s.backupUri.isNotBlank()) { app.prefs.update { it.copy(backupDrive = pickDrive) }; Scheduler.scheduleBackup(ctx) }
                }
                if (toDrive) DrivePlace(drive, waiting = s.backupUri.isNotBlank() && !s.backupDrive)
                else if (s.backupUri.isBlank()) Text("Any folder on this phone, or one a cloud drive app shows. A folder needs no sign-in." + (if (s.backupDrive) " Backups go to Google Drive until you choose one." else ""), style = T.small, color = C.text3)
                else ActionRow("Folder", folderName, "Change") { folder.launch(null) }
                if (!s.backupPlace && BackupPlan.every(s) != BackupPlan.OFF) Text("Once there is a place, Caboose makes a backup by itself. ${BackupPlan.line(s)}", style = T.small, color = C.text3)
                // Nothing below means anything until there is a place to write to.
                if (if (toDrive) drive != null else s.backupUri.isNotBlank()) BackupOptions(ctx, app.prefs, s, toDrive, mediaBytes, onPassphrase = { passDialog = true })
                if (drive != null) OutlineButton("Restore from Google Drive", Modifier.fillMaxWidth()) { driveRestore = true }
                OutlineButton("Restore from a backup file", Modifier.fillMaxWidth()) { pickFile.launch(arrayOf("*/*")) }
            }

            Section("About") { AboutSection(capsReport(models, caps)) }
        }
    }

    restoreFile?.let { file ->
        AlertDialog(onDismissRequest = { file.delete(); restoreFile = null }, containerColor = C.surface, title = {}, confirmButton = {},
            text = { Column { RestorePanel(file, finishLabel = "Done", cancelLabel = "Cancel", onCancel = { file.delete(); restoreFile = null }, onFinish = { restoreFile = null }) } })
    }
    if (driveRestore) AlertDialog(onDismissRequest = { driveRestore = false }, containerColor = C.surface, title = { Text("Restore from Google Drive", style = T.bold, color = C.text) }, confirmButton = {},
        dismissButton = { TextAction("Cancel", C.text2) { driveRestore = false } },
        text = { Column { DriveRestore { driveRestore = false; restoreFile = it } } })
    if (picking) LanguageDialog(s.language, { code -> app.prefs.update { it.copy(language = code) }; picking = false }) { picking = false }
    if (passDialog) PassphraseDialog(s.backupPass.isNotEmpty() || s.passShut != null, onSave = { app.prefs.save { st -> st.copy(backupPass = it, backupEncrypt = true, backupFailedAt = 0, backupFault = "") } ?: run { Scheduler.scheduleBackup(ctx, soon = BackupPlan.needsKey(s) || s.backupFailedAt > 0); DriveBackup.clearStatus(); passDialog = false; null } }, onClose = { passDialog = false })
}

@Composable
private fun BackupOptions(ctx: android.content.Context, prefs: app.caboose.data.Prefs, s: app.caboose.data.Settings, toDrive: Boolean, mediaBytes: Long, onPassphrase: () -> Unit) {
    Section("Automatically", modifier = Modifier.padding(top = 18.dp, bottom = 2.dp))
    Text(BackupPlan.line(s), style = T.small, color = C.text)
    var more by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.offset(x = (-8).dp)) { TextAction(if (more) "Less" else "More", C.text) { more = !more } }
    if (more) {
        Segmented(listOf("Off", "Daily", "Weekly", "Monthly"), BackupPlan.every(s).replaceFirstChar { it.uppercase() }) { v -> prefs.update { it.copy(backupFreq = v.lowercase()) }; Scheduler.scheduleBackup(ctx) }
        if (BackupPlan.every(s) != BackupPlan.OFF) SwitchRow("Wi-Fi only", s.backupWifiOnly) { v -> prefs.update { it.copy(backupWifiOnly = v) }; Scheduler.scheduleBackup(ctx) }
    }
    Section("What is saved", modifier = Modifier.padding(top = 18.dp, bottom = 2.dp))
    SwitchRow("Pictures and files", s.backupMedia, "Chats, About me and the timetable are always saved. This adds ${humanSize(mediaBytes)}.") { v -> prefs.update { it.copy(backupMedia = v) } }
    SwitchRow("Lock the backup", s.backupEncrypt, "Recommended. Only your passphrase or key opens it.") { v -> prefs.update { it.copy(backupEncrypt = v) }; Scheduler.scheduleBackup(ctx); if (v && BackupPlan.needsKey(s.copy(backupEncrypt = true))) onPassphrase() }
    if (s.backupEncrypt) {
        val set = s.backupPass.isNotEmpty()
        ActionRow("Passphrase", if (s.passShut != null) "The saved one did not open." else if (set) "Set. Kept on this phone and never in a backup. If you lose it, nobody can open the backup." else "Not set. Backups need one.", if (set) "Change" else "Set", alert = !set, onClick = onPassphrase)
    } else Panel(border = C.amber) { Text("Without a lock, " + (if (toDrive) "Google and anyone who can open your Drive" else "anyone who can open this folder") + " can read your chats and memory. Left out of it: ${app.caboose.data.BackupSay.OPEN.replaceFirstChar(Char::lowercase)}", style = T.small, color = C.text, modifier = Modifier.padding(12.dp)) }
}

@Composable
internal fun ActionRow(title: String, detail: String, action: String, alert: Boolean = false, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TitleAndDetail(title, detail, Modifier.weight(1f), alert = alert)
        Text(action, style = T.bold, color = C.accentText)
    }

/** The occasions stopped for good from a gift row's menu, each with **Remind me again**. */
@Composable
private fun StoppedGifts() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val stopped by remember { GiftDesk.stopped(ctx) }.collectAsStateWithLifecycle(emptyList())
    if (stopped.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("No reminders for", style = T.bold, color = C.text, modifier = Modifier.semantics { heading() })
        stopped.forEach { g ->
            val name = GiftStop.of(g.occasion, g.title).listed
            val again = { scope.launch { GiftDesk.remindAgain(ctx, g.id); ActionsStore.bump() }; Unit }
            if (bigText()) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(name, style = T.body, color = C.text)
                    Box(Modifier.offset(x = (-8).dp)) { TextAction("Remind me again", C.accentText, "Remind me again: $name", again) }
                }
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(name, style = T.body, color = C.text, modifier = Modifier.weight(1f))
                    // Its words end where Choose above ends.
                    Box(Modifier.offset(x = 8.dp)) { TextAction("Remind me again", C.accentText, "Remind me again: $name", again) }
                }
            }
        }
    }
}

private fun languageLine(code: String) = if (code.isEmpty()) "${PersonLanguage.name("")}, as the phone" else PersonLanguage.name(code)

/** The person's language: as the phone, the phone's own languages, then all others by name. */
@Composable
private fun LanguageDialog(now: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    // The languages of the phone's own settings, not every code there is.
    val all = remember { PersonLanguage.choices(android.os.LocaleList.getDefault().let { l -> (0 until l.size()).map { l[it] } }, android.content.res.Resources.getSystem().assets.locales.toList()) }
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, confirmButton = {}, dismissButton = { TextAction("Cancel", C.text2, onClose) },
        title = { Text("Language", style = T.bold, color = C.text) },
        text = {
            Column {
                PickRow(now.isEmpty(), "As the phone", PersonLanguage.name("")) { onPick("") }
                all.forEach { code -> PickRow(now == code, PersonLanguage.of(code), "") { onPick(code) } }
            }
        })
}

/** Set the backup passphrase: type one, or generate a 64-character key. A generated key is shown here once, with a copy button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PassphraseDialog(set: Boolean, /** Why it was not saved, else null. */ onSave: (String) -> String?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf("Passphrase") }
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    val gen = remember { BackupKey.generate() }
    var copied by remember { mutableStateOf(false) }
    val problem = BackupKey.saveProblem(p1, p2)
    var tried by remember { mutableStateOf(false) }; var fault by remember { mutableStateOf<String?>(null) }
    SteadyModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding().imePadding()) {
            Display(if (set) "Change passphrase" else "Set a passphrase", 28, modifier = Modifier.padding(horizontal = 16.dp))
            Segmented(listOf("Passphrase", "Generated key"), mode, Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) { mode = it }
            Column(Modifier.weight(1f).verticalScroll(key(mode) { rememberScrollState() }).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                fault?.let { Text(it, style = T.small, color = C.accentText) }
                Spacer(Modifier.height(4.dp))
            }
            ButtonPair(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), even = false) {
                OutlineButton("Cancel", onClick = onClose)
                PrimaryButton(if (mode == "Passphrase") "Save passphrase" else "I saved the key") {
                    if (mode != "Passphrase") fault = onSave(gen) else if (problem == null) fault = onSave(p1) else tried = true
                }
            }
        }
    }
}
