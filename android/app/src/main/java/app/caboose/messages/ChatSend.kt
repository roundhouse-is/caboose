package app.caboose.messages

import app.caboose.share.ShareFiles
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import app.caboose.net.Json
import app.caboose.data.Message
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** One requested draft card in a chat. The card is drawn by the app; no model writes its buttons or sends from it. */
@Serializable
data class MessageDraftNote(
    val draftId: String, val contactId: String, val name: String, val app: MsgApp, val convId: String,
    val group: Boolean, val draft: String, val at: Long, val status: String = "",
) {
    fun encode(): String = Json.encodeToString(this)
    fun row(conv: String, now: Long) = Message(
        conversationId = conv, role = "system", content = encode(), createdAt = now, kind = KIND,
    )
    companion object {
        const val KIND = "msgdraft"
        fun decode(s: String): MessageDraftNote? = runCatching { Json.decodeFromString<MessageDraftNote>(s) }.getOrNull()
        fun of(m: Message): MessageDraftNote? = if (m.kind == KIND) decode(m.content) else null
    }
}

/** A tap on Send is the only path to send. With the notification gone, the draft is copied and the app opened. */
object DraftSend {
    fun label(name: String, group: Boolean): String = if (group) "Send to $name (the whole group)" else "Send to $name"
    fun goneLabel(app: MsgApp): String = "Copy and open ${Say.app(app)}"

    /** Opens the chat app without sending anything. For SMS the compose screen opens empty: the draft is on the clipboard. */
    fun openApp(ctx: Context, app: MsgApp) {
        val i = if (app == MsgApp.Sms) Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
        else listOf("com.whatsapp", "com.whatsapp.w4b").firstNotNullOfOrNull { p -> ctx.packageManager.getLaunchIntentForPackage(p) }
        if (i == null || !ShareFiles.start(ctx, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), false)) ShareFiles.tell(ctx, ShareFiles.NO_APP)
    }

    fun send(text: String, live: Boolean, fire: () -> Boolean, copy: () -> Unit, open: () -> Unit, consent: Consent): Boolean {
        if (consent != Consent.UserTap || text.isBlank()) return false
        if (live && fire()) return true
        copy(); open(); return false
    }
}
