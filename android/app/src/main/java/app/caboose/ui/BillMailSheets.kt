package app.caboose.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.*
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate

/** UI state for checking a shared bank statement once in memory. */
sealed interface StatementUi {
    data object Reading : StatementUi
    data class Ready(val matches: List<BillStatement.Match>) : StatementUi
    data object ServerError : StatementUi
}

/**
 * Review sheet for matches read from a shared bank statement.
 * The statement is read once in memory and never kept. Nothing is marked paid until the person confirms.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BillStatementSheet(
    state: StatementUi,
    onClose: () -> Unit,
    onConfirm: (List<BillStatement.Match>) -> Unit,
) {
    val today = remember { LocalDate.now() }
    val matches = (state as? StatementUi.Ready)?.matches.orEmpty()
    var picked by remember(state) { mutableStateOf(matches.map { it.caseId }.toSet()) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("From your statement", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
                when (state) {
                    StatementUi.Reading -> {
                        TaskLine("Reading your statement")
                        Text("It is read once and is not kept.", style = T.small, color = C.text2)
                    }
                    StatementUi.ServerError -> {
                        Text("Your server did not answer, so this statement could not be read.", style = T.body, color = C.text)
                        Text("The statement was not kept.", style = T.small, color = C.text2)
                        PrimaryButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
                    }
                    is StatementUi.Ready -> {
                        Text("This statement was read once and was not kept.", style = T.small, color = C.text2)
                        if (matches.isEmpty()) {
                            Text("No open bills matched this statement.", style = T.body, color = C.text)
                            PrimaryButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
                        } else {
                            Panel {
                                matches.forEachIndexed { i, m ->
                                    if (i > 0) Rule()
                                    val on = m.caseId in picked
                                    val dayText = FolderCheck.date(m.day)?.let { FolderBill.day(it, today) } ?: m.day
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                            .clickable(role = Role.Checkbox, onClickLabel = if (on) "leave out ${m.caseName}" else "include ${m.caseName}") {
                                                picked = if (on) picked - m.caseId else picked + m.caseId
                                            }.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Box(
                                            Modifier.padding(top = 2.dp).size(22.dp).clip(RoundedCornerShape(5.dp))
                                                .background(if (on) C.text else Color.Transparent)
                                                .border(2.dp, if (on) C.text else C.text2, RoundedCornerShape(5.dp)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (on) Image(rememberVectorPainter(Ic.Check), null, colorFilter = ColorFilter.tint(C.bg), modifier = Modifier.size(16.dp))
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(m.caseName, style = T.bold, color = C.text)
                                            Text(listOf(m.amount, dayText).filter(String::isNotEmpty).joinToString(", "), style = T.body, color = C.text2)
                                            if (m.reference.isNotEmpty()) Text("Reference ${m.reference}", style = T.small, color = C.text2)
                                        }
                                    }
                                }
                            }
                            val chosen = matches.filter { it.caseId in picked }
                            val label = if (chosen.size == 1) "Mark 1 bill paid" else "Mark ${chosen.size} bills paid"
                            if (bigText()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryButton(label, Modifier.fillMaxWidth(), enabled = chosen.isNotEmpty()) { onConfirm(chosen) }
                                OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
                            } else ButtonPair {
                                OutlineButton("Cancel", onClick = onClose)
                                PrimaryButton(label, enabled = chosen.isNotEmpty()) { onConfirm(chosen) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

private const val BILL_SEND = "email_send"
private const val BILL_DRAFT = "email_draft"

private fun billToolAllowed(ctx: android.content.Context, tool: String) =
    Prefs.get(ctx).value.let { it.toolOn[tool] != false && it.toolPerm[tool] != "off" }

private fun billHasMailApp(ctx: android.content.Context): Boolean = runCatching {
    ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), 0).isNotEmpty()
}.getOrDefault(false)

/**
 * Editable mail sheet for "I paid, write to them". Sends only through email_send after the person approves
 * (ADR 0003). Falls back to Save as draft, Open in mail app, or Copy when sending is off or no mailbox exists.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BillPaidMailSheet(
    folderId: Long,
    caseName: String,
    initial: BillMail.PaidDraft,
    accountId: String,
    onClose: () -> Unit,
    onDone: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var to by rememberSaveable(caseName, initial.subject) { mutableStateOf(app.caboose.mail.MailBuilder.shown(initial.to)) }
    var subject by rememberSaveable(caseName, initial.subject) { mutableStateOf(initial.subject) }
    var body by rememberSaveable(caseName, initial.subject) { mutableStateOf(initial.body) }
    var line by remember { mutableStateOf("") }
    var fault by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Pair<String, JsonObject>?>(null) }

    val accounts by remember { MailHub.accounts(ctx).flow }.collectAsStateWithLifecycle(emptyList())
    val core = accounts.firstOrNull { it.id == accountId } ?: accounts.firstOrNull { it.ready() }
    val prefs by produceState(core?.store?.value, core?.id) { if (core != null) core.store.flow.collect { value = it } }
    val ready = core?.ready() == true
    val canSend = ready && prefs?.send == true && billToolAllowed(ctx, BILL_SEND)
    val canSave = ready && prefs?.read == true && billToolAllowed(ctx, BILL_DRAFT)
    val sendOff = ready && prefs?.send != true
    val hasApp = remember(ctx) { billHasMailApp(ctx) }

    fun callJson(mode: String?): JsonObject = JsonObject(buildMap {
        put("to", JsonPrimitive(to.trim()))
        put("subject", JsonPrimitive(subject.trim()))
        put("body", JsonPrimitive(body.trim()))
        core?.address?.takeIf { it.isNotBlank() }?.let { put("account", JsonPrimitive(it)) }
        if (mode != null) put("mode", JsonPrimitive(mode))
    })

    fun execute(tool: String, call: JsonObject) {
        confirm = null
        line = when (tool) { BILL_SEND -> "Sending"; "open" -> "Opening your mail app"; else -> "Saving" }
        fault = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (tool == BILL_SEND) {
                        val id = Json.parseToJsonElement(MailHub.ops(ctx).send(call)).jsonObject["message_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val own = core?.address.orEmpty()
                        FolderDesk.dao(ctx).insertMail(
                            FolderMail(
                                folderId = folderId, account = core?.id.orEmpty(), box = "all", uid = 0,
                                messageId = id, sender = own, subject = subject.trim(), at = System.currentTimeMillis(),
                                text = body.trim(), own = true, place = FolderMail.IN, byPerson = true, foundAt = System.currentTimeMillis(),
                            )
                        )
                    } else {
                        MailHub.ops(ctx).draft(call)
                    }
                }
                onDone(when (tool) { BILL_SEND -> "Sent"; "open" -> "Opened in your mail app"; else -> "Draft saved" })
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                fault = if (e is MailException || e is MailToolException) e.message.orEmpty() else e.told("That did not work.")
            } finally {
                line = ""
            }
        }
    }

    val scroll = rememberScrollState()
    LaunchedEffect(confirm) { scroll.scrollTo(0) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Write to $caseName", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
                if (line.isNotEmpty()) TaskLine(line)
                if (fault.isNotEmpty()) Text(fault, style = T.body, color = C.text, modifier = Told)
                val q = confirm
                if (q != null) {
                    Panel(border = C.amber, fill = C.amberBg) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val label = if (q.first == BILL_SEND) "email.send" else "email.draft"
                            MailHub.summary(ctx, label, q.second).lines().forEachIndexed { i, l ->
                                Text(l, style = if (i == 0) T.bold else T.body, color = C.text, modifier = if (i == 0) Told else Modifier)
                            }
                            if (q.first != BILL_SEND) Text(body.trim(), style = T.body, color = C.text)
                        }
                    }
                    if (bigText()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(if (q.first == BILL_SEND) "Send it" else "Save draft", Modifier.fillMaxWidth(), enabled = line.isEmpty()) { execute(q.first, q.second) }
                        OutlineButton("Back", Modifier.fillMaxWidth(), enabled = line.isEmpty()) { confirm = null }
                    } else ButtonPair {
                        OutlineButton("Back", enabled = line.isEmpty()) { confirm = null }
                        PrimaryButton(if (q.first == BILL_SEND) "Send it" else "Save draft", enabled = line.isEmpty()) { execute(q.first, q.second) }
                    }
                } else {
                    if (core != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Stencil("From")
                            Text(core.address, style = T.body, color = C.text)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Stencil("To")
                        Field(to, "Address", singleLine = false, label = "To") { to = it.replace("\n", "") }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Stencil("Subject")
                        Field(subject, "Subject", singleLine = false, label = "Subject") { subject = it.replace("\n", " ") }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Stencil("Mail")
                        Field(body, "Message", singleLine = false, label = "Mail") { body = it }
                    }
                    if (sendOff) Text("Sending is off for this mailbox. Turn it on in Connections.", style = T.small, color = C.text2)
                    if (canSend) {
                        PrimaryButton("Send mail", Modifier.fillMaxWidth(), enabled = line.isEmpty() && to.isNotBlank() && body.isNotBlank()) {
                            val pinned = MailHub.pin(ctx, BILL_SEND, callJson(null))
                            confirm = BILL_SEND to pinned
                        }
                    }
                    if (canSave) {
                        OutlineButton("Save as draft", Modifier.fillMaxWidth(), enabled = line.isEmpty() && to.isNotBlank()) {
                            val pinned = MailHub.pin(ctx, BILL_DRAFT, callJson("drafts"))
                            confirm = BILL_DRAFT to pinned
                        }
                    }
                    if (hasApp) {
                        OutlineButton("Open in mail app", Modifier.fillMaxWidth(), enabled = line.isEmpty()) {
                            execute("open", callJson("app"))
                        }
                    }
                    OutlineButton("Copy", Modifier.fillMaxWidth()) {
                        copyText(ctx, "Subject: ${subject.trim()}\n\n${body.trim()}")
                        onDone("Copied")
                    }
                    OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
