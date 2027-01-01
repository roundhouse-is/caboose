package app.caboose.agent

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.caboose.data.Message
import app.caboose.vision.Photo
import java.io.File
import java.util.UUID

/** A picture that a service tool returned. Its file is kept like a drawn one, with its kind in [Message.made]. */
object ServicePicture {
    private const val MARK = "service:"
    fun made(mime: String) = MARK + mime
    fun isService(made: String?) = made?.startsWith(MARK) == true
    /**
     * Keeps [bytes] in [dir], drawn anew at the size of a picture from the web: whatever kind it came in, the phone can show it and a model
     * takes it. The name is never used again, because an earlier turn may still name a file that is deleted. Null when it is no picture.
     */
    fun keep(ctx: Context, bytes: ByteArray, dir: File): KeptToolPicture? {
        val raw = File.createTempFile("service", null, dir)
        try {
            raw.writeBytes(bytes)
            val b = runCatching { Photo.decode(ctx, Uri.fromFile(raw), 2048) }.getOrNull() ?: return null
            val f = File(dir, "picture-${UUID.randomUUID().toString().takeLast(12)}." + if (b.hasAlpha()) "png" else "jpg")
            f.outputStream().use { b.compress(if (b.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }
            return KeptToolPicture(if (b.hasAlpha()) "image/png" else "image/jpeg", f.absolutePath)
        } finally { raw.delete() }
    }
}

/**
 * What a turn made besides its words, as rows of the chat it ran in. Live and a scheduled run have no thread on screen,
 * so without a row a picture could not be found again: the thread and Library both list messages.
 */
object MadeRows {
    /** Null for an event that leaves nothing behind. Role system keeps a "Remembered" note out of every replay. */
    fun row(ev: AgentEvent, conv: String, now: Long): Message? = when (ev) {
        is AgentEvent.Image -> Message(conversationId = conv, role = "assistant", content = ev.prompt, createdAt = now, kind = "image", mediaPath = ev.path.ifEmpty { null }, model = ev.model, tiles = ev.tiles, made = ev.made)
        is AgentEvent.Clip -> Message(conversationId = conv, role = "assistant", content = ev.text, createdAt = now, kind = "audio", mediaPath = ev.path, made = ev.made)
        is AgentEvent.Remembered -> Message(conversationId = conv, role = "system", content = ev.text, createdAt = now, kind = "memory")
        is AgentEvent.MayRemember -> Message(conversationId = conv, role = "system", content = ev.offer.encode(), createdAt = now, kind = MemoryOffer.KIND)
        is AgentEvent.Events -> Message(conversationId = conv, role = "system", content = ev.text, createdAt = now, kind = app.caboose.calendar.CalendarAdd.KIND, made = ev.made)
        is AgentEvent.Offer -> Message(conversationId = conv, role = "system", content = ev.card, createdAt = now, kind = app.caboose.folders.FolderTool.KIND, made = ev.call.ifEmpty { null })
        is AgentEvent.Doc -> ev.card.row(conv, now)
        is AgentEvent.Bill -> ev.note.row(conv, now, ev.file)
        is AgentEvent.Letter -> ev.note.row(conv, now, ev.file)
        is AgentEvent.SelfHelp -> Message(conversationId = conv, role = "system", content = ev.card, createdAt = now, kind = SelfHelp.KIND)
        is AgentEvent.ShopDraft -> Message(conversationId = conv, role = "system", content = ev.note.encode(), createdAt = now, kind = app.caboose.shop.ShopDraftNote.KIND)
        is AgentEvent.ShopListing -> Message(conversationId = conv, role = "system", content = ev.note.encode(), createdAt = now, kind = app.caboose.shop.ShopListingNote.KIND)
        is AgentEvent.ShopIdeas -> Message(conversationId = conv, role = "system", content = ev.note.encode(), createdAt = now, kind = app.caboose.shop.ShopIdeasNote.KIND)
        is AgentEvent.WatchDraft -> Message(conversationId = conv, role = "system", content = ev.note.encode(), createdAt = now, kind = app.caboose.watch.WatchDraftNote.KIND)
        is AgentEvent.WatchUpdate -> Message(conversationId = conv, role = "system", content = ev.note.encode(), createdAt = now, kind = app.caboose.watch.WatchUpdateNote.KIND)
        is AgentEvent.AtComputer -> Message(conversationId = conv, role = "system", content = ev.note.encode(), createdAt = now, kind = app.caboose.computer.JobNote.KIND)
        is AgentEvent.SignIn -> ev.note?.let { Message(conversationId = conv, role = "system", content = it.encode(), createdAt = now, kind = app.caboose.computer.SignInNote.KIND) }
        else -> null
    }
}
