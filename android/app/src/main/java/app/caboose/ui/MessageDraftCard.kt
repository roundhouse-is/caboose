package app.caboose.ui

import android.app.Notification
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.messages.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The app's draft card in a chat. Send is a tap by the person; when the original notification is gone the draft is copied and the app opened. */
@Composable
fun MessageDraftCardRow(m: Message, temporary: Boolean) {
    val n = remember(m.content) { MessageDraftNote.of(m) } ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var action by remember(n.draftId) { mutableStateOf<Notification.Action?>(null) }
    var liveChecked by remember(n.draftId) { mutableStateOf(false) }
    LaunchedEffect(n.draftId, n.app, n.convId) { action = MessageListener.replyFor(n.app, n.convId); liveChecked = true }

    fun setNote(note: MessageDraftNote) {
        if (temporary) return
        scope.launch(Dispatchers.IO) { AppDb.get(ctx).dao().update(m.copy(content = note.encode())) }
    }

    Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, C.amber, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber)
            Stencil("Draft to ${n.name}${if (n.group) ", the whole group" else ""}", C.text2)
        }
        Text(n.draft, style = T.body, color = C.text)
        if (n.status.isNotBlank()) {
            Text(n.status, style = T.small, color = C.text2)
        } else if (System.currentTimeMillis() - n.at > ChatKeep.DRAFT_TTL_MS) {
            Text("This draft is a day old and is no longer sent from here.", style = T.small, color = C.text2)
        } else {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val label = if (action != null) DraftSend.label(n.name, n.group) else DraftSend.goneLabel(n.app)
                PrimaryButton(label) {
                    val text = n.draft
                    scope.launch {
                        val found = MessageListener.replyFor(n.app, n.convId)
                        val sent = DraftSend.send(text, found != null, { found?.let { Replier.fire(it, text, ctx) } ?: false }, { Replier.copy(ctx, text) }, { DraftSend.openApp(ctx, n.app) }, Consent.UserTap)
                        val at = System.currentTimeMillis()
                        if (sent) {
                            MsgStore.get(ctx).add(LogEntry(at, n.name, n.app, Event.SentByYou))
                            ChatStore.get(ctx).update({ ChatKeep.removeDraft(it, n.draftId, at) }, at)
                            setNote(n.copy(status = "Sent to ${n.name}."))
                        } else {
                            MsgStore.get(ctx).add(LogEntry(at, n.name, n.app, Event.Expired, note = "reply gone, draft copied"))
                            ChatStore.get(ctx).update({ ChatKeep.removeDraft(it, n.draftId, at) }, at)
                            setNote(n.copy(status = "Copied. Open ${Say.app(n.app)} and paste it."))
                        }
                    }
                }
                TextAction("Copy", C.text) { Replier.copy(ctx, n.draft) }
                TextAction("Dismiss", C.text2) {
                    val at = System.currentTimeMillis()
                    ChatStore.get(ctx).update({ ChatKeep.removeDraft(it, n.draftId, at) }, at)
                    setNote(n.copy(status = "Dismissed."))
                }
            }
        }
    }
}
