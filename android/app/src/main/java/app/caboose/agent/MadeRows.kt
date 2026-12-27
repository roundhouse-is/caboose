package app.caboose.agent

import app.caboose.data.Message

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
        is AgentEvent.AtComputer -> Message(conversationId = conv, role = "system", content = ev.note.encode(), createdAt = now, kind = app.caboose.computer.JobNote.KIND)
        else -> null
    }
}
