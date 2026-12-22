package app.caboose.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.browser.Browser
import app.caboose.browser.Errand
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.*
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.ZoneId

private const val SUB_SEND = "email_send"
private const val SUB_DRAFT = "email_draft"

/** The words of the browser panel when Write to cancel opened the provider's cancel page. As on iPhone. */
internal object CancelSubWords {
    val ERRAND = Errand("Do what the page asks, then go back to the bill.", "Back to the bill")
}

/** Opens the provider's cancel page in Caboose's browser, with the way back to the bill. */
internal fun openCancelPage(ctx: Context, url: String) {
    Browser.openForUser(ctx, "", url, errand = CancelSubWords.ERRAND)
}

private fun subToolAllowed(ctx: Context, tool: String) = Prefs.get(ctx).value.let { it.toolOn[tool] != false && it.toolPerm[tool] != "off" }

private fun subHasMailApp(ctx: Context): Boolean = runCatching {
    ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), 0).isNotEmpty()
}.getOrDefault(false)

/**
 * The cancellation mail written from the contract. The sheet shows the whole mail before anything is sent, and Send goes through email.send
 * with the same account and ask as every mail. With no mailbox that can send it offers Save as draft, Open in mail app or Copy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CancelSubSheet(folderId: Long, stepId: Long, onClose: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val dao = remember { FolderDesk.dao(ctx) }
    val folder by remember(folderId) { dao.flow(folderId) }.collectAsStateWithLifecycle(null)
    val mails by remember(folderId) { dao.mails(folderId) }.collectAsStateWithLifecycle(emptyList())
    val entries by remember(folderId) { dao.entries(folderId) }.collectAsStateWithLifecycle(emptyList())
    val state = remember(mails, entries) { FolderState(mails, entries) }
    val today = remember { LocalDate.now() }
    val zone = remember { ZoneId.systemDefault() }
    val c = remember(state, today) { BillCases.of(state, zone, today).firstOrNull { it.id == stepId } }
    val s = remember(c, today) { c?.let { BillSubs.sub(it, today) } }
    val step = entries.firstOrNull { it.id == stepId }
    val paper = step?.let { e -> state.mails.firstOrNull { it.id == e.sourceId } }
    val accounts by remember { MailHub.accounts(ctx).flow }.collectAsStateWithLifecycle(emptyList())
    val core = accounts.firstOrNull { it.ready() } ?: accounts.firstOrNull()
    val fallback = remember { MutableStateFlow(MailPrefs()) }
    val prefs by (core?.store?.flow ?: fallback).collectAsStateWithLifecycle(MailPrefs())
    val ready = core?.ready() == true
    val canSend = ready && prefs.send && subToolAllowed(ctx, SUB_SEND)
    val canSave = ready && prefs.read && subToolAllowed(ctx, SUB_DRAFT)
    val draftTool = subToolAllowed(ctx, SUB_DRAFT)
    val hasApp = remember(ctx) { subHasMailApp(ctx) }
    val sendOff = ready && !prefs.send

    var to by rememberSaveable(stepId) { mutableStateOf("") }
    var subject by rememberSaveable(stepId) { mutableStateOf("") }
    var body by rememberSaveable(stepId) { mutableStateOf("") }
    var filled by rememberSaveable(stepId) { mutableStateOf(false) }
    var line by remember { mutableStateOf("") }
    var fault by remember { mutableStateOf("") }
    var over by remember { mutableStateOf(false) }
    LaunchedEffect(s?.id, step?.id) {
        if (!filled && s != null) {
            val (subj, text) = BillSubs.cancelDraft(s)
            subject = subj; body = text
            to = paper?.sender?.trim().orEmpty().takeIf { '@' in it }.orEmpty()
            filled = true
        }
    }
    val whole = line.isEmpty() && to.isNotBlank() && body.isNotBlank()
    fun why(e: Exception) = if (e is MailException || e is MailToolException) e.message.orEmpty() else e.told("That did not work.")

    fun doing(what: String, run: suspend () -> Unit) {
        line = what; fault = ""
        scope.launch {
            try { withContext(Dispatchers.IO) { run() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { over = (e as? MailException)?.fault == Fault.Unsure; fault = why(e) }
            line = ""
        }
    }

    fun go(send: Boolean, mode: String? = null) {
        val account = core?.address.orEmpty()
        val raw = buildJsonObject {
            put("to", to.trim()); put("subject", subject.trim()); put("body", body.trim())
            if (account.isNotBlank()) put("account", account)
            if (mode != null) put("mode", mode)
        }
        val tool = if (send) SUB_SEND else SUB_DRAFT
        val pinned = MailHub.pin(ctx, tool, raw)
        doing(if (send) "Sending" else if (mode == "app") "Opening your mail app" else "Saving") {
            if (send) {
                MailHub.ops(ctx).send(pinned)
                withContext(Dispatchers.Main) { onDone("Sent") }
            } else {
                MailHub.ops(ctx).draft(pinned)
                withContext(Dispatchers.Main) { onDone(if (mode == "app") "Opened in your mail app" else "Draft saved") }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Display(if (s == null) "Cancel subscription" else "Cancel ${s.name}", 28, caps = false)
            if (line.isNotEmpty()) TaskLine(line)
            if (fault.isNotEmpty()) Text(fault, style = T.body, color = C.text, modifier = Told)
            if (s == null || folder == null) {
                Text("That subscription is no longer in this folder.", style = T.body, color = C.text)
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
            } else if (!over) {
                Text("Written from the contract. Check it before you send it." + if (sendOff) " Sending is off for this mailbox. Turn it on in Connections." else "", style = T.small, color = C.text2)
                Stencil("From"); Text(core?.address.orEmpty().ifBlank { "No mail account" }, style = T.body, color = C.text)
                Stencil("To"); Field(to, "Address", singleLine = false, label = "To") { to = it.replace("\n", "") }
                Stencil("Subject"); Field(subject, "Subject", singleLine = false) { subject = it.replace("\n", " ") }
                Stencil("Mail"); Field(body, "Mail", singleLine = false) { body = it }
                Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canSend) {
                        PrimaryButton("Send it", Modifier.fillMaxWidth(), enabled = whole) { go(true) }
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(enabled = whole, role = Role.Button) {
                            Prefs.get(ctx).update { it.copy(toolPerm = it.toolPerm + (SUB_SEND to "auto")) }
                            go(true)
                        }.padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text("Always for this tool", style = T.bold.copy(fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, textDecoration = TextDecoration.Underline), color = if (whole) C.text else C.text3)
                        }
                        if (canSave) OutlineButton("Save as draft", Modifier.fillMaxWidth(), enabled = whole) { go(false, "drafts") }
                        OutlineButton("Copy", Modifier.fillMaxWidth(), enabled = line.isEmpty()) {
                            copyText(ctx, listOf("To: ${to.trim()}", "Subject: ${subject.trim()}", "", body.trim()).joinToString("\n")); onDone("Copied")
                        }
                    } else if (canSave) {
                        PrimaryButton("Save as draft", Modifier.fillMaxWidth(), enabled = whole) { go(false, "drafts") }
                        if (hasApp && draftTool) OutlineButton("Open in mail app", Modifier.fillMaxWidth(), enabled = line.isEmpty()) { go(false, "app") }
                        OutlineButton("Copy", Modifier.fillMaxWidth(), enabled = line.isEmpty()) {
                            copyText(ctx, listOf("To: ${to.trim()}", "Subject: ${subject.trim()}", "", body.trim()).joinToString("\n")); onDone("Copied")
                        }
                    } else {
                        if (hasApp && draftTool) OutlineButton("Open in mail app", Modifier.fillMaxWidth(), enabled = line.isEmpty()) { go(false, "app") }
                        OutlineButton("Copy", Modifier.fillMaxWidth(), enabled = line.isEmpty()) {
                            copyText(ctx, listOf("To: ${to.trim()}", "Subject: ${subject.trim()}", "", body.trim()).joinToString("\n")); onDone("Copied")
                        }
                    }
                }
            }
        }
    }
}
