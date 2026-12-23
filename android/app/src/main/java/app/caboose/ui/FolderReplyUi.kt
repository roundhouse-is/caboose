package app.caboose.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.*
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.net.URI

private const val REPLY_SEND = "email_send"
private const val REPLY_DRAFT = "email_draft"

private fun toolAllowed(ctx: Context, tool: String) = Prefs.get(ctx).value.let { it.toolOn[tool] != false && it.toolPerm[tool] != "off" }

private fun hasMailApp(ctx: Context): Boolean = runCatching {
    ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), 0).isNotEmpty()
}.getOrDefault(false)

/**
 * The reply to a step that asks the person to write back. Choose the words, read the draft that the server wrote, then send it through the
 * gate of every mail, save it as a draft, copy it or open it in the mail app. Nothing leaves the phone before Send is confirmed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplySheet(folderId: Long, entryId: Long, onClose: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val dao = remember { FolderDesk.dao(ctx) }
    val folder by remember(folderId) { dao.flow(folderId) }.collectAsStateWithLifecycle(null)
    val mails by remember(folderId) { dao.mails(folderId) }.collectAsStateWithLifecycle(emptyList())
    val entries by remember(folderId) { dao.entries(folderId) }.collectAsStateWithLifecycle(emptyList())
    val state = remember(mails, entries) { FolderState(mails, entries) }
    val entry = entries.firstOrNull { it.id == entryId }
    val sourceMail = entry?.let { FolderReply.source(state, it) }
    val options = remember(entry?.id, entry?.options) { entry?.let(FolderReply::options).orEmpty() }

    var chosen by rememberSaveable(entryId) { mutableStateOf<String?>(null) }
    var showBox by rememberSaveable(entryId) { mutableStateOf(options.isEmpty()) }
    var words by rememberSaveable(entryId) { mutableStateOf("") }
    var phase by rememberSaveable(entryId) { mutableStateOf("choose") }
    var draft by rememberSaveable(entryId, stateSaver = Saver<ReplyDraft?, String>({ it?.let { d -> Json.encodeToString(d) } }, { Json.decodeFromString(it) })) { mutableStateOf<ReplyDraft?>(null) }
    var to by rememberSaveable(entryId) { mutableStateOf("") }
    var subject by rememberSaveable(entryId) { mutableStateOf("") }
    var body by rememberSaveable(entryId) { mutableStateOf("") }
    var line by remember { mutableStateOf("") }
    var fault by remember { mutableStateOf("") }
    var asks by remember { mutableStateOf<ReplyAsk?>(null) }
    var over by remember { mutableStateOf(false) }

    val accounts by remember { MailHub.accounts(ctx).flow }.collectAsStateWithLifecycle(emptyList())
    val core = accounts.firstOrNull { it.id == sourceMail?.account }
    val prefs by produceState(core?.store?.value, core?.id) { if (core != null) core.store.flow.collect { value = it } }
    val ready = core?.ready() == true
    val canSend = ready && prefs?.send == true && toolAllowed(ctx, REPLY_SEND)
    val canSave = ready && prefs?.read == true && toolAllowed(ctx, REPLY_DRAFT)
    val hasApp = remember(ctx) { hasMailApp(ctx) }
    val draftTool = toolAllowed(ctx, REPLY_DRAFT)
    val sendOff = ready && prefs?.send != true

    fun work() = FolderDesk.work(ctx)
    fun care() = FolderCare(work())
    fun why(e: Exception) = if (e is MailException || e is MailToolException) e.message.orEmpty() else e.told("That did not work.")

    fun write() {
        val option = options.firstOrNull { it.words == chosen }
        line = "Your server is writing the answer"; fault = ""
        scope.launch {
            try {
                val d = withContext(Dispatchers.IO) { care().replyDraft(folderId, entryId, option, if (showBox) words else "") }
                draft = d; to = d.to; subject = d.subject; body = d.body; phase = "read"
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                val said = why(e)
                fault = said
                if ("Your server wrote nothing" in said) { body = ""; words = ""; showBox = true; phase = "choose" }
            }
            line = ""
        }
    }

    fun doing(what: String, run: suspend () -> Unit) {
        line = what; fault = ""
        scope.launch {
            try { withContext(Dispatchers.IO) { run() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { over = (e as? MailException)?.fault == Fault.Unsure; fault = why(e) }
            line = ""
        }
    }

    fun go(tool: String, call: JsonObject) {
        asks = null
        doing(when (tool) { REPLY_SEND -> "Sending"; "open" -> "Opening your mail app"; else -> "Saving" }) {
            if (tool == REPLY_SEND) {
                val id = Json.parseToJsonElement(MailHub.ops(ctx).send(call)).jsonObject["message_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val d = draft ?: return@doing
                FolderDesk.word(ctx, folderId) { FolderCare(it).replySent(folderId, d, id) }
                withContext(Dispatchers.Main) { onDone("Sent") }
            } else {
                MailHub.ops(ctx).draft(call)
                withContext(Dispatchers.Main) { onDone(if (tool == "open") "Opened in your mail app" else "Draft saved") }
            }
        }
    }

    fun asking(tool: String) {
        val d = draft ?: return
        doing("Looking up the mail that it answers") {
            val call = care().replyCall(folderId, d).let { c ->
                when (tool) {
                    REPLY_SEND -> c
                    else -> JsonObject(c + ("mode" to JsonPrimitive(if (tool == "open") "app" else "drafts")))
                }
            }
            val toolName = if (tool == REPLY_SEND) REPLY_SEND else REPLY_DRAFT
            val pinned = MailHub.pin(ctx, toolName, call)
            // The sheet itself is the ask for a reply the person read. Other uses of the mail tool keep their own gate.
            if (tool == REPLY_SEND) withContext(Dispatchers.Main) { go(tool, pinned) }
            else {
                val prefsNow = Prefs.get(ctx).value
                val automatic = !MailHub.mustAsk(ctx, toolName, pinned) && (prefsNow.toolPerm[toolName] == "auto" || prefsNow.autoMode)
                if (automatic) withContext(Dispatchers.Main) { go(tool, pinned) }
                else {
                    val label = "email.draft"
                    withContext(Dispatchers.Main) { asks = ReplyAsk(tool, pinned, MailHub.summary(ctx, label, pinned), sends = false) }
                }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Display("Reply", 28)
                if (entry == null || sourceMail == null) {
                    Text("That step can no longer be answered by mail.", style = T.body, color = C.text)
                    Spacer(Modifier.height(12.dp))
                    PrimaryButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
                    Spacer(Modifier.height(8.dp))
                    return@Column
                }
                if (line.isNotEmpty()) TaskLine(line)
                if (fault.isNotEmpty()) Text(fault, style = T.body, color = C.text, modifier = Told)
                val q = asks
                when {
                    q != null -> Panel(border = C.amber, fill = C.amberBg) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MailHub.summary(ctx, if (q.tool == REPLY_SEND) "email.send" else "email.draft", q.call).lines().forEachIndexed { i, l ->
                            Text(l, style = if (i == 0) T.bold else T.body, color = C.text, modifier = if (i == 0) Told else Modifier)
                        }
                        if (q.tool != REPLY_SEND) Text("\n" + (body.trim()), style = T.body, color = C.text)
                    } }
                    phase == "choose" -> {
                        Text(entry.words, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
                        Text("\"${entry.quote}\"", style = T.small, color = C.text2)
                        options.forEach { opt ->
                            val on = chosen == opt.words
                            if (on) PrimaryButton(opt.words, Modifier.fillMaxWidth()) { chosen = null }
                            else OutlineButton(opt.words, Modifier.fillMaxWidth()) { chosen = opt.words }
                            Text("\"${opt.quote}\"", style = T.small, color = C.text2)
                        }
                        if (options.isNotEmpty()) OutlineButton("Something else", Modifier.fillMaxWidth()) { showBox = true }
                        if (showBox) {
                            Stencil("Your words")
                            Field(words, if (options.isEmpty()) "Write your answer" else "Something else, in your own words", singleLine = false, label = "Your words") { words = it }
                        }
                        val whole = chosen != null || (showBox && words.isNotBlank())
                        PrimaryButton("Write", Modifier.fillMaxWidth(), enabled = whole && line.isEmpty()) { write() }
                    }
                    draft != null -> {
                        Stencil("From"); Text(core?.address.orEmpty().ifBlank { "Your mail account" }, style = T.body, color = C.text)
                        Stencil("To"); Field(to, "Address", singleLine = false, label = "To") { to = it.replace("\n", "") }
                        Stencil("Subject"); Field(subject, "Subject", singleLine = false) { subject = it.replace("\n", " ") }
                        Stencil("Mail"); Field(body, "Mail", singleLine = false) { body = it }
                        Text("Your server wrote this from the mail and your choice. It answers ${FolderWords.from(sourceMail)}'s mail of ${FolderWords.day(sourceMail.at)}.", style = T.small, color = C.text2)
                        if (sendOff) Text("Sending is off for this mailbox. Turn it on in Connections.", style = T.small, color = C.text2)
                        if (!over) {
                            if (canSend) {
                                PrimaryButton("Send it", Modifier.fillMaxWidth(), enabled = line.isEmpty() && to.isNotBlank() && body.isNotBlank()) { asking(REPLY_SEND) }
                                TextAction("Always for this tool", C.text) {
                                    Prefs.get(ctx).update { it.copy(toolPerm = it.toolPerm + (REPLY_SEND to "auto")) }
                                    asking(REPLY_SEND)
                                }
                                ButtonPair {
                                    if (canSave) OutlineButton("Save as draft", Modifier.heightIn(min = 52.dp), enabled = line.isEmpty() && to.isNotBlank() && body.isNotBlank()) { asking("drafts") }
                                    OutlineButton("Copy", Modifier.heightIn(min = 52.dp), enabled = line.isEmpty()) {
                                        copyText(ctx, listOf("To: $to", "Subject: $subject", "", body).joinToString("\n")); onDone("Copied")
                                    }
                                }
                            } else {
                                if (canSave) PrimaryButton("Save as draft", Modifier.fillMaxWidth(), enabled = line.isEmpty() && to.isNotBlank() && body.isNotBlank()) { asking("drafts") }
                                if (hasApp && draftTool && (canSave || !ready)) OutlineButton("Open in mail app", Modifier.fillMaxWidth(), enabled = line.isEmpty()) { asking("open") }
                                OutlineButton("Copy", Modifier.fillMaxWidth(), enabled = line.isEmpty()) {
                                    copyText(ctx, listOf("To: $to", "Subject: $subject", "", body).joinToString("\n")); onDone("Copied")
                                }
                            }
                            if (canSend) {
                                Text("Opening in the mail app cannot set the sender or the thread.", style = T.small, color = C.text2)
                            }
                        }
                        TextAction("Change the choice", C.text2) { phase = "choose"; fault = "" }
                    }
                    else -> if (fault.isNotEmpty()) PrimaryButton("Try again", Modifier.fillMaxWidth()) { write() }
                }
                Spacer(Modifier.height(2.dp))
            }
            val q = asks
            if (q != null) ApprovalButtons(Modifier.padding(top = 12.dp), "Always for this tool", if (q.tool == REPLY_SEND) "Send it" else "Save it",
                onNo = { asks = null }, onAlways = {
                    Prefs.get(ctx).update { it.copy(toolPerm = it.toolPerm + (REPLY_SEND to "auto")) }
                    go(q.tool, q.call)
                }) { go(q.tool, q.call) }
            else if (phase == "choose" && line.isNotEmpty()) Spacer(Modifier.height(16.dp))
            else if (phase == "choose" && fault.isEmpty()) Spacer(Modifier.height(16.dp))
        }
    }
}

private data class ReplyAsk(val tool: String, val call: JsonObject, val summary: String, val sends: Boolean)
