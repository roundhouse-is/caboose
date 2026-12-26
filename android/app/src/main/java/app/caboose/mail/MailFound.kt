package app.caboose.mail

import android.content.Context
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.cards.FactRow
import java.time.Instant
import java.time.ZoneId

/** The card of the mails that `email_search` found, and the way from a row of it back to the mail. */
object MailFound {
    /** [hits] with the id that the mail tools know each by. Null when there is none. */
    fun card(hits: List<Pair<String, Header>>, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): FactCard? = if (hits.isEmpty()) null else
        FactCard(FactCard.MAILS, at = now, more = (hits.size - FactCards.MOST).coerceAtLeast(0), rows = hits.take(FactCards.MOST).map { (id, h) ->
            FactRow(MailText.header(h.subject).ifBlank { "No subject" }, sub = MailText.header(h.fromName).ifBlank { h.from }, start = if (h.dateMs > 0) "${Instant.ofEpochMilli(h.dateMs).atZone(zone).toLocalDate()}" else "", kind = "mail", ref = id)
        })

    /** True when the mailbox of [ref] is on this phone and may be read. After a restore on another phone it may not be. */
    fun here(ctx: Context, ref: String): Boolean = MailHub.accounts(ctx).get(ref.substringBefore('-'))?.store?.value?.read == true

    /**
     * The whole mail behind [ref], with its number in the folder of all mail, or in the sent folder of a mailbox that has none, which is what the
     * files of a picked mail are read by. Null when it is not in the mailbox any more.
     */
    fun open(ctx: Context, ref: String): PickRow? = open(ref, MailHub.linkedAll(ctx))
    fun open(ref: String, all: List<Linked>): PickRow? {
        val (id, l) = MsgId.parse(ref, all); val b = l.open()
        val m = b.get(id.folder, id.uid) ?: return null
        if (id.folder == "all" || m.header.messageId.isBlank()) return PickRow(l.id, m)
        return PickRow(l.id, b.list("all", ImapSearch.byId(m.header.messageId), 1).firstOrNull { it.header.messageId == m.header.messageId }?.let { b.get("all", it.header.uid) }
            ?: if (id.folder == "sent") Full(m.header.copy(sent = true), m.to, m.parsed, m.files) else m)
    }
}
