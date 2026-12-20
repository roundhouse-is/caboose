package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.mail.Linked
import app.caboose.mail.MailHub
import kotlinx.coroutines.launch

/** One mailbox row: its name, its address in the secondary colour, and a switch. The same rows serve every mailbox choice. */
@Composable
fun MailboxRows(
    boxes: List<Linked>,
    on: Set<String>,
    onChange: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    showAddress: Boolean = true,
    note: (Linked) -> String = { "" },
) {
    Column(modifier) {
        boxes.forEachIndexed { i, b ->
            if (i > 0) Rule()
            val enabled = b.trouble == null
            val title = b.named(boxes)
            val trouble = b.trouble?.let { "Needs you to sign in again" }.orEmpty()
            val extra = trouble.ifEmpty { note(b) }
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(b.id in on && enabled, enabled = enabled, role = Role.Switch, onValueChange = { onChange(b.id, it) })
                .padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = T.bold, color = C.text)
                    if (showAddress && b.address.isNotBlank()) Text(b.address, style = T.small, color = C.text2)
                    if (extra.isNotBlank()) Text(extra, style = T.small, color = C.text2)
                }
                SwitchMark(b.id in on && enabled)
            }
        }
    }
}

/** The folder menu's sheet of mailboxes: each with its switch and what is read, once. */
@Composable
fun FolderWhereToLook(folder: Folder, shopping: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by MailHub.accounts(ctx).flow.collectAsStateWithLifecycle()
    val boxes = remember(accounts) { MailHub.linkedAll(ctx).filter { it.store.value.read } }
    val chosen = folder.boxIds()
    fun turnOn(id: String, on: Boolean) {
        val next = if (on) chosen + id else chosen - id
        scope.launch {
            FolderDesk.dao(ctx).setBoxes(folder.id, next.joinToString(","))
            if (folder.kind == Folder.BILLS) {
                FolderDesk.syncBillsReadStatus(ctx, folder.id)
                if (on) FolderDesk.look(ctx, folder.id, now = true)
            }
        }
    }
    val line = when {
        folder.kind == Folder.BILLS -> "Caboose copies invoice and payment mails from these mailboxes to this phone, and your server reads them. It looks for new ones until you close Your bills."
        folder.kind == Folder.HEALTH -> "Caboose copies letters from your practice and pharmacy from these mailboxes to this phone, and your server reads them. It looks for new ones until you close Your health."
        shopping -> "Caboose copies order and shipping mails from these mailboxes to this phone, and your server reads them. It looks for new ones until you close Your shopping."
        else -> "Caboose copies mails from these mailboxes to this phone, and your server reads them. It looks for new ones while this folder is open."
    }
    FullScreenDialog(C.bg, onClose) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            ScreenBar("Where to look", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onClose) })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(line, style = T.small, color = C.text2)
                if (boxes.isEmpty()) Text("Caboose can look in your mail once a mailbox is connected.", style = T.body, color = C.text)
                else Panel { MailboxRows(boxes, chosen, onChange = ::turnOn, note = { b -> if (b.id in chosen) "On" else "Off" }) }
            }
        }
    }
}
